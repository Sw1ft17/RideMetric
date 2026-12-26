package com.leantrack.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
private fun Readout(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = LeanTrackColors.UnitLabel, fontSize = 11.sp)
        Text(value, color = LeanTrackColors.CrispWhite, maxLines = 1,
            style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun Chip(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(14.dp))
            .background(if (active) LeanTrackColors.ApexOrangeRed else LeanTrackColors.GaugeTrack)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(label, color = LeanTrackColors.CrispWhite, fontSize = 14.sp) }
}

@Composable
internal fun RideReplayDialog(ride: Ride, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val total = ride.points.last().tMs.toFloat().coerceAtLeast(1f)
    var t by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(true) }
    // How long the whole ride takes to play back, in seconds.
    var length by remember { mutableIntStateOf(30) }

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

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(LeanTrackColors.ScreenBackground).safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("‹  Replay", Modifier.clickable(onClick = onClose).padding(8.dp), color = LeanTrackColors.CrispWhite, fontSize = 20.sp)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)).clipToBounds()) {
                val w = constraints.maxWidth.toFloat()
                val h = constraints.maxHeight.toFloat()
                val pad = minOf(w, h) * 0.12f
                val proj = remember(w, h) { MapProjection(ride.points, w, h, pad) }
                Canvas(Modifier.fillMaxSize()) { drawReplayMap(ctx, ride, proj, momentAt(ride, t)) }
            }
            Text(MapAttribution, color = LeanTrackColors.UnitLabel, fontSize = 10.sp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Readout("KM/H", "${now.kmh.roundToInt()}", Modifier.weight(1f))
                Readout("LEAN", "${abs(now.lean).roundToInt()}°" + if (now.lean < -0.5f) " L" else if (now.lean > 0.5f) " R" else "", Modifier.weight(1f))
                Readout("LONG G", "%+.2f".format(now.g), Modifier.weight(1f))
                Readout("ALT M", "${now.alt.roundToInt()}", Modifier.weight(1f))
            }
            // Lean bar and elevation line, both moving with the playhead.
            Canvas(Modifier.fillMaxWidth().height(70.dp)) {
                val mid = size.width / 2f
                drawRect(LeanTrackColors.GaugeTrack, size = Size(size.width, 8.dp.toPx()))
                val reach = (now.lean / 60f).coerceIn(-1f, 1f) * mid
                drawRect(leanColorFor(abs(now.lean)), Offset(minOf(mid, mid + reach), 0f), Size(abs(reach), 8.dp.toPx()))
                val low = ride.points.minOf { it.altitudeM }
                val span = (ride.points.maxOf { it.altitudeM } - low).coerceAtLeast(5f)
                fun at(ms: Float, alt: Float) = Offset(ms / total * size.width, size.height - (alt - low) / span * (size.height - 20.dp.toPx()))
                val step = (ride.points.size / 200).coerceAtLeast(1)
                val line = ride.points.filterIndexed { i, _ -> i % step == 0 }
                for (i in 1 until line.size) drawLine(LeanTrackColors.TelemetryCyan, at(line[i - 1].tMs.toFloat(), line[i - 1].altitudeM), at(line[i].tMs.toFloat(), line[i].altitudeM), 2.dp.toPx())
                drawCircle(LeanTrackColors.CrispWhite, 5.dp.toPx(), at(t, now.alt), style = Stroke(2.dp.toPx()))
            }
            Slider(value = t / total, onValueChange = { playing = false; t = it * total },
                colors = SliderDefaults.colors(thumbColor = LeanTrackColors.ApexOrangeRed, activeTrackColor = LeanTrackColors.ApexOrangeRed))
            Text("${formatClock(t.toLong())} / ${formatClock(total.toLong())}", Modifier.align(Alignment.CenterHorizontally),
                color = LeanTrackColors.UnitLabel, style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(if (playing) "Pause" else "Play", true, Modifier.weight(1.5f)) {
                    if (!playing && t >= total) t = 0f
                    playing = !playing
                }
                for (s in listOf(15, 30, 60)) Chip("$s s", length == s, Modifier.weight(1f)) { length = s }
            }
        }
    }
}
