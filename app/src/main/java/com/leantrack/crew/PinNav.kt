package com.leantrack.crew

import androidx.compose.runtime.*

/** Which pin this rider gets directions to, and which pin's card is open. */
object PinNav {
    var chosen by mutableStateOf<String?>(null)
    /** Directions were switched off: only pins dropped after this take over again. */
    var offBefore by mutableLongStateOf(0L)
    var tapped by mutableStateOf<String?>(null)

    fun active(riders: List<CrewRider>): CrewRider? {
        val pins = riders.filter { it.pinLat != null && it.pinLon != null }
        return pins.firstOrNull { it.riderId == chosen }
            ?: pins.maxByOrNull { it.pinAtMs }?.takeIf { it.pinAtMs > offBefore }
    }

    fun directions(id: String, on: Boolean, riders: List<CrewRider>) {
        if (on) {
            chosen = id
        } else {
            chosen = null
            offBefore = riders.maxOfOrNull { it.pinAtMs } ?: 0L
        }
    }

    fun reset() {
        chosen = null; offBefore = 0L; tapped = null
    }
}
