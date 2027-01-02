package com.leantrack.crew

import kotlinx.coroutines.delay
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.leantrack.AppLog
import com.leantrack.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcast
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Optional Crew Up multiplayer manager backed by Supabase Realtime (anonymous auth,
 * broadcast telemetry, and presence). Never blocks room join on GPS and never hangs
 * indefinitely on network or auth stalls.
 */
object CrewManager {
    private const val TAG = "RideMetricCrew"
    private const val PREFS_NAME = "leantrack_crew"
    private const val KEY_RIDER_ID = "rider_id"
    private const val KEY_RIDER_NAME = "rider_name"
    private const val KEY_ROOM_CODE = "room_code"
    private const val EVENT_TELEMETRY = "telemetry"
    private const val MIN_BROADCAST_INTERVAL_MS = 250L
    private const val AUTH_TIMEOUT_MS = 10_000L
    private const val SUBSCRIBE_TIMEOUT_MS = 15_000L
    private const val TRACK_TIMEOUT_MS = 10_000L
    private const val BROADCAST_TIMEOUT_MS = 5_000L
    private const val CLEANUP_TIMEOUT_MS = 3_000L
    private const val BROADCAST_WARN_INTERVAL_MS = 5_000L

    private class StageException(val stage: String, val userMessage: String) : Exception(userMessage)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private fun sanitizeSecret(raw: String): String =
        raw.trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .replace("\r", "")
            .replace("\n", "")
            .trim()

    private val supabaseUrl: String get() = sanitizeSecret(BuildConfig.SUPABASE_URL).trimEnd('/')
    private val supabaseKey: String get() = sanitizeSecret(BuildConfig.SUPABASE_KEY)
    val isConfigured: Boolean get() = supabaseUrl.isNotBlank() && supabaseKey.isNotBlank()

    fun configSummary(): String {
        val rawUrl = BuildConfig.SUPABASE_URL.trim()
        val url = supabaseUrl
        val key = supabaseKey
        if (!isConfigured) {
            return "Crew config: NOT SET (urlEmpty=${url.isBlank()}, keyEmpty=${key.isBlank()})"
        }
        val parsed = runCatching { Uri.parse(url) }.getOrNull()
        val scheme = parsed?.scheme ?: "?"
        val host = parsed?.host ?: "?"
        val trailingSlash = rawUrl.removeSurrounding("\"").removeSurrounding("'").endsWith("/")
        return "Crew config: scheme=$scheme host=$host trailingSlash=$trailingSlash keyType=${keyKind(key)} keyLen=${key.length}"
    }

    private var client: SupabaseClient? = null
    private var activeChannel: RealtimeChannel? = null
    private var joinJob: Job? = null
    private val streamJobs: MutableList<Job> = mutableListOf()
    private val attemptCounter = AtomicLong(0L)
    private val broadcastInFlight = AtomicBoolean(false)

    @Volatile private var riderId: String = ""
    @Volatile private var lastBroadcastAt: Long = 0L
    @Volatile private var lastBroadcastWarnAt: Long = 0L
    @Volatile private var loggedFirstGps: Boolean = false

    @Volatile private var lastLat: Double? = null
    @Volatile private var lastLon: Double? = null
    @Volatile private var lastBearing: Float? = null
    @Volatile private var lastSpeedKmh: Int = 0
    @Volatile private var lastLeanDeg: Float = 0f

    @Volatile private var pinLat: Double? = null
    @Volatile private var pinLon: Double? = null
    @Volatile private var pinAtMs: Long = 0L

    private var prefs: android.content.SharedPreferences? = null
    private val members = java.util.concurrent.ConcurrentHashMap<String, CrewPresenceState>()
    private val cleared = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var blocked: Set<String> = emptySet()
    @Volatile private var hostSelf = false
    private val armed = HashSet<String>()
    private val hidden = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** The rider who created the crew; if they're gone, whoever has been in it longest. */
    private fun hostId(): String? = (members.values.filter { it.host }.ifEmpty { members.values.toList() })
        .minWithOrNull(compareBy<CrewPresenceState> { it.joinedAtMs }.thenBy { it.riderId })?.riderId

