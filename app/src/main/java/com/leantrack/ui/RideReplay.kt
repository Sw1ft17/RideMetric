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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import kotlin.math.log2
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

private class Highlight(val index: Int, val title: String, val value: String)

private fun highlights(ride: Ride): List<Highlight> {
    val p = ride.points
    val top = p.indices.maxByOrNull { p[it].kmh } ?: 0
    val left = p.indices.minByOrNull { p[it].lean } ?: 0
    val right = p.indices.maxByOrNull { p[it].lean } ?: 0
    return buildList {
        if (p[top].kmh > 5f) add(Highlight(top, "TOP SPEED", "${p[top].kmh.roundToInt()} km/h"))
        if (p[left].lean < -10f) add(Highlight(left, "MAX LEFT", "${abs(p[left].lean).roundToInt()}°"))
        if (p[right].lean > 10f) add(Highlight(right, "MAX RIGHT", "${p[right].lean.roundToInt()}°"))
    }
}

/**
 * Chase camera: starts on the whole route, dives to the rider, pulls back out at the end.
 * It depends only on [t], so scrubbing (and later video export) gives the same picture.
 */
private fun DrawScope.drawReplayMap(ctx: Context, ride: Ride, t: Float, total: Float, window: Float, marks: List<Highlight>) {
    val pts = ride.points
    val xs = pts.minOf { worldX(it.lon) }..pts.maxOf { worldX(it.lon) }
    val ys = pts.minOf { worldY(it.lat) }..pts.maxOf { worldY(it.lat) }
    val fit = log2(minOf(size.width * 0.75 / ((xs.endInclusive - xs.start).coerceAtLeast(1e-7) * 384), size.height * 0.6 / ((ys.endInclusive - ys.start).coerceAtLeast(1e-7) * 384))).coerceIn(3.0, 16.0)

    var lat = 0.0
    var lon = 0.0
    var kmh = 0f
    for (k in -2..2) {
        val m = momentAt(ride, (t + k * window / 2f).coerceIn(0f, total))
        val a = pts[m.index]
        val b = pts[minOf(m.index + 1, pts.lastIndex)]
        lat += (a.lat + (b.lat - a.lat) * m.f) / 5
        lon += (a.lon + (b.lon - a.lon) * m.f) / 5
        kmh += m.kmh / 5
    }
    val p = t / total
    val edge = (minOf(p, 1f - p) / 0.1f).coerceIn(0f, 1f)
    val dive = (edge * edge * (3f - 2f * edge)).toDouble()
    val zoom = fit + (16.0 - (kmh / 100.0).coerceIn(0.0, 1.2) - fit) * dive
    val midLat = (pts.minOf { it.lat } + pts.maxOf { it.lat }) / 2
    val midLon = (pts.minOf { it.lon } + pts.maxOf { it.lon }) / 2
    val proj = FollowProjection(midLat + (lat - midLat) * dive, midLon + (lon - midLon) * dive, zoom,
        size.width, size.height, size.width / 2f, size.height * 0.45f)
    fun at(i: Int) = proj.at(pts[i].lat, pts[i].lon)

    drawRect(LeanTrackColors.ScreenBackground)
    drawTiles(ctx, proj.tiles())
    val now = momentAt(ride, t)
    val width = 5.dp.toPx()
    for (i in now.index + 1..pts.lastIndex) drawLine(LeanTrackColors.MutedSteel.copy(alpha = 0.35f), at(i - 1), at(i), width * 0.6f, StrokeCap.Round)
    val from = at(now.index)
    val me = from + (at(minOf(now.index + 1, pts.lastIndex)) - from) * now.f
    val tail = Path()
    val start = at((now.index - 20).coerceAtLeast(0))
    tail.moveTo(start.x, start.y)
    for (i in (now.index - 19).coerceAtLeast(1)..now.index) at(i).let { tail.lineTo(it.x, it.y) }
    tail.lineTo(me.x, me.y)
    drawPath(tail, leanColorFor(abs(now.lean)).copy(alpha = 0.22f), style = Stroke(width * 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    for (i in 1..now.index) drawLine(leanColorFor(abs(pts[i].lean)), at(i - 1), at(i), width, StrokeCap.Round)
    val colour = leanColorFor(abs(now.lean))
    drawLine(colour, from, me, width, StrokeCap.Round)
    drawEndBadges(at(0), at(pts.lastIndex), 13.dp.toPx())
    // A ring bursts from each highlight as the rider reaches it.
    for (h in marks) {
        val age = (t - pts[h.index].tMs) / (window * 1.5f)
        if (age in 0f..1f) drawCircle(LeanTrackColors.ApexOrangeRed.copy(alpha = 1f - age), 10.dp.toPx() + 60.dp.toPx() * age, at(h.index), style = Stroke(3.dp.toPx()))
    }
    drawCircle(colour.copy(alpha = 0.25f), 22.dp.toPx(), me)
    drawCircle(LeanTrackColors.CrispWhite, 9.dp.toPx(), me)
    drawCircle(colour, 6.dp.toPx(), me)
}

/** A half dial with a bike that tips over as the rider leans. */
@Composable
private fun LeanDial(lean: Float, modifier: Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height - 6.dp.toPx())
        val r = minOf(size.width / 2f, size.height) - 8.dp.toPx()
        val box = Offset(c.x - r, c.y - r)
        val arc = Size(r * 2, r * 2)
        val colour = leanColorFor(abs(lean))
        val w = 6.dp.toPx()
        drawArc(LeanTrackColors.GaugeTrack, 180f, 180f, false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
        drawArc(colour, 270f, lean.coerceIn(-65f, 65f), false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
        rotate(lean.coerceIn(-65f, 65f), c) {
            drawLine(LeanTrackColors.CrispWhite, c, Offset(c.x, c.y - r * 0.7f), 5.dp.toPx(), StrokeCap.Round)
            drawCircle(colour, 7.dp.toPx(), Offset(c.x, c.y - r * 0.7f))
            drawLine(LeanTrackColors.CrispWhite, Offset(c.x - 11.dp.toPx(), c.y - r * 0.5f), Offset(c.x + 11.dp.toPx(), c.y - r * 0.5f), 3.dp.toPx(), StrokeCap.Round)
        }
    }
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
        val window = total / length * 1.2f
        val marks = remember { highlights(ride) }
        val travelled = remember {
            ride.points.zipWithNext { a, b ->
                val out = FloatArray(1)
                android.location.Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, out)
                out[0]
            }.runningFold(0f, Float::plus)
        }
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)).clipToBounds()) {
            Canvas(Modifier.fillMaxSize()) { drawReplayMap(ctx, ride, t, total, window, marks) }
            val shout = marks.lastOrNull { t - ride.points[it.index].tMs in 0f..window * 2f }
            var shown by remember { mutableStateOf<Highlight?>(null) }
            if (shout != null) shown = shout
            androidx.compose.animation.AnimatedVisibility(shout != null, Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                enter = scaleIn(initialScale = 0.6f) + fadeIn(), exit = scaleOut(targetScale = 0.8f) + fadeOut()) {
                Column(Modifier.clip(RoundedCornerShape(16.dp)).background(LeanTrackColors.ApexOrangeRed).padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(shown?.title ?: "", color = LeanTrackColors.CrispWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(shown?.value ?: "", color = LeanTrackColors.CrispWhite, fontSize = 26.sp, fontWeight = FontWeight.Black)
                }
            }
        }
        Text(MapAttribution, Modifier.align(Alignment.End).padding(end = 6.dp), color = LeanTrackColors.MutedSteel, fontSize = 8.sp, maxLines = 1)
        // Wraps its content, so the lean figure can't be cut off at larger font sizes.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Readout("KM/H", "${now.kmh.roundToInt()}", Modifier.weight(1f))
            Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
                LeanDial(now.lean, Modifier.fillMaxWidth().height(60.dp))
                val side = if (now.lean < -0.5f) " L" else if (now.lean > 0.5f) " R" else ""
                Readout("LEAN", "${abs(now.lean).roundToInt()}°$side", Modifier, leanColorFor(abs(now.lean)))
            }
            Readout("KM", "%.1f".format(travelled[now.index] / 1000f), Modifier.weight(1f))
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
