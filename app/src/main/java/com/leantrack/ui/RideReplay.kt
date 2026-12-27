package com.leantrack.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.ride.Ride
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.leanColorFor
import kotlin.math.abs
import kotlin.math.roundToInt

/** The ride at one moment, blended between the two recorded samples around it. */
private class Moment(val index: Int, val f: Float, val kmh: Float, val lean: Float, val g: Float, val alt: Float)

private fun momentAt(ride: Ride, t: Float): Moment {
    val p = ride.points
    var lo = 0
    var hi = p.lastIndex
    while (lo < hi) {
        val mid = (lo + hi + 1) / 2
        if (p[mid].tMs <= t) lo = mid else hi = mid - 1
    }
    val a = p[lo]
    val b = p[minOf(lo + 1, p.lastIndex)]
    val f = if (b.tMs > a.tMs) ((t - a.tMs) / (b.tMs - a.tMs)).coerceIn(0f, 1f) else 0f
    fun mix(x: Float, y: Float) = x + (y - x) * f
    return Moment(lo, f, mix(a.kmh, b.kmh), mix(a.lean, b.lean), mix(a.longitudinalG, b.longitudinalG), mix(a.altitudeM, b.altitudeM))
}

/** Map, whole route faintly, the part ridden so far in lean colours, and the rider. */
private fun DrawScope.drawReplayMap(ctx: Context, ride: Ride, proj: MapProjection, now: Moment) {
    drawRect(LeanTrackColors.ScreenBackground)
    drawTiles(ctx, proj.tiles())
    val width = 4.dp.toPx()
    for (i in 1..ride.points.lastIndex) {
        drawLine(LeanTrackColors.MutedSteel.copy(alpha = 0.35f), proj.at(i - 1), proj.at(i), width, StrokeCap.Round)
    }
    for (i in 1..now.index) {
        drawLine(leanColorFor(abs(ride.points[i].lean)), proj.at(i - 1), proj.at(i), width, StrokeCap.Round)
    }
    drawEndBadges(proj.at(0), proj.at(ride.points.lastIndex), 13.dp.toPx())
    val from = proj.at(now.index)
    val to = proj.at(minOf(now.index + 1, ride.points.lastIndex))
    val me = from + (to - from) * now.f
    val colour = leanColorFor(abs(now.lean))
    drawLine(colour, from, me, width, StrokeCap.Round)
    drawCircle(colour.copy(alpha = 0.25f), 16.dp.toPx(), me)
    drawCircle(LeanTrackColors.CrispWhite, 8.dp.toPx(), me)
    drawCircle(colour, 6.dp.toPx(), me)
}

@Composable
private fun Readout(label: String, value: String, modifier: Modifier, color: Color = LeanTrackColors.CrispWhite) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = LeanTrackColors.UnitLabel, fontSize = 10.sp)
        Text(value, color = color, maxLines = 1,
            style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun Chip(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val fill by animateColorAsState(if (active) LeanTrackColors.ApexOrangeRed else LeanTrackColors.GaugeTrack, label = "chip")
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(fill).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(label, color = LeanTrackColors.CrispWhite, fontSize = 14.sp, maxLines = 1) }
}

/** A thin progress line with a round handle; touch or drag anywhere on it. */
@Composable
private fun Scrubber(progress: Float, modifier: Modifier, onSeek: (Float) -> Unit) {
    val seek by rememberUpdatedState(onSeek)
    Canvas(
        modifier.height(32.dp).pointerInput(Unit) {
            val inset = 8.dp.toPx()
            fun at(x: Float) = ((x - inset) / (size.width - inset * 2)).coerceIn(0f, 1f)
            awaitEachGesture {
                val down = awaitFirstDown()
                seek(at(down.position.x))
                drag(down.id) { seek(at(it.position.x)); it.consume() }
            }
        }
    ) {
        val inset = 8.dp.toPx()
        val y = size.height / 2
        val x = inset + (size.width - inset * 2) * progress
        val w = 4.dp.toPx()
        drawLine(LeanTrackColors.GaugeTrack, Offset(inset, y), Offset(size.width - inset, y), w, StrokeCap.Round)
        drawLine(LeanTrackColors.ApexOrangeRed, Offset(inset, y), Offset(x, y), w, StrokeCap.Round)
        drawCircle(LeanTrackColors.CrispWhite, 7.dp.toPx(), Offset(x, y))
    }
}

@Composable
internal fun RideReplayScreen(ride: Ride, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val total = ride.points.last().tMs.toFloat().coerceAtLeast(1f)
    var t by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(true) }
    // How long the whole ride takes to play back, in seconds.
    var length by remember { mutableIntStateOf(30) }
    // Rides without GPS altitude would only show a row of zeros.
    val hasAlt = remember { ride.points.any { it.altitudeM != 0f } }

    LaunchedEffect(playing, length) {
        var last = withFrameMillis { it }
        while (playing) {
            val frame = withFrameMillis { it }
            t = (t + (frame - last) * total / (length * 1000f)).coerceAtMost(total)
            last = frame
            if (t >= total) playing = false
        }
    }
    val now = momentAt(ride, t)
    val timeStyle = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum", color = LeanTrackColors.UnitLabel)

    Column(Modifier.fillMaxSize().background(LeanTrackColors.ScreenBackground).safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("‹  Replay", Modifier.clickable(onClick = onClose).padding(vertical = 8.dp), color = LeanTrackColors.CrispWhite,
            fontSize = 20.sp, fontWeight = FontWeight.Bold)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)).clipToBounds()) {
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val pad = minOf(w, h) * 0.12f
            val proj = remember(w, h) { MapProjection(ride.points, w, h, pad) }
            Canvas(Modifier.fillMaxSize()) { drawReplayMap(ctx, ride, proj, momentAt(ride, t)) }
            Text(MapAttribution, Modifier.align(Alignment.BottomEnd).padding(8.dp), color = LeanTrackColors.UnitLabel, fontSize = 9.sp)
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(LeanTrackColors.GaugeTrack).padding(vertical = 10.dp)) {
            Readout("KM/H", "${now.kmh.roundToInt()}", Modifier.weight(1f))
            val side = if (now.lean < -0.5f) " L" else if (now.lean > 0.5f) " R" else ""
            Readout("LEAN", "${abs(now.lean).roundToInt()}°$side", Modifier.weight(1f), leanColorFor(abs(now.lean)))
            Readout("LONG G", "%+.2f".format(now.g), Modifier.weight(1f))
            if (hasAlt) Readout("ALT M", "${now.alt.roundToInt()}", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatClock(t.toLong()), style = timeStyle)
            Scrubber(t / total, Modifier.weight(1f)) { playing = false; t = it * total }
            Text(formatClock(total.toLong()), style = timeStyle)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (playing) "Pause" else "Play", true, Modifier.weight(1.5f)) {
                if (!playing && t >= total) t = 0f
                playing = !playing
            }
            for (s in listOf(15, 30, 60)) Chip("$s s", length == s, Modifier.weight(1f)) { length = s }
        }
    }
}
