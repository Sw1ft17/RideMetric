package com.leantrack.ui

import com.leantrack.Options
import androidx.compose.animation.Crossfade
import android.content.Intent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.leantrack.ui.theme.GlassPanel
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
private fun RowScope.CardButton(label: String, onClick: () -> Unit) {
    LeanSecondaryButton(onClick = onClick, modifier = Modifier.weight(1f).height(40.dp),
        contentPadding = PaddingValues(horizontal = 8.dp)) { Crossfade(label, label = "card") { Text(it, fontSize = 13.sp, maxLines = 1) } }
}

/** One compact card for whichever crew pin or gas station was tapped. */
@Composable
internal fun MapCards(
    fix: LiveFix?, riders: List<CrewRider>, hostId: String?, inCrew: Boolean,
    backdrop: (DrawScope.(Size) -> Unit)?, backdropSize: Size
) {
    val ctx = LocalContext.current
    val tappedPin = riders.firstOrNull { it.riderId == PinNav.tapped && it.pinLat != null }
    val current: Any? = tappedPin ?: Fuel.selected
    // Keeps the last card's contents while it animates away.
    var last by remember { mutableStateOf<Any?>(null) }
    SideEffect { if (current != null) last = current }
    AnimatedVisibility(
        current != null,
        enter = if (Options.reducedMotion) fadeIn(tween(150)) else fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 3 },
        exit = if (Options.reducedMotion) fadeOut(tween(150)) else fadeOut(tween(160)) + slideOutVertically(tween(200)) { it / 3 }
    ) {
        val pin = (current ?: last) as? CrewRider
        val station = (current ?: last) as? Station
        val close = { PinNav.tapped = null; Fuel.selected = null }
        GlassPanel(
            modifier = motionBlur(12.dp).fillMaxWidth().padding(bottom = 8.dp).pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(22.dp),
            backdrop = backdrop,
            backdropSize = backdropSize,
            blurRadius = 16.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        val title = if (pin != null) { if (pin.isSelf) "Your pin" else "${pin.name}'s pin" } else station?.name.orEmpty()
                        val where = if (pin?.pinLat != null && pin.pinLon != null) away(fix, pin.pinLat, pin.pinLon)
                            else if (station != null) away(fix, station.lat, station.lon) else ""
                        Text(title, color = LeanTrackColors.CrispWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (where.isNotEmpty()) Text("$where straight line", color = LeanTrackColors.UnitLabel, fontSize = 12.sp)
                    }
                    Text("✕", Modifier.clip(CircleShape).clickable { close() }.padding(horizontal = 12.dp, vertical = 8.dp),
                        color = LeanTrackColors.UnitLabel, fontSize = 16.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pin != null) {
                        val on = PinNav.active(riders)?.riderId == pin.riderId
                        val self = riders.firstOrNull { it.isSelf }?.riderId
                        CardButton(if (on) "Directions: on" else "Directions: off") { PinNav.directions(pin.riderId, !on, riders) }
                        if (pin.isSelf || (self != null && self == hostId)) CardButton("Remove") {
                            CrewManager.removePin(pin.riderId); close()
                        }
                    } else if (station != null) {
                        if (inCrew && CrewManager.canPin) CardButton("Pin for crew") {
                            CrewManager.dropPin(station.lat, station.lon); close()
                        }
                        CardButton("Google Maps") {
                            val uri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${station.lat},${station.lon}")
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        }
                    }
                }
            }
        }
    }
}
