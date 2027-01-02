package com.leantrack

import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.Animatable
import com.leantrack.ui.LocalMoving
import com.leantrack.ui.movingState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import com.leantrack.ui.motionBlur
import androidx.compose.animation.core.snap
import com.leantrack.ui.morph
import com.leantrack.ui.LocalSharedScope
import com.leantrack.ui.LocalScreenScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.scaleOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.leantrack.ui.MapCards
import com.leantrack.crew.PinNav
import androidx.compose.foundation.layout.PaddingValues
import com.leantrack.ui.GpsDot
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.AnimatedVisibility
import com.leantrack.ui.crewPin
import com.leantrack.ui.metersBetween
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.crew.CrewConnectionStatus
import com.leantrack.crew.CrewManager
import com.leantrack.ride.RideConfig
import com.leantrack.ride.RidePoint
import com.leantrack.ride.RideRecorder
import com.leantrack.ride.RideStore
import com.leantrack.ui.CrewScreen
import com.leantrack.ui.LogsScreen
import com.leantrack.ui.FadingCompass
import com.leantrack.ui.HistoryScreen
import com.leantrack.ui.LiveFix
import com.leantrack.ui.LiveMap
import com.leantrack.ui.LiveMapState
import com.leantrack.ui.RideDetailScreen
import com.leantrack.ui.SettingsScreen
import com.leantrack.ui.drawLiveMap
import com.leantrack.ui.TileCache
import com.leantrack.ui.formatClock
import com.leantrack.ui.theme.GlassPanel
import com.leantrack.ui.theme.LeanPrimaryButton
import com.leantrack.ui.theme.LeanSecondaryButton
import com.leantrack.ui.theme.LeanTrackColorScheme
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.LocalGlassBackdropOrigin
import com.leantrack.ui.theme.LocalGlassEnabled
import com.leantrack.ui.theme.LocalGlassTilt
import com.leantrack.ui.theme.animatedLeanColor
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.*

private sealed interface Screen {
    data object Dashboard : Screen
    data object History : Screen
    data object Settings : Screen
    data object Crew : Screen
    data object Logs : Screen
    data class Detail(val id: Long) : Screen
}

