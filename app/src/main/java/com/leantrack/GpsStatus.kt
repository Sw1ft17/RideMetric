package com.leantrack

import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

enum class GpsLevel { SEARCHING, WEAK, LOCKED }

/** What the phone's GPS is doing right now, worked out from the fixes that arrive, so it can also go back to searching. */
object GpsStatus {
    /** A horizontal error worse than this many metres counts as a weak signal. */
    const val WEAK_ABOVE_M = 30f

    /** No fix for this long counts as a lost signal. */
    const val STALE_MS = 6000L

    var level by mutableStateOf(GpsLevel.SEARCHING)
        private set
    var accuracyM by mutableStateOf<Float?>(null)
        private set
    private var lastFixAt = 0L
    private var changingSince = 0L

    fun onFix(location: Location) {
        lastFixAt = SystemClock.elapsedRealtime()
        accuracyM = if (location.hasAccuracy()) location.accuracy else null
        refresh()
    }

    /** Call about once a second, so a lost signal shows up even when no fixes are arriving. */
    fun refresh() {
        val age = SystemClock.elapsedRealtime() - lastFixAt
        val next = when {
            lastFixAt == 0L || age > STALE_MS -> GpsLevel.SEARCHING
            (accuracyM ?: 0f) > (if (level == GpsLevel.WEAK) WEAK_ABOVE_M - 8f else WEAK_ABOVE_M) -> GpsLevel.WEAK
            else -> GpsLevel.LOCKED
        }
        // Locked and weak must hold for 3 s before swapping, so a borderline signal doesn't flicker.
        val now = SystemClock.elapsedRealtime()
        if (next == level) changingSince = 0L
        else if (next == GpsLevel.SEARCHING || level == GpsLevel.SEARCHING) level = next
        else if (changingSince == 0L) changingSince = now
        else if (now - changingSince >= 3000L) level = next
        if (next == level) changingSince = 0L
    }

    /** Text like "±8 m", or empty when the accuracy isn't known. */
    fun accuracyText(): String = accuracyM?.let { "±${it.roundToInt()} m" } ?: ""
}