    /** An entry in [blocked] meaning the host has turned pins off for the whole crew, late joiners too. */
    const val EVERYONE = "*"

    private fun barred(id: String, host: String?) = id in blocked || (EVERYONE in blocked && id != host)

    val canPin: Boolean get() = !barred(riderId, hostId())

    fun setPinAllowed(id: String, allowed: Boolean) {
        if (hostId() != riderId) return
        blocked = if (allowed) blocked - id else blocked + id
        prefs?.edit()?.putStringSet("blocked_" + _state.value.roomCode, blocked)?.apply()
        sendPinNow(); publishRiders()
    }

    fun removePin(id: String) {
        if (id == riderId) { clearPin(); return }
        if (hostId() != riderId) return
        val at = synchronized(riderMap) { riderMap[id]?.pinAtMs } ?: return
        cleared[id] = at
        sendPinNow(); publishRiders()
    }

    /** Hides a pin on this phone once reached; it has to have been out of range first. */
    private fun checkArrival(lat: Double, lon: Double) {
        val radius = com.leantrack.Options.arriveMeters
        val pins = synchronized(riderMap) { riderMap.values.filter { it.pinLat != null && it.pinLon != null } }
        var changed = false
        synchronized(armed) {
            for (p in pins) {
                val key = "${p.riderId}:${p.pinAtMs}"
                if (key in hidden) continue
                val out = FloatArray(1)
                android.location.Location.distanceBetween(lat, lon, p.pinLat!!, p.pinLon!!, out)
                if (out[0] > radius) armed.add(key)
                else if (key in armed) {
                    hidden.add(key)
                    changed = true
                    if (p.riderId != riderId) com.leantrack.Voice.say(com.leantrack.Cue.ARRIVE, "You have reached the pin")
                }
            }
        }
        if (changed) publishRiders()
    }

    /** Pins a spot for the crew; with no arguments, pins where this rider is now. */
    fun dropPin(lat: Double? = lastLat, lon: Double? = lastLon) {
        if (lat == null || lon == null || !canPin) return
        pinLat = lat; pinLon = lon; pinAtMs = System.currentTimeMillis()
        sendPinNow()
    }

    fun clearPin() {
        pinLat = null; pinLon = null; pinAtMs = 0L
        sendPinNow()
    }

    private fun sendPinNow() {
        lastBroadcastAt = 0L
        updateLocalTelemetry(lastLat, lastLon, lastBearing, lastSpeedKmh, lastLeanDeg)
    }

    private val riderMap = LinkedHashMap<String, CrewRider>()
    private var tickerStarted = false

    private val _state = MutableStateFlow(
        CrewUiState(
            configured = isConfigured,
            status = if (isConfigured) CrewConnectionStatus.IDLE else CrewConnectionStatus.NOT_CONFIGURED,
            statusMessage = if (isConfigured) {
                "Enter a room code to ride together"
            } else {
                "Supabase keys not set in build secrets (SUPABASE_URL / SUPABASE_KEY). Solo telemetry works normally."
            }
        )
    )
    val state: StateFlow<CrewUiState> = _state.asStateFlow()

