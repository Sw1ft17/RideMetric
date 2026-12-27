package com.leantrack.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.crew.CrewManager
import com.leantrack.crew.CrewRider
import com.leantrack.crew.PinNav
import com.leantrack.ui.theme.LeanSecondaryButton
import com.leantrack.ui.theme.LeanTrackColors

private fun away(fix: LiveFix?, lat: Double, lon: Double): String {
    if (fix == null) return ""
    val m = metersBetween(fix.lat, fix.lon, lat, lon)
    return if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000)
}

@Composable
private fun Chip(label: String, onClick: () -> Unit) {
    LeanSecondaryButton(onClick = onClick, modifier = Modifier.height(40.dp)) { Text(label, fontSize = 13.sp, maxLines = 1) }
}

/** The card for whichever crew pin or gas station was tapped. */
@Composable
internal fun MapCards(fix: LiveFix?, riders: List<CrewRider>, hostId: String?, inCrew: Boolean) {
    val ctx = LocalContext.current
    val tappedPin = riders.firstOrNull { it.riderId == PinNav.tapped && it.pinLat != null }
    val current: Any? = tappedPin ?: Fuel.selected
    // Keeps the last card's contents while it animates away.
    var last by remember { mutableStateOf<Any?>(null) }
    SideEffect { if (current != null) last = current }
    AnimatedVisibility(current != null) {
        val pin = (current ?: last) as? CrewRider
        val station = (current ?: last) as? Station
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pin != null) {
                val on = PinNav.active(riders)?.riderId == pin.riderId
                val self = riders.firstOrNull { it.isSelf }?.riderId
                Text("${if (pin.isSelf) "Your pin" else pin.name + "'s pin"} · ${away(fix, pin.pinLat!!, pin.pinLon!!)}",
                    color = LeanTrackColors.CrispWhite, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(if (on) "Directions: on" else "Directions: off") { PinNav.directions(pin.riderId, !on, riders) }
                    if (pin.isSelf || (self != null && self == hostId)) Chip("Remove") {
                        CrewManager.removePin(pin.riderId); PinNav.tapped = null
                    }
                    Chip("Close") { PinNav.tapped = null }
                }
            } else if (station != null) {
                Text("${station.name} · ${away(fix, station.lat, station.lon)} straight line",
                    color = LeanTrackColors.CrispWhite, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (inCrew && CrewManager.canPin) Chip("Pin for crew") {
                        CrewManager.dropPin(station.lat, station.lon); Fuel.selected = null
                    }
                    Chip("Google Maps") {
                        val uri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${station.lat},${station.lon}")
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }
                    Chip("Close") { Fuel.selected = null }
                }
            }
        }
    }
}