class MainActivity : ComponentActivity(), SensorEventListener, LocationListener {
    private lateinit var engine: LeanEngine
    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private var lean by mutableFloatStateOf(0f)
    private var maxL by mutableFloatStateOf(0f)
    private var maxR by mutableFloatStateOf(0f)
    private var kmh by mutableStateOf<Int?>(null)
    private var liveLongG by mutableFloatStateOf(0f)
    private var prevSpeedMps = 0f
    private var prevSpeedAtMs = 0L
    private var fix by mutableStateOf<LiveFix?>(null)
    private var lastBearing: Float? = null
    private var calibrating by mutableStateOf(false)
    private var calibrationSeconds by mutableIntStateOf(0)
    private var calibrated by mutableStateOf(false)
    private var leanInvalid by mutableStateOf(false)
    private var screen by mutableStateOf<Screen>(Screen.Dashboard)
    private val appPrefs by lazy { getSharedPreferences("leantrack_settings", MODE_PRIVATE) }
    private var showLeanHud by mutableStateOf(true)
    private var showSpeedHud by mutableStateOf(true)
    private var heatMapEnabled by mutableStateOf(true)
    private var glassUiEnabled by mutableStateOf(true)
    private val mapState = LiveMapState()
    /** The dashboard's slide-in plays once per launch, not every time you come back to it. */
    private var introDone = false
    private val askLocation =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startGps() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        // Without this the system can lay its own band behind the navigation bar.
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        Options.load(applicationContext)
        Voice.init(applicationContext)
        engine = LeanEngine(getSharedPreferences("lean", MODE_PRIVATE))
        calibrated = engine.calibrated
        showLeanHud = appPrefs.getBoolean("show_lean_hud", true)
        showSpeedHud = appPrefs.getBoolean("show_speed_hud", true)
        heatMapEnabled = appPrefs.getBoolean("heat_map", true)
        glassUiEnabled = appPrefs.getBoolean("glass_ui", true)
        sensors = getSystemService(SensorManager::class.java)
        locations = getSystemService(LocationManager::class.java)
        RideStore.recoverParts(applicationContext, RideRecorder.activeId)
        AppLog.init(applicationContext)
        AppLog.i("RideMetric", AppLog.buildHeader())
        com.leantrack.ui.RiderProfile.load(this)
        CrewManager.init(applicationContext)
        com.leantrack.crew.CrewAlerts.start(applicationContext)
        if (savedInstanceState == null) askLocation.launch(permissionsToAsk())
        setContent {
            ScreenAwake()
            MaterialTheme(colorScheme = LeanTrackColorScheme) {
                LaunchedEffect(Unit) {
                    while (true) {
                        GpsStatus.refresh()
                        delay(1000)
                    }
                }
                Surface(color = LeanTrackColors.ScreenBackground, contentColor = LeanTrackColors.CrispWhite) {
                    val saved = rememberSaveableStateHolder()
                    @OptIn(ExperimentalSharedTransitionApi::class)
                    SharedTransitionLayout {
                    val shared = this
                    AnimatedContent(
                        targetState = screen,
                        transitionSpec = {
                            if (Options.reducedMotion) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                            else (fadeIn(tween(280)) + scaleIn(tween(320, easing = FastOutSlowInEasing), initialScale = 0.98f)) togetherWith
                                fadeOut(tween(280))
                        },
                        label = "screen"
                    ) { s ->
                        val key = when (s) {
                            Screen.Dashboard -> null
                            Screen.History -> "history"
                            Screen.Settings -> "settings"
                            Screen.Crew -> "crew"
                            Screen.Logs -> "logs"
                            is Screen.Detail -> "ride:${s.id}"
                        }
                        CompositionLocalProvider(LocalSharedScope provides shared, LocalScreenScope provides this, LocalMoving provides movingState()) {
                        saved.SaveableStateProvider(s.toString()) {
                        Box((if (key == null) Modifier else Modifier.morph(key, 24.dp)).then(motionBlur(incomingOnly = true)).fillMaxSize()) {
                        CompositionLocalProvider(LocalGlassEnabled provides (glassUiEnabled && !Options.batterySaver)) {
                            when (s) {
                                Screen.Dashboard -> Dashboard()
                                Screen.History -> HistoryScreen(
                                    onBack = { screen = Screen.Dashboard },
                                    onOpen = { screen = Screen.Detail(it) }
                                )
                                Screen.Crew -> CrewScreen(onBack = { screen = Screen.Dashboard })
                                Screen.Logs -> LogsScreen(onBack = { screen = Screen.Settings })
                                Screen.Settings -> SettingsScreen(
                                    onBack = { screen = Screen.Dashboard },
                                    showLean = showLeanHud, onShowLean = { saveSetting("show_lean_hud", it); showLeanHud = it },
                                    showSpeed = showSpeedHud, onShowSpeed = { saveSetting("show_speed_hud", it); showSpeedHud = it },
                                    heatMap = heatMapEnabled, onHeatMap = { saveSetting("heat_map", it); heatMapEnabled = it },
                                    glassUi = glassUiEnabled, onGlassUi = { saveSetting("glass_ui", it); glassUiEnabled = it },
                                    onOpenLogs = { screen = Screen.Logs },
                                    onExportDiagnostics = {
                                        val csv = engine.diagnosticsCsv()
                                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/csv"; putExtra(Intent.EXTRA_SUBJECT, "RideMetric raw sensor diagnostics"); putExtra(Intent.EXTRA_TEXT, csv) }
                                        startActivity(Intent.createChooser(send, "Export sensor diagnostics"))
                                    }
                                )
                                is Screen.Detail -> RideDetailScreen(
                                    id = s.id,
                                    onBack = { screen = Screen.History },
                                    onDeleted = { screen = Screen.History },
                                    heatMapEnabled = heatMapEnabled
                                )
                            }
                        }
                        }
                        }
                        }
                    }
                    }
                }
            }
        }
    }

    private fun saveSetting(key: String, value: Boolean) { appPrefs.edit().putBoolean(key, value).apply() }

    private fun permissionsToAsk(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        return list.toTypedArray()
    }

    private fun startGps() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        try {
            val recent = sequenceOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { it in locations.allProviders }
                .mapNotNull { provider -> runCatching { locations.getLastKnownLocation(provider) }.getOrNull() }
                .maxByOrNull { it.time }
            if (fix == null && recent != null) {
                fix = LiveFix(recent.latitude, recent.longitude, if (recent.hasBearing()) recent.bearing else lastBearing)
            }
            if (recent != null) {
                val f = fix ?: LiveFix(recent.latitude, recent.longitude, if (recent.hasBearing()) recent.bearing else lastBearing)
                val recentKmh = if (recent.hasSpeed() && recent.speed >= 0.8f) (recent.speed * 3.6f).roundToInt() else (kmh ?: 0)
                CrewManager.updateLocalLocation(f.lat, f.lon, f.bearing, recentKmh)
            }
            if (fine && LocationManager.GPS_PROVIDER in locations.allProviders) {
                locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
            }
            if (LocationManager.NETWORK_PROVIDER in locations.allProviders) {
                locations.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2500L, 0f, this)
            }
        } catch (e: SecurityException) {
            AppLog.w("RideMetric", "Location permission missing while starting updates", e)
        } catch (e: IllegalArgumentException) {
            AppLog.w("RideMetric", "Location provider unavailable", e)
        }
    }

    private var autoArmed = true
    private var fastFixes = 0

    private fun autoStartCheck(location: Location) {
        val now = location.speed * 3.6f
        if (now < RideConfig.AUTO_REARM_KMH) autoArmed = true
        if (RideRecorder.recording || !autoArmed) {
            fastFixes = 0
            return
        }
        val good = !location.hasAccuracy() || location.accuracy <= RideConfig.AUTO_START_MAX_ACCURACY_M
        fastFixes = if (good && now > RideConfig.AUTO_START_KMH) fastFixes + 1 else 0
        if (fastFixes >= RideConfig.AUTO_START_FIXES) {
            fastFixes = 0
            RideRecorder.start(applicationContext)
            Toast.makeText(this, "Ride started automatically", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleRide() {
        if (RideRecorder.recording) {
            autoArmed = false
            val saved = RideRecorder.stop(applicationContext)
            if (saved != null) {
                screen = Screen.Detail(saved.id)
            } else {
                Toast.makeText(this, "Ride too short to save", Toast.LENGTH_SHORT).show()
            }
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            askLocation.launch(permissionsToAsk())
        } else {
            RideRecorder.start(applicationContext)
        }
    }

    override fun onResume() {
        super.onResume()
        showLeanHud = appPrefs.getBoolean("show_lean_hud", true)
        showSpeedHud = appPrefs.getBoolean("show_speed_hud", true)
        heatMapEnabled = appPrefs.getBoolean("heat_map", true)
        glassUiEnabled = appPrefs.getBoolean("glass_ui", true)
        for (type in intArrayOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE)) {
            sensors.getDefaultSensor(type)?.let {
                sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        }
        startGps()
    }

    override fun onPause() {
        if (!RideRecorder.recording) {
            sensors.unregisterListener(this)
            locations.removeUpdates(this)
        }
        super.onPause()
    }

    override fun onDestroy() {
        sensors.unregisterListener(this)
        locations.removeUpdates(this)
        if (!isChangingConfigurations && RideRecorder.recording) RideRecorder.stop(applicationContext)
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            engine.onAccel(event.values)
            return
        }
        val degrees = engine.onGyro(event.values, event.timestamp)
        calibrating = engine.calibrating
        calibrationSeconds = engine.calibrationSecondsRemaining
        calibrated = engine.calibrated
        leanInvalid = calibrated && !calibrating && engine.outOfRange
        if (engine.consumeCalibrationFailed()) {
            Toast.makeText(this, "Calibration rejected: hold the bike still and try again", Toast.LENGTH_LONG).show()
        }
        if (SystemClock.elapsedRealtime() - engine.speedAt > 3000) { kmh = null; liveLongG = 0f }
        if (degrees != null) {
            lean = degrees
            maxR = max(maxR, degrees)
            maxL = max(maxL, -degrees)
            RideRecorder.onLean(degrees)
            val f = fix
            CrewManager.updateLocalTelemetry(f?.lat, f?.lon, f?.bearing, kmh ?: 0, degrees)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onLocationChanged(location: Location) {
        GpsStatus.onFix(location)
        if (location.hasBearing() && location.speed > 1.5f) lastBearing = location.bearing
        fix = LiveFix(location.latitude, location.longitude, lastBearing)
        val locKmh = if (location.hasSpeed()) {
            if (location.speed < 0.8f) 0 else (location.speed * 3.6f).roundToInt()
        } else {
            kmh ?: 0
        }
        CrewManager.updateLocalLocation(location.latitude, location.longitude, lastBearing, locKmh)
        if (!location.hasSpeed()) return
        val now = SystemClock.elapsedRealtime()
        val speedMps = if (location.speed < 0.8f) 0f else location.speed
        if (prevSpeedAtMs > 0L) {
            val dtS = (now - prevSpeedAtMs) / 1000f
            if (dtS in 0.5f..5f) {
                val rawG = ((speedMps - prevSpeedMps) / dtS / 9.81f).coerceIn(-1.5f, 1.5f)
                liveLongG += (rawG - liveLongG) * 0.45f
                if (abs(liveLongG) < 0.005f) liveLongG = 0f
            } else {
                liveLongG = 0f
            }
        }
        prevSpeedMps = speedMps
        prevSpeedAtMs = now
        engine.speed = location.speed
        engine.speedAt = now
        kmh = if (location.speed < 0.8f) 0 else (location.speed * 3.6f).roundToInt()
        RideRecorder.onFix(applicationContext, location)
        autoStartCheck(location)
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    @Composable
    private fun Dashboard() {
        val ctx = LocalContext.current
        val recording = RideRecorder.recording
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(recording) {
            while (recording) {
                now = SystemClock.elapsedRealtime()
                delay(500)
            }
        }
        val leanColor by animatedLeanColor(if (calibrated && !calibrating) lean else 0f)
        val crewState by CrewManager.state.collectAsState()
        var mapSize by remember { mutableStateOf(Size.Zero) }
        var backdropOrigin by remember { mutableStateOf(Offset.Zero) }
        val moving = LocalMoving.current
        val backdrop: DrawScope.(Size) -> Unit = { sz ->
            // Blurring a second copy of the map in every panel is costly, so pause it while the map is busy.
            TileCache.version.intValue
            if (mapState.touching || TileCache.loading || moving()) drawRect(LeanTrackColors.ScreenBackground, size = sz)
            else drawLiveMap(ctx, sz, fix, kmh, mapState, crewState.riders, crewState.lost)
        }

        var entered by remember { mutableStateOf(introDone) }
        LaunchedEffect(Unit) { entered = true; introDone = true }
        val enter by animateFloatAsState(if (entered) 1f else 0f, tween(550, easing = FastOutSlowInEasing), label = "enter")
        val pulse by rememberInfiniteTransition(label = "rec").animateFloat(
            0.3f, 1f,
            infiniteRepeatable(tween(750, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "recDot"
        )
        val shownKmh by animateIntAsState(kmh ?: 0, tween(350, easing = FastOutSlowInEasing), label = "speed")
        val gaugeLean by animateFloatAsState(lean, spring(dampingRatio = 1f, stiffness = 1200f), label = "gaugeLean")
        val tickL by animateFloatAsState(maxL, tween(300, easing = FastOutSlowInEasing), label = "tickL")
        val tickR by animateFloatAsState(maxR, tween(300, easing = FastOutSlowInEasing), label = "tickR")
        val rawLatG = if (calibrated && !calibrating) {
            tan(Math.toRadians(lean.toDouble())).toFloat().coerceIn(-2f, 2f)
        } else 0f
        val shownLatG by animateFloatAsState(rawLatG, tween(160, easing = FastOutSlowInEasing), label = "latG")
        val shownLongG by animateFloatAsState(liveLongG, tween(220, easing = FastOutSlowInEasing), label = "longG")
        val shownTotalG = hypot(shownLatG.toDouble(), shownLongG.toDouble()).toFloat()
        val longGColor = when {
            shownLongG >= 0.05f -> LeanTrackColors.HeatGreen
            shownLongG <= -0.05f -> LeanTrackColors.ApexOrangeRed
            else -> LeanTrackColors.StatValue
        }

        val crewLive = crewState.status == CrewConnectionStatus.CONNECTED || crewState.status == CrewConnectionStatus.RECONNECTING
        val crewDotColor = when (crewState.status) {
            CrewConnectionStatus.CONNECTED -> LeanTrackColors.HeatGreen
            CrewConnectionStatus.RECONNECTING -> LeanTrackColors.SignalAmber
            else -> LeanTrackColors.TelemetryCyan
        }

        Box(
            Modifier.fillMaxSize().background(LeanTrackColors.ScreenBackground)
                .onGloballyPositioned { backdropOrigin = it.positionInRoot() }
                .onSizeChanged { mapSize = Size(it.width.toFloat(), it.height.toFloat()) }
        ) {
            LiveMap(fix, kmh, mapState, Modifier.fillMaxSize(), crewState.riders, crewState.lost)

            CompositionLocalProvider(
                LocalGlassTilt provides (lean / 45f).coerceIn(-1f, 1f),
                LocalGlassBackdropOrigin provides backdropOrigin
            ) {
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // ---- Top bar: real-blur glass status + Crew pills left, centered icon buttons right ----
                    Row(
                        Modifier.fillMaxWidth().graphicsLayer { alpha = enter },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GlassPanel(
                            modifier = Modifier.height(42.dp),
                            shape = CircleShape,
                            backdrop = backdrop,
                            backdropSize = mapSize,
                            strength = 1.0f,
                            blurRadius = 14.dp,
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                Modifier.fillMaxHeight().animateContentSize(tween(400, easing = FastOutSlowInEasing)).padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                if (recording) {
                                    Box(Modifier.size(7.dp).background(LeanTrackColors.ApexOrangeRed.copy(alpha = pulse), CircleShape))
                                } else {
                                    GpsDot()
                                }
                                Text(
                                    if (recording) "REC ${formatClock(RideRecorder.elapsedMs(now))}"
                                    else when (GpsStatus.level) {
                                        GpsLevel.LOCKED -> "GPS ${GpsStatus.accuracyText()}".trim()
                                        GpsLevel.WEAK -> "GPS weak ${GpsStatus.accuracyText()}".trim()
                                        GpsLevel.SEARCHING -> "GPS searching"
                                    },
                                    color = if (recording) LeanTrackColors.ApexOrangeRed else LeanTrackColors.CrispWhite,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        GlassPanel(
                            modifier = Modifier.morph("crew", 21.dp).height(42.dp),
                            shape = CircleShape,
                            backdrop = backdrop,
                            backdropSize = mapSize,
                            strength = 1.0f,
                            blurRadius = 14.dp,
                            contentAlignment = Alignment.Center,
                            onClick = { screen = Screen.Crew }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(Modifier.size(7.dp).background(crewDotColor, CircleShape))
                                Text(
                                    if (crewLive) "${crewState.roomCode} · ${crewState.riders.size}" else "CREW",
                                    color = LeanTrackColors.CrispWhite,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            GlassPanel(
                                modifier = Modifier.morph("history", 21.dp).size(42.dp),
                                shape = CircleShape,
                                backdrop = backdrop,
                                backdropSize = mapSize,
                                strength = 1.0f,
                                blurRadius = 14.dp,
                                contentAlignment = Alignment.Center,
                                onClick = { screen = Screen.History }
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.ic_history),
                                    contentDescription = "Rides",
                                    modifier = Modifier.size(20.dp),
                                    colorFilter = ColorFilter.tint(LeanTrackColors.CrispWhite)
                                )
                            }
                            GlassPanel(
                                modifier = Modifier.morph("settings", 21.dp).size(42.dp),
                                shape = CircleShape,
                                backdrop = backdrop,
                                backdropSize = mapSize,
                                strength = 1.0f,
                                blurRadius = 14.dp,
                                contentAlignment = Alignment.Center,
                                onClick = { screen = Screen.Settings }
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.ic_settings),
                                    contentDescription = "Settings",
                                    modifier = Modifier.size(20.dp),
                                    colorFilter = ColorFilter.tint(LeanTrackColors.CrispWhite)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        crewLive,
                        enter = if (Options.reducedMotion) fadeIn(tween(150)) else fadeIn() + expandVertically(),
                        exit = if (Options.reducedMotion) fadeOut(tween(150)) else fadeOut() + shrinkVertically()
                    ) {
                        val pin = crewPin(crewState.riders)
                        val me = fix
                        var lastPin by remember { mutableStateOf(pin) }
                        SideEffect { if (pin != null) lastPin = pin }
                        Row(Modifier.padding(top = 8.dp)) {
                            LeanSecondaryButton(onClick = { CrewManager.dropPin() }, modifier = Modifier.height(40.dp)) {
                                Text(if (CrewManager.canPin) "Share my location" else "Pins off by crew host", fontSize = 13.sp)
                            }
                            AnimatedVisibility(
                                pin != null,
                                enter = if (Options.reducedMotion) fadeIn(tween(150)) else fadeIn(tween(260)) + expandHorizontally(tween(320), clip = false),
                                exit = if (Options.reducedMotion) fadeOut(tween(150)) else fadeOut(tween(200)) + shrinkHorizontally(tween(320), clip = false)
                            ) {
                                (pin ?: lastPin)?.let { p ->
                                    LeanSecondaryButton(
                                        onClick = { PinNav.tapped = p.riderId },
                                        modifier = motionBlur(8.dp).padding(start = 8.dp).height(40.dp)
                                    ) {
                                        val dist = if (me == null) "" else {
                                            val m = metersBetween(me.lat, me.lon, p.pinLat!!, p.pinLon!!)
                                            if (m < 1000) " ${m.roundToInt()} m" else " %.1f km".format(m / 1000)
                                        }
                                        Text("${if (p.isSelf) "Your pin" else p.name}$dist", fontSize = 13.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    // ---- Secondary map controls row: compass + recenter (only when needed) ----
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .graphicsLayer { alpha = enter },
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FadingCompass(
                                rotationDeg = mapState.rotationDeg,
                                visible = mapState.isRotated,
                                onResetNorth = { mapState.resetNorth() },
                                backdrop = backdrop,
                                backdropSize = mapSize
                            )
                            AnimatedVisibility(
                                !mapState.following,
                                enter = if (Options.reducedMotion) fadeIn(tween(150)) else fadeIn(tween(220)) + scaleIn(spring(dampingRatio = 0.7f, stiffness = 500f), initialScale = 0.5f),
                                exit = if (Options.reducedMotion) fadeOut(tween(150)) else fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.5f)
                            ) {
                                GlassPanel(
                                    modifier = motionBlur(8.dp).size(42.dp),
                                    shape = CircleShape,
                                    backdrop = backdrop,
                                    backdropSize = mapSize,
                                    strength = 1.0f,
                                    blurRadius = 14.dp,
                                    contentAlignment = Alignment.Center,
                                    onClick = { mapState.recenter() }
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.ic_fit),
                                        contentDescription = "Recenter",
                                        modifier = Modifier.size(20.dp),
                                        colorFilter = ColorFilter.tint(LeanTrackColors.CrispWhite)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    // Floats just above the deck, clear of the compass and recentre buttons.
                    MapCards(fix, crewState.riders, crewState.hostId, crewLive, backdrop, mapSize)

                    // ---- Unified Bottom Telemetry Deck (Lean + Speed + Live G-G + Controls) ----
                    // Shrinks to a slim bar while you look around the map, and grows back on recentre.
                    var compact by remember { mutableStateOf(!mapState.following) }
                    LaunchedEffect(mapState.following) { compact = !mapState.following }
                    val corner by animateDpAsState(if (compact) 34.dp else 26.dp, if (Options.reducedMotion) snap() else tween(320), label = "deckCorner")
                    // Sits above the deck to show it has a minimal and a detailed mode.
                    GlassPanel(
                        modifier = Modifier.padding(bottom = 6.dp).size(width = 56.dp, height = 30.dp)
                            .graphicsLayer { alpha = enter; translationY = if (Options.reducedMotion) 0f else (1f - enter) * 110.dp.toPx() },
                        shape = CircleShape,
                        backdrop = backdrop,
                        backdropSize = mapSize,
                        strength = 1.0f,
                        blurRadius = 14.dp,
                        contentAlignment = Alignment.Center,
                        onClick = { compact = !compact }
                    ) {
                        DeckArrow(compact)
                    }
                    GlassPanel(
                        modifier = Modifier.fillMaxWidth().blockTouches()
                            .pointerInput(Unit) {
                                var pulled = 0f
                                detectVerticalDragGestures(onDragStart = { pulled = 0f }) { change, dy ->
                                    change.consume()
                                    pulled += dy
                                    if (pulled > 24.dp.toPx()) compact = true
                                    if (pulled < -24.dp.toPx()) compact = false
                                }
                            }
                            .graphicsLayer { alpha = enter; translationY = if (Options.reducedMotion) 0f else (1f - enter) * 110.dp.toPx() },
                        shape = RoundedCornerShape(corner),
                        backdrop = backdrop,
                        backdropSize = mapSize,
                        strength = 1.0f,
                        blurRadius = 20.dp
                    ) {
                        AnimatedContent(
                            targetState = compact,
                            transitionSpec = {
                                if (Options.reducedMotion) fadeIn(tween(150)) togetherWith fadeOut(tween(100)) using SizeTransform { _, _ -> snap() }
                                else (fadeIn(tween(220, delayMillis = 80)) + scaleIn(tween(300, delayMillis = 60), initialScale = 0.94f)) togetherWith
                                    fadeOut(tween(100)) using SizeTransform(clip = true) { _, _ -> spring(dampingRatio = 0.82f, stiffness = 420f) }
                            },
                            contentAlignment = Alignment.BottomCenter,
                            label = "deck"
                        ) { small ->
                        val blur = motionBlur(12.dp)
                        if (small) Row(
                            blur.fillMaxWidth().clickable { compact = false }.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (showLeanHud) TelemetryCell(
                                label = if (calibrated && !calibrating) "LEAN" else "CALIBRATE",
                                value = if (leanInvalid) "--" else "${abs(lean).roundToInt()}°",
                                valueColor = leanColor,
                                modifier = Modifier.weight(1f)
                            )
                            if (showSpeedHud) TelemetryCell(
                                label = "SPEED",
                                value = if (kmh == null) "--" else "$shownKmh",
                                unit = "km/h",
                                modifier = Modifier.weight(1f)
                            )
                            if (!showLeanHud && !showSpeedHud) Spacer(Modifier.weight(1f))
                            LeanPrimaryButton(
                                onClick = { toggleRide() },
                                modifier = Modifier.weight(1.3f).height(46.dp)
                            ) { Crossfade(recording, label = "rideSmall") { r -> Text(if (r) "Stop ride" else "Start ride", fontSize = 14.sp, maxLines = 1) } }
                        } else
                        Column(
                            blur.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            if (showLeanHud) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1.35f).aspectRatio(1.75f), contentAlignment = Alignment.BottomCenter) {
                                        Canvas(Modifier.matchParentSize()) {
                                            val w = 11.dp.toPx()
                                            val radius = min(size.width / 2f, size.height) - w
                                            val c = Offset(size.width / 2f, size.height - w * 0.65f)
                                            val topLeft = c - Offset(radius, radius)
                                            val box = Size(radius * 2f, radius * 2f)
                                            val style = Stroke(w, cap = StrokeCap.Round)
                                            drawArc(Color.White.copy(alpha = 0.12f), 180f, 180f, false, topLeft, box, style = style)
                                            drawArc(leanColor, 270f, gaugeLean.coerceIn(-60f, 60f) * 1.5f, false, topLeft, box, style = style)
                                            for (mark in floatArrayOf(-tickL, tickR)) {
                                                val a = (270f + mark.coerceIn(-60f, 60f) * 1.5f) * PI.toFloat() / 180f
                                                val dir = Offset(cos(a), sin(a))
                                                drawLine(LeanTrackColors.GaugeTicks, c + dir * (radius - w * 0.85f), c + dir * (radius + w * 0.85f), 3.dp.toPx(), cap = StrokeCap.Round)
                                            }
                                        }
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                if (leanInvalid) "--" else "${abs(lean).roundToInt()}°",
                                                color = LeanTrackColors.LeanReadout,
                                                fontSize = 40.sp,
                                                fontWeight = FontWeight.Black
                                            )
                                            Text(
                                                when {
                                                    calibrating && calibrationSeconds > 0 -> "HOLD ${calibrationSeconds}s"
                                                    calibrating -> "CALIBRATING…"
                                                    !calibrated -> "TAP CALIBRATE"
                                                    leanInvalid -> "NO READING"
                                                    abs(lean) < 2f -> "UPRIGHT"
                                                    lean > 0f -> "RIGHT"
                                                    else -> "LEFT"
                                                },
                                                color = leanColor,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 1.sp
                                            )
                                        }
                                    }
                                    Column(
                                        Modifier.weight(1f).padding(start = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (showSpeedHud) {
                                            TelemetryCell(
                                                label = "SPEED",
                                                value = if (kmh == null) "--" else "$shownKmh",
                                                unit = "km/h",
                                                emphasize = true
                                            )
                                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
                                        }
                                        Row(Modifier.fillMaxWidth()) {
                                            TelemetryCell(
                                                label = "MAX LEFT",
                                                value = "${maxL.roundToInt()}°",
                                                modifier = Modifier.weight(1f)
                                            )
                                            TelemetryCell(
                                                label = "MAX RIGHT",
                                                value = "${maxR.roundToInt()}°",
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            } else if (showSpeedHud) {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.Bottom
                                ) {
                                    Text(
                                        if (kmh == null) "--" else shownKmh.toString(),
                                        color = LeanTrackColors.SpeedReadout,
                                        fontSize = 56.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "km/h",
                                        color = LeanTrackColors.UnitLabel,
                                        fontSize = 15.sp,
                                        modifier = Modifier.padding(bottom = 11.dp)
                                    )
                                }
                            }

                            if (showLeanHud || showSpeedHud) {
                                LiveGgStrip(
                                    lateralG = shownLatG,
                                    longitudinalG = shownLongG,
                                    totalG = shownTotalG,
                                    latColor = if (abs(shownLatG) >= 0.15f) leanColor else LeanTrackColors.StatValue,
                                    longColor = longGColor
                                )
                            }

                            // One control row: the height saved here goes to the lean gauge.
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (showLeanHud) {
                                    LeanSecondaryButton(
                                        onClick = { maxL = 0f; maxR = 0f; engine.calibrate(); calibrating = true; calibrationSeconds = 5 },
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp)
                                    ) { Text("Calibrate", fontSize = 13.sp, maxLines = 1) }
                                    LeanSecondaryButton(
                                        onClick = { maxL = 0f; maxR = 0f },
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp)
                                    ) { Text("Reset max", fontSize = 13.sp, maxLines = 1) }
                                }
                                LeanPrimaryButton(
                                    onClick = { toggleRide() },
                                    modifier = Modifier.weight(1.3f).height(46.dp)
                                ) { Crossfade(recording, label = "ride") { r -> Text(if (r) "Stop ride" else "Start ride", fontSize = 14.sp, maxLines = 1) } }
                            }
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveGgStrip(
    lateralG: Float,
    longitudinalG: Float,
    totalG: Float,
    latColor: Color,
    longColor: Color
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(LeanTrackColors.ScreenBackground.copy(alpha = 0.36f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Canvas(Modifier.size(40.dp)) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = size.minDimension * 0.46f
            drawCircle(Color.White.copy(alpha = 0.06f), r)
            drawCircle(LeanTrackColors.MutedSteel.copy(alpha = 0.48f), r, style = Stroke(1.dp.toPx()))
            drawCircle(LeanTrackColors.MutedSteel.copy(alpha = 0.26f), r * 0.55f, style = Stroke(1.dp.toPx()))
            drawLine(LeanTrackColors.MutedSteel.copy(alpha = 0.38f), Offset(cx - r, cy), Offset(cx + r, cy), 1.dp.toPx())
            drawLine(LeanTrackColors.MutedSteel.copy(alpha = 0.38f), Offset(cx, cy - r), Offset(cx, cy + r), 1.dp.toPx())
            val dot = Offset(
                cx + (longitudinalG / 1.5f).coerceIn(-1f, 1f) * r,
                cy + (-lateralG / 1.5f).coerceIn(-1f, 1f) * r
            )
            drawCircle(LeanTrackColors.SignalAmber.copy(alpha = 0.26f), 6.5.dp.toPx(), dot)
            drawCircle(LeanTrackColors.SignalAmber, 3.dp.toPx(), dot)
        }
        Box(Modifier.width(1.dp).height(30.dp).background(Color.White.copy(alpha = 0.12f)))
        TelemetryCell(
            label = "LAT G",
            value = String.format(Locale.US, "%.2f", abs(lateralG)),
            valueColor = latColor,
            compact = true,
            modifier = Modifier.weight(1f),
            align = Alignment.Start
        )
        TelemetryCell(
            label = "LONG G",
            value = formatSignedG(longitudinalG),
            valueColor = longColor,
            compact = true,
            modifier = Modifier.weight(1.05f),
            align = Alignment.CenterHorizontally
        )
        TelemetryCell(
            label = "TOTAL",
            value = String.format(Locale.US, "%.2f", totalG),
            unit = "G",
            compact = true,
            modifier = Modifier.weight(0.95f),
            align = Alignment.End
        )
    }
}

private fun formatSignedG(g: Float): String {
    val clean = if (abs(g) < 0.005f) 0f else g
    return if (clean == 0f) "0.00" else String.format(Locale.US, "%+.2f", clean)
}

@Composable
private fun TelemetryCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    emphasize: Boolean = false,
    compact: Boolean = false,
    valueColor: Color = LeanTrackColors.StatValue,
    align: Alignment.Horizontal = Alignment.CenterHorizontally
) {
    val valueSize = when {
        emphasize -> 34.sp
        compact -> 17.sp
        else -> 20.sp
    }
    Column(modifier, horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            label,
            color = LeanTrackColors.StatLabel,
            fontSize = if (compact) 9.sp else 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp
        )
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                color = valueColor,
                fontSize = valueSize,
                fontWeight = if (emphasize) FontWeight.Black else FontWeight.Bold
            )
            if (unit != null) {
                Spacer(Modifier.width(3.dp))
                Text(
                    unit,
                    color = LeanTrackColors.UnitLabel,
                    fontSize = if (compact) 10.sp else 11.sp,
                    modifier = Modifier.padding(bottom = if (compact) 2.dp else 3.dp)
                )
            }
        }
    }
}

/** Stops map gestures from passing through a panel to the map underneath. */
private fun Modifier.blockTouches(): Modifier = pointerInput(Unit) { detectTapGestures { } }

/** Chevron that points up to expand and down to collapse. It flips on every change, then nudges twice that way. */
@Composable
private fun DeckArrow(compact: Boolean) {
    val point by animateFloatAsState(
        if (compact) 1f else -1f,
        if (Options.reducedMotion) snap() else spring(dampingRatio = 0.55f, stiffness = 320f),
        label = "deckArrow"
    )
    val nudge = remember { Animatable(0f) }
    LaunchedEffect(compact) {
        nudge.snapTo(0f)
        if (Options.reducedMotion) return@LaunchedEffect
        delay(350)
        repeat(2) {
            nudge.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
            nudge.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
        }
    }
    val color = LeanTrackColors.CrispWhite
    val description = if (compact) "Expand dashboard" else "Collapse dashboard"
    Canvas(Modifier.size(width = 20.dp, height = 14.dp).semantics { contentDescription = description }) {
        val rise = 3.dp.toPx() * point
        val y = center.y - 3.dp.toPx() * nudge.value * (if (compact) 1f else -1f)
        val w = 2.5.dp.toPx()
        val tip = Offset(center.x, y - rise)
        drawLine(color, Offset(center.x - 7.dp.toPx(), y + rise), tip, w, cap = StrokeCap.Round)
        drawLine(color, tip, Offset(center.x + 7.dp.toPx(), y + rise), w, cap = StrokeCap.Round)
    }
}
