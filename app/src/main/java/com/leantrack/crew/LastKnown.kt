package com.leantrack.crew

import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A rider we've stopped hearing from, at the last place they reported. */
data class LostRider(val rider: CrewRider, val minutes: Int)

@Serializable
private data class Spot(val riderId: String, val name: String, val lat: Double, val lon: Double, val seenMs: Long)

@Serializable
private data class SavedSpots(val room: String, val spots: List<Spot>)

/** Remembers where crew mates were, and keeps it across app restarts for when there's no signal. */
object LastKnown {
    private const val KEY = "last_known"
    private const val STALE_MS = 20_000L
    private const val EXPIRE_MS = 60 * 60_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val spots = LinkedHashMap<String, Spot>()
    private var room = ""
    private var prefs: SharedPreferences? = null
    private var written: String? = null

    @Synchronized
    fun load(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        written = p.getString(KEY, null)
        val saved = written?.let { runCatching { json.decodeFromString(SavedSpots.serializer(), it) }.getOrNull() } ?: return
        room = saved.room
        saved.spots.forEach { spots[it.riderId] = it }
    }

    /** Spots belong to one room: joining a different one forgets them. */
    @Synchronized
    fun enter(newRoom: String) {
        if (newRoom != room) spots.clear()
        room = newRoom
        save()
    }

    @Synchronized
    fun clear() {
        spots.clear()
        save()
    }

    /** Records everyone heard from recently and returns those who have gone quiet. */
    @Synchronized
    fun update(riders: Collection<CrewRider>, now: Long = System.currentTimeMillis()): List<LostRider> {
        val fresh = HashSet<String>()
        for (r in riders) {
            val lat = r.lat ?: continue
            val lon = r.lon ?: continue
            if (r.isSelf) continue
            if (now - r.lastSeenMs < STALE_MS) fresh.add(r.riderId)
            val known = spots[r.riderId]
            if (known == null || r.lastSeenMs > known.seenMs) spots[r.riderId] = Spot(r.riderId, r.name, lat, lon, r.lastSeenMs)
        }
        spots.values.removeAll { now - it.seenMs > EXPIRE_MS }
        return spots.values.filter { it.riderId !in fresh }.map {
            LostRider(
                CrewRider(riderId = it.riderId, name = it.name, lat = it.lat, lon = it.lon, lastSeenMs = it.seenMs),
                ((now - it.seenMs) / 60_000L).toInt()
            )
        }
    }

    @Synchronized
    fun save() {
        val text = json.encodeToString(SavedSpots.serializer(), SavedSpots(room, spots.values.toList()))
        if (text == written) return
        written = text
        prefs?.edit()?.putString(KEY, text)?.apply()
    }
}