    fun init(ctx: Context) {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (riderId.isBlank()) {
            riderId = prefs.getString(KEY_RIDER_ID, null)?.takeIf { it.isNotBlank() }
                ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_RIDER_ID, it).apply() }
        }
        this.prefs = prefs
        val savedName = prefs.getString(KEY_RIDER_NAME, "Rider").orEmpty().ifBlank { "Rider" }
        val savedRoom = prefs.getString(KEY_ROOM_CODE, "").orEmpty()
        LastKnown.load(prefs)
        if (!tickerStarted) {
            tickerStarted = true
            // Riders go quiet without any event, so look for that on a timer.
            scope.launch {
                while (true) {
                    publishRiders()
                    LastKnown.save()
                    kotlinx.coroutines.delay(5_000L)
                }
            }
        }
        _state.update {
            it.copy(
                configured = isConfigured,
                riderName = savedName,
                roomCode = savedRoom,
                hasLocalGps = lastLat != null && lastLon != null,
                status = if (isConfigured) it.status else CrewConnectionStatus.NOT_CONFIGURED
            )
        }
    }

    fun updateProfile(ctx: Context, name: String, roomCode: String) {
        val cleanName = name.trim().take(24).ifBlank { "Rider" }
        val cleanRoom = normalizeRoom(roomCode)
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RIDER_NAME, cleanName)
            .putString(KEY_ROOM_CODE, cleanRoom)
            .apply()
        _state.update { it.copy(riderName = cleanName, roomCode = cleanRoom) }
    }

    private fun normalizeRoom(raw: String): String =
        raw.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9_-]"), "").take(20)

    private fun keyKind(key: String): String = when {
        key.startsWith("sb_publishable_") -> "publishable"
        key.startsWith("sb_secret_") -> "secret(invalid)"
        key.startsWith("eyJ") -> "jwt"
        else -> "other"
    }

    private fun validateConfig(): String? {
        val url = supabaseUrl
        val key = supabaseKey
        if (url.isBlank() || key.isBlank()) {
            return "Missing SUPABASE_URL / SUPABASE_KEY build secrets. Solo mode unaffected."
        }
        if (url.any { it.isWhitespace() }) {
            return "SUPABASE_URL contains whitespace. Check GitHub Actions secrets."
        }
        val parsed = runCatching { Uri.parse(url) }.getOrNull()
        val scheme = parsed?.scheme?.lowercase(Locale.US).orEmpty()
        val host = parsed?.host.orEmpty()
        if ((scheme != "https" && scheme != "http") || host.isBlank() || (!host.contains(".") && host != "localhost" && host != "10.0.2.2")) {
            return "SUPABASE_URL is malformed (expected https://<project>.supabase.co with no trailing slash)."
        }
        if (key.any { it.isWhitespace() } || key.length < 20) {
            return "SUPABASE_KEY looks invalid (length=${key.length}). Use your public anon/publishable key."
        }
        if (key.startsWith("sb_secret_")) {
            return "SUPABASE_KEY is a secret key. Replace it with your public anon/publishable key."
        }
        return null
    }

    private fun shortError(e: Throwable): String {
        val msg = e.message?.replace("\r", " ")?.replace("\n", " ")?.trim().orEmpty()
        val label = e::class.java.simpleName
        return when {
            msg.isBlank() -> label
            msg.length > 140 -> msg.take(140) + "…"
            else -> msg
        }
    }

    private fun ensureClient(): SupabaseClient {
        client?.let { return it }
        return createSupabaseClient(
            supabaseUrl = supabaseUrl,
            supabaseKey = supabaseKey
        ) {
            install(Auth)
            install(Postgrest)
            install(Realtime)
        }.also { client = it }
    }

    fun joinRoom(ctx: Context, riderName: String, roomCode: String, isHost: Boolean = false) {
        init(ctx)
        updateProfile(ctx, riderName, roomCode)
        val room = normalizeRoom(roomCode)
        val name = riderName.trim().take(24).ifBlank { "Rider" }
        val actionLabel = if (isHost) "start_host" else "start_join"

        AppLog.d(TAG, "[CREW] $actionLabel room=$room gps=${lastLat != null && lastLon != null}")

        val configErr = validateConfig()
        if (configErr != null) {
            AppLog.e(TAG, "[CREW] config_invalid: $configErr")
            _state.update {
                it.copy(
                    configured = isConfigured,
                    status = if (isConfigured) CrewConnectionStatus.ERROR else CrewConnectionStatus.NOT_CONFIGURED,
                    statusMessage = configErr
                )
            }
            return
        }
        if (room.isBlank()) {
            AppLog.w(TAG, "[CREW] room_invalid")
            _state.update {
                it.copy(
                    status = CrewConnectionStatus.ERROR,
                    statusMessage = "Enter a room code (letters, numbers, - or _)."
                )
            }
            return
        }

        val urlHost = runCatching { Uri.parse(supabaseUrl).host }.getOrNull().orEmpty()
        AppLog.d(TAG, "[CREW] config_validated host=$urlHost key_len=${supabaseKey.length} key_type=${keyKind(supabaseKey)}")

        // Cancel any previous in-flight join immediately and invalidate stale callbacks.
        val myAttempt = attemptCounter.incrementAndGet()
        joinJob?.cancel()
        cancelStreams()
        val prevChannel = activeChannel
        activeChannel = null
        pinLat = null; pinLon = null; pinAtMs = 0L
        synchronized(riderMap) { riderMap.clear() }
        if (isHost) prefs?.edit()?.putString("hosted_room", room)?.apply()
        hostSelf = prefs?.getString("hosted_room", null) == room
        blocked = if (hostSelf) prefs?.getStringSet("blocked_$room", emptySet())?.toSet() ?: emptySet() else emptySet()
        members.clear(); cleared.clear(); hidden.clear(); synchronized(armed) { armed.clear() }
        PinNav.reset()
        LastKnown.enter(room)

        _state.update {
            it.copy(
                configured = true,
                status = CrewConnectionStatus.CONNECTING,
                roomCode = room,
                riderName = name,
                hasLocalGps = lastLat != null && lastLon != null,
                statusMessage = "Validating & signing in to crew $room…"
            )
        }

        // Seed self right away using latest cached GPS (may be null; join never waits for GPS).
        synchronized(riderMap) {
            riderMap[riderId] = CrewRider(
                riderId = riderId,
                name = name,
                lat = lastLat,
                lon = lastLon,
                bearing = lastBearing,
                speedKmh = lastSpeedKmh,
                leanDeg = lastLeanDeg,
                isSelf = true,
                lastSeenMs = System.currentTimeMillis()
            )
        }
        publishRiders()

        joinJob = scope.launch {
            var newChannel: RealtimeChannel? = null
            try {
                if (prevChannel != null) {
                    cleanupChannel(prevChannel, "previous_channel")
                }
                if (attemptCounter.get() != myAttempt) return@launch

                val sb = try {
                    ensureClient()
                } catch (e: Exception) {
                    AppLog.e(TAG, "[CREW] client_init_fail: ${shortError(e)}", e)
                    throw StageException("config", "Invalid Supabase client setup: ${shortError(e)}")
                }

                // Stage 1: Anonymous sign-in (with timeout, explicit error on disabled/failed auth).
                if (sb.auth.currentSessionOrNull() == null) {
                    AppLog.d(TAG, "[CREW] auth_start")
                    try {
                        withTimeout(AUTH_TIMEOUT_MS) {
                            sb.auth.signInAnonymously()
                        }
                        AppLog.d(TAG, "[CREW] auth_ok")
                    } catch (e: TimeoutCancellationException) {
                        AppLog.e(TAG, "[CREW] auth_timeout (${AUTH_TIMEOUT_MS / 1000}s)")
                        throw StageException("auth", "Auth timed out (${AUTH_TIMEOUT_MS / 1000}s). Check internet & SUPABASE_URL.")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val reason = shortError(e)
                        AppLog.e(TAG, "[CREW] auth_fail: $reason", e)
                        throw StageException(
                            "auth",
                            "Anonymous auth failed: $reason. Enable Anonymous Sign-Ins in Supabase → Auth → Providers."
                        )
                    }
                } else {
                    AppLog.d(TAG, "[CREW] auth_ok (cached session)")
                }

                if (attemptCounter.get() != myAttempt) return@launch

                // Stage 2: Create channel and attach independent listener jobs (won't cancel joinJob).
                // Membership is checked by the database before the private channel will open.
                try {
                    withTimeout(AUTH_TIMEOUT_MS) {
                        sb.postgrest.rpc(
                            if (isHost) "create_crew" else "join_crew",
                            buildJsonObject { put("p_code", room) }
                        )
                    }
                } catch (e: TimeoutCancellationException) {
                    throw StageException("membership", "Crew check timed out. Check your internet.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e(TAG, "[CREW] membership_fail: ${shortError(e)}", e)
                    throw StageException(
                        "membership",
                        if (isHost) "Couldn't host this code. Check supabase_crew_setup.sql was run."
                        else "Couldn't join. Check the code, or ask the host to host again."
                    )
                }

                if (attemptCounter.get() != myAttempt) return@launch

                val channel = sb.channel("crew:$room") { isPrivate = true }
                newChannel = channel
                activeChannel = channel

                val presenceJob = scope.launch {
                    try {
                        channel.presenceChangeFlow().collect { action ->
                            if (attemptCounter.get() != myAttempt) return@collect
                            synchronized(riderMap) {
                                action.joins.values.forEach { presence ->
                                    runCatching {
                                        json.decodeFromString(CrewPresenceState.serializer(), presence.state.toString())
                                    }.onSuccess { p ->
                                        CrewLooks.remember(p)
                                        members[p.riderId] = p.copy(photo = null)
                                        val existing = riderMap[p.riderId]
                                        // Joining isn't a position report, so don't make an old position look new.
                                        riderMap[p.riderId] = existing?.copy(name = p.name) ?: CrewRider(
                                            riderId = p.riderId,
                                            name = p.name,
                                            isSelf = p.riderId == riderId,
                                            lastSeenMs = System.currentTimeMillis()
                                        )
                                    }.onFailure { err ->
                                        AppLog.w(TAG, "[CREW] presence_join_decode_fail", err)
                                    }
                                }
                                action.leaves.values.forEach { presence ->
                                    runCatching {
                                        json.decodeFromString(CrewPresenceState.serializer(), presence.state.toString())
                                    }.onSuccess { p ->
                                        if (p.riderId != riderId) {
                                            riderMap[p.riderId]?.let { LastKnown.update(listOf(it)) }
                                            riderMap.remove(p.riderId)
                                            if (action.joins.isEmpty()) members.remove(p.riderId)
                                        }
                                    }.onFailure { err ->
                                        AppLog.w(TAG, "[CREW] presence_leave_decode_fail", err)
                                    }
                                }
                            }
                            publishRiders()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.w(TAG, "[CREW] presence_flow_error", e)
                    }
                }

                val broadcastJob = scope.launch {
                    try {
                        channel.broadcastFlow<CrewTelemetryPacket>(event = EVENT_TELEMETRY).collect { packet ->
                            if (attemptCounter.get() != myAttempt) return@collect
                            if (packet.riderId != riderId && packet.riderId == hostId()) {
                                blocked = packet.blocked?.toSet() ?: emptySet()
                                cleared.clear(); packet.cleared?.let { cleared.putAll(it) }
                                if (pinAtMs != 0L && (!canPin || cleared[riderId] == pinAtMs)) clearPin()
                            }
                            synchronized(riderMap) {
                                riderMap[packet.riderId] = CrewRider(
                                    riderId = packet.riderId,
                                    name = packet.name,
                                    lat = packet.lat,
                                    lon = packet.lon,
                                    bearing = packet.bearing,
                                    speedKmh = packet.speedKmh,
                                    leanDeg = packet.leanDeg,
                                    lastSeenMs = System.currentTimeMillis(),
                                    isSelf = packet.riderId == riderId,
                                    pinLat = packet.pinLat, pinLon = packet.pinLon, pinAtMs = packet.pinAtMs
                                )
                            }
                            publishRiders()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.w(TAG, "[CREW] broadcast_flow_error", e)
                    }
                }

                synchronized(streamJobs) {
                    streamJobs.add(presenceJob)
                    streamJobs.add(broadcastJob)
                }

                // Stage 3: Subscribe to Realtime channel with timeout.
                _state.update {
                    if (attemptCounter.get() == myAttempt) {
                        it.copy(statusMessage = "Connecting to crew $room…")
                    } else it
                }
                AppLog.d(TAG, "[CREW] subscribe_start topic=crew:$room")
                try {
                    withTimeout(SUBSCRIBE_TIMEOUT_MS) {
                        channel.subscribe(blockUntilSubscribed = true)
                    }
                    AppLog.d(TAG, "[CREW] subscribe_ok topic=crew:$room")
                } catch (e: TimeoutCancellationException) {
                    AppLog.e(TAG, "[CREW] subscribe_timeout (${SUBSCRIBE_TIMEOUT_MS / 1000}s) topic=crew:$room")
                    throw StageException(
                        "subscribe",
                        "Subscribe timed out (${SUBSCRIBE_TIMEOUT_MS / 1000}s). Check Realtime, internet & supabase_crew_setup.sql RLS."
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = shortError(e)
                    AppLog.e(TAG, "[CREW] subscribe_fail: $reason", e)
                    throw StageException("subscribe", "Channel subscribe failed: $reason")
                }

                if (attemptCounter.get() != myAttempt) return@launch

                // Stage 4: Track presence payload with timeout.
                val payload = json.encodeToJsonElement(
                    CrewPresenceState.serializer(),
                    CrewPresenceState(
                        riderId = riderId,
                        name = name,
                        joinedAtMs = System.currentTimeMillis(),
                        accent = com.leantrack.ui.RiderProfile.current.accent,
                        photo = CrewLooks.encode(com.leantrack.ui.RiderProfile.current.photo),
                        host = hostSelf
                    )
                ).jsonObject
                AppLog.d(TAG, "[CREW] presence_track_start")
                try {
                    withTimeout(TRACK_TIMEOUT_MS) {
                        channel.track(payload)
                    }
                    AppLog.d(TAG, "[CREW] presence_track_ok")
                } catch (e: TimeoutCancellationException) {
                    AppLog.e(TAG, "[CREW] presence_track_timeout (${TRACK_TIMEOUT_MS / 1000}s)")
                    throw StageException(
                        "presence",
                        "Presence track timed out (${TRACK_TIMEOUT_MS / 1000}s). Check Realtime policies for crew:%."
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = shortError(e)
                    AppLog.e(TAG, "[CREW] presence_track_fail: $reason", e)
                    throw StageException("presence", "Presence track failed: $reason")
                }

                if (attemptCounter.get() != myAttempt) return@launch

                // Joining needs someone already there; an empty channel means a wrong or closed code.
                if (!isHost) {
                    _state.update { it.copy(statusMessage = "Looking for riders in crew $room…") }
                    var tries = 0
                    while (tries < 24 && synchronized(riderMap) { riderMap.keys.none { it != riderId } }) {
                        delay(250)
                        tries++
                    }
                    if (attemptCounter.get() != myAttempt) return@launch
                    if (synchronized(riderMap) { riderMap.keys.none { it != riderId } }) {
                        AppLog.w(TAG, "[CREW] room_empty room=$room")
                        leaveRoom("Room not found")
                        _state.update {
                            it.copy(
                                status = CrewConnectionStatus.ERROR,
                                statusMessage = "No one is in this crew right now. Check the code."
                            )
                        }
                        return@launch
                    }
                }

                AppLog.d(TAG, "[CREW] joined room=$room has_gps=${lastLat != null && lastLon != null}")
                _state.update {
                    it.copy(
                        status = CrewConnectionStatus.CONNECTED,
                        statusMessage = "Connected to crew $room"
                    )
                }
            } catch (e: CancellationException) {
                AppLog.d(TAG, "[CREW] join_cancelled attempt=$myAttempt")
                val chToClose = newChannel
                if (chToClose != null && activeChannel === chToClose) {
                    activeChannel = null
                    scope.launch { cleanupChannel(chToClose, "cancelled") }
                }
                throw e
            } catch (e: StageException) {
                if (attemptCounter.get() != myAttempt) return@launch
                cancelStreams()
                val chToClose = newChannel
                if (chToClose != null && activeChannel === chToClose) {
                    activeChannel = null
                    cleanupChannel(chToClose, "stage_error_${e.stage}")
                }
                synchronized(riderMap) { riderMap.clear() }
                publishRiders()
                _state.update {
                    it.copy(
                        status = CrewConnectionStatus.ERROR,
                        statusMessage = "[${e.stage.uppercase(Locale.US)}] ${e.userMessage}"
                    )
                }
            } catch (e: Exception) {
                if (attemptCounter.get() != myAttempt) return@launch
                val reason = shortError(e)
                AppLog.e(TAG, "[CREW] join_fail: $reason", e)
                cancelStreams()
                val chToClose = newChannel
                if (chToClose != null && activeChannel === chToClose) {
                    activeChannel = null
                    cleanupChannel(chToClose, "unexpected_error")
                }
                synchronized(riderMap) { riderMap.clear() }
                publishRiders()
                _state.update {
                    it.copy(
                        status = CrewConnectionStatus.ERROR,
                        statusMessage = "Could not connect: $reason"
                    )
                }
            }
        }
    }

    fun leaveRoom(reason: String = "Left crew room") {
        attemptCounter.incrementAndGet()
        joinJob?.cancel()
        joinJob = null
        cancelStreams()

        val ch = activeChannel
        activeChannel = null
        broadcastInFlight.set(false)

        synchronized(riderMap) { riderMap.clear() }
        // Leaving on purpose forgets the spots; a failed or cancelled join keeps them.
        if (reason == "Left crew room") LastKnown.clear()
        AppLog.d(TAG, "[CREW] cleanup reason=$reason")

        // Reset UI immediately so Cancel / Leave never hangs waiting on network teardown.
        _state.update {
            it.copy(
                status = if (isConfigured) CrewConnectionStatus.IDLE else CrewConnectionStatus.NOT_CONFIGURED,
                riders = emptyList(),
                lost = LastKnown.update(emptyList()),
                hasLocalGps = lastLat != null && lastLon != null,
                statusMessage = if (isConfigured) reason else "Supabase keys not configured"
            )
        }

        if (ch != null) {
            scope.launch { cleanupChannel(ch, "leave") }
        }
    }

    private fun cancelStreams() {
        val snapshot = synchronized(streamJobs) {
            streamJobs.toList().also { streamJobs.clear() }
        }
        snapshot.forEach { it.cancel() }
    }

    private suspend fun cleanupChannel(ch: RealtimeChannel, reason: String) {
        AppLog.d(TAG, "[CREW] channel_cleanup_start ($reason)")
        runCleanupStep("untrack") { ch.untrack() }
        runCleanupStep("unsubscribe") { ch.unsubscribe() }
        runCleanupStep("removeChannel") { client?.realtime?.removeChannel(ch) }
        AppLog.d(TAG, "[CREW] channel_cleanup_done ($reason)")
    }

    private suspend fun runCleanupStep(label: String, block: suspend () -> Unit) {
        try {
            withTimeout(CLEANUP_TIMEOUT_MS) { block() }
        } catch (e: TimeoutCancellationException) {
            AppLog.w(TAG, "[CREW] cleanup_${label}_timeout")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "[CREW] cleanup_${label}_fail", e)
        }
    }

    /** Called directly from Location callbacks so GPS readiness updates even before lean calibration or room join. */
    fun updateLocalLocation(
        lat: Double,
        lon: Double,
        bearing: Float?,
        speedKmh: Int
    ) {
        lastLat = lat
        lastLon = lon
        checkArrival(lat, lon)
        if (bearing != null) lastBearing = bearing
        lastSpeedKmh = speedKmh

        if (!loggedFirstGps) {
            loggedFirstGps = true
            AppLog.d(TAG, "[CREW] gps_status has_fix=true speed_kmh=$speedKmh")
        }

        if (!_state.value.hasLocalGps) {
            _state.update { it.copy(hasLocalGps = true) }
        }

        val id = riderId
        if (id.isNotBlank()) {
            val changed = synchronized(riderMap) {
                val existing = riderMap[id]
                if (existing != null) {
                    riderMap[id] = existing.copy(
                        lat = lat,
                        lon = lon,
                        bearing = bearing ?: existing.bearing,
                        speedKmh = speedKmh,
                        lastSeenMs = System.currentTimeMillis()
                    )
                    true
                } else false
            }
            if (changed) publishRiders()
        }
    }

    fun updateLocalTelemetry(
        lat: Double?,
        lon: Double?,
        bearing: Float?,
        speedKmh: Int,
        leanDeg: Float
    ) {
        val resolvedLat = lat ?: lastLat
        val resolvedLon = lon ?: lastLon
        val resolvedBearing = bearing ?: lastBearing
        if (lat != null && lon != null) {
            lastLat = lat
            lastLon = lon
            if (!loggedFirstGps) {
                loggedFirstGps = true
                AppLog.d(TAG, "[CREW] gps_status has_fix=true speed_kmh=$speedKmh")
            }
            if (!_state.value.hasLocalGps) {
                _state.update { it.copy(hasLocalGps = true) }
            }
        }
        if (bearing != null) lastBearing = bearing
        lastSpeedKmh = speedKmh
        lastLeanDeg = leanDeg

        val id = riderId
        val ch = activeChannel
        val st = _state.value.status
        if (id.isBlank()) return

        val nowMs = System.currentTimeMillis()
        val name = _state.value.riderName
        val updatedLocal = synchronized(riderMap) {
            if (riderMap.containsKey(id)) {
                riderMap[id] = CrewRider(
                    riderId = id,
                    name = name,
                    lat = resolvedLat,
                    lon = resolvedLon,
                    bearing = resolvedBearing,
                    speedKmh = speedKmh,
                    leanDeg = leanDeg,
                    lastSeenMs = nowMs,
                    isSelf = true,
                    pinLat = pinLat, pinLon = pinLon, pinAtMs = pinAtMs
                )
                true
            } else false
        }

        if (ch == null || (st != CrewConnectionStatus.CONNECTED && st != CrewConnectionStatus.RECONNECTING)) {
            if (updatedLocal) publishRiders()
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastBroadcastAt < (if (com.leantrack.Options.batterySaver) 5000L else MIN_BROADCAST_INTERVAL_MS)) return
        lastBroadcastAt = nowElapsed

        if (updatedLocal) publishRiders()

        val packet = CrewTelemetryPacket(
            riderId = id,
            name = name,
            lat = resolvedLat,
            lon = resolvedLon,
            bearing = resolvedBearing,
            speedKmh = speedKmh,
            leanDeg = leanDeg,
            timestampMs = nowMs,
            pinLat = pinLat, pinLon = pinLon, pinAtMs = pinAtMs,
            blocked = if (hostId() == id) blocked.toList() else null,
            cleared = if (hostId() == id) HashMap(cleared) else null
        )

        if (!broadcastInFlight.compareAndSet(false, true)) return
        val myAttempt = attemptCounter.get()
        scope.launch {
            try {
                withTimeout(BROADCAST_TIMEOUT_MS) {
                    ch.broadcast(event = EVENT_TELEMETRY, message = packet)
                }
                if (attemptCounter.get() == myAttempt && _state.value.status == CrewConnectionStatus.RECONNECTING) {
                    val room = _state.value.roomCode
                    AppLog.d(TAG, "[CREW] broadcast_recovered room=$room")
                    _state.update {
                        if (it.status == CrewConnectionStatus.RECONNECTING) {
                            it.copy(
                                status = CrewConnectionStatus.CONNECTED,
                                statusMessage = "Connected to crew $room"
                            )
                        } else it
                    }
                }
            } catch (e: TimeoutCancellationException) {
                onBroadcastError(myAttempt, "Broadcast timed out (${BROADCAST_TIMEOUT_MS / 1000}s)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onBroadcastError(myAttempt, shortError(e))
            } finally {
                broadcastInFlight.set(false)
            }
        }
    }

    private fun onBroadcastError(attempt: Long, reason: String) {
        if (attemptCounter.get() != attempt) return
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastBroadcastWarnAt >= BROADCAST_WARN_INTERVAL_MS) {
            lastBroadcastWarnAt = nowElapsed
            AppLog.w(TAG, "[CREW] broadcast_fail: $reason")
        }
        _state.update {
            if (it.status == CrewConnectionStatus.CONNECTED) {
                it.copy(
                    status = CrewConnectionStatus.RECONNECTING,
                    statusMessage = "Connection interrupted, retrying…"
                )
            } else it
        }
    }

    private fun publishRiders() {
        val list = synchronized(riderMap) {
            riderMap.values.sortedWith(compareByDescending<CrewRider> { it.isSelf }.thenBy { it.name.lowercase(Locale.US) })
        }
        val lost = LastKnown.update(list)
        val host = hostId()
        val seen = list.map { r ->
            if (r.pinLat != null && (barred(r.riderId, host) || cleared[r.riderId] == r.pinAtMs || "${r.riderId}:${r.pinAtMs}" in hidden))
                r.copy(pinLat = null, pinLon = null, pinAtMs = 0L) else r
        }
        _state.update { it.copy(riders = seen, lost = lost, hostId = host, blocked = blocked) }
    }
}
