package com.leantrack.ui

import android.content.Context
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.pow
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
import androidx.compose.ui.graphics.drawscope.Stroke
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
internal class Moment(val index: Int, val f: Float, val kmh: Float, val lean: Float, val g: Float, val alt: Float)

internal fun momentAt(ride: Ride, t: Float): Moment {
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

internal class Highlight(val index: Int, val title: String, val value: String)

internal fun highlights(ride: Ride): List<Highlight> {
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
 * It depends only on [t], so scrubbing and video export give the same picture.
 */
internal fun replayCamera(ride: Ride, t: Float, total: Float, window: Float, width: Float, height: Float): FollowProjection {
    val pts = ride.points
    val west = pts.minOf { worldX(it.lon) }
    val east = pts.maxOf { worldX(it.lon) }
    val top = pts.minOf { worldY(it.lat) }
    val bottom = pts.maxOf { worldY(it.lat) }
    val fit = log2(minOf(width * 0.75 / ((east - west).coerceAtLeast(1e-7) * 384), height * 0.6 / ((bottom - top).coerceAtLeast(1e-7) * 384))).coerceIn(3.0, 16.0)
    // One zoom level for the whole ride, so speed changes never pump the camera.
    val close = maxOf(fit, minOf(fit + 3.0, 15.5))

    var lat = 0.0
    var lon = 0.0
    for (k in -4..4) {
        val m = momentAt(ride, (t + k * window / 4f).coerceIn(0f, total))
        val a = pts[m.index]
        val b = pts[minOf(m.index + 1, pts.lastIndex)]
        lat += (a.lat + (b.lat - a.lat) * m.f) / 9
        lon += (a.lon + (b.lon - a.lon) * m.f) / 9
    }
    val edge = (minOf(t, total - t) / minOf(window * 2.5f, total * 0.25f)).coerceIn(0f, 1f)
    val dive = (edge * edge * (3f - 2f * edge)).toDouble()
    val zoom = fit + (close - fit) * dive
    // How much of the route's middle is left in the aim. It shrinks as fast as the map grows,
    // so the rider slides steadily to the centre instead of swinging off screen and back.
    val end = 2.0.pow(fit - close)
    val away = if (close - fit < 0.01) 1.0 - dive else (2.0.pow(fit - zoom) - end) / (1.0 - end)
    val midLat = (pts.minOf { it.lat } + pts.maxOf { it.lat }) / 2
    val midLon = (pts.minOf { it.lon } + pts.maxOf { it.lon }) / 2
    return FollowProjection(lat + (midLat - lat) * away, lon + (midLon - lon) * away, zoom, width, height, width / 2f, height * 0.45f)
}

internal fun DrawScope.drawReplayMap(ctx: Context, ride: Ride, t: Float, total: Float, window: Float, marks: List<Highlight>, bySpeed: Boolean, animateTiles: Boolean = true) {
    val pts = ride.points
    val topKmh = pts.maxOf { it.kmh }
    fun tone(kmh: Float, lean: Float) = if (bySpeed) speedColor(kmh, topKmh) else leanColorFor(abs(lean))

    val proj = replayCamera(ride, t, total, window, size.width, size.height)
    fun at(i: Int) = proj.at(pts[i].lat, pts[i].lon)

    drawRect(LeanTrackColors.ScreenBackground)
    drawTiles(ctx, proj.tiles(), animateTiles)
    val now = momentAt(ride, t)
    val width = 5.dp.toPx()
    for (i in now.index + 1..pts.lastIndex) drawLine(LeanTrackColors.MutedSteel.copy(alpha = 0.35f), at(i - 1), at(i), width * 0.6f, StrokeCap.Round)
    val from = at(now.index)
    val me = from + (at(minOf(now.index + 1, pts.lastIndex)) - from) * now.f
    for (i in 1..now.index) {
        val c = tone(pts[i].kmh, pts[i].lean)
        if (i > now.index - 25) drawLine(c.copy(alpha = 0.012f * (i - now.index + 25)), at(i - 1), at(i), width * 3f, StrokeCap.Round)
        drawLine(c, at(i - 1), at(i), width, StrokeCap.Round)
    }
    val colour = tone(now.kmh, now.lean)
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

/** Half-circle gauge: the arc fills from upright toward the lean, with the angle inside. */
internal fun DrawScope.drawLeanGauge(topLeft: Offset, area: Size, lean: Float) {
    val w = area.height * 0.085f
    val radius = minOf(area.width / 2f, area.height * 0.92f) - w * 1.6f
    val c = Offset(topLeft.x + area.width / 2f, topLeft.y + area.height * 0.92f)
    val box = Offset(c.x - radius, c.y - radius)
    val arc = Size(radius * 2, radius * 2)
    val swing = lean.coerceIn(-65f, 65f)
    val colour = leanColorFor(abs(lean))
    drawArc(LeanTrackColors.GaugeTrack, 180f, 180f, false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
    drawArc(colour, 270f, swing, false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
    fun onArc(deg: Float, r: Float) = Math.toRadians(270.0 + deg).let { Offset(c.x + r * cos(it).toFloat(), c.y + r * sin(it).toFloat()) }
    for (d in -60..60 step 30) drawLine(LeanTrackColors.MutedSteel, onArc(d.toFloat(), radius + w), onArc(d.toFloat(), radius + w * 1.5f), w * 0.2f, StrokeCap.Round)
    drawCircle(LeanTrackColors.CrispWhite, w * 0.85f, onArc(swing, radius))
    drawCircle(colour, w * 0.45f, onArc(swing, radius))
    val side = if (lean < -0.5f) "LEFT" else if (lean > 0.5f) "RIGHT" else "UPRIGHT"
    drawLabel("${abs(lean).roundToInt()}°", Offset(c.x, c.y - radius * 0.22f), radius * 0.46f, LeanTrackColors.CrispWhite)
    drawLabel(side, Offset(c.x, c.y), radius * 0.15f, colour)
}

/** The same half circle filling from the left, up to the ride's top speed. */
internal fun DrawScope.drawSpeedGauge(topLeft: Offset, area: Size, kmh: Float, topKmh: Float) {
    val w = area.height * 0.085f
    val radius = minOf(area.width / 2f, area.height * 0.92f) - w * 1.6f
    val c = Offset(topLeft.x + area.width / 2f, topLeft.y + area.height * 0.92f)
    val box = Offset(c.x - radius, c.y - radius)
    val arc = Size(radius * 2, radius * 2)
    drawArc(LeanTrackColors.GaugeTrack, 180f, 180f, false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
    drawArc(speedColor(kmh, topKmh), 180f, 180f * (kmh / topKmh.coerceAtLeast(1f)).coerceIn(0f, 1f), false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
    drawLabel("${kmh.roundToInt()}", Offset(c.x, c.y - radius * 0.22f), radius * 0.46f, LeanTrackColors.CrispWhite)
    drawLabel("KM/H", Offset(c.x, c.y), radius * 0.15f, LeanTrackColors.UnitLabel)
}

/** Centred bold text, usable on screen and in the exported video. */
internal fun DrawScope.drawLabel(text: String, at: Offset, px: Float, color: Color) {
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        textSize = px
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
    }
    drawContext.canvas.nativeCanvas.drawText(text, at.x, at.y, paint)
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
    var bySpeed by remember { mutableStateOf(false) }
    var gauge by remember { mutableStateOf(true) }
    val topKmh = remember { ride.points.maxOf { it.kmh } }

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
    val density = LocalDensity.current.density
    var progress by remember { mutableStateOf<Float?>(null) }
    var saved by remember { mutableStateOf<android.net.Uri?>(null) }
    var message by remember { mutableStateOf("") }
    val job = remember { VideoJob() }
    val view = LocalView.current
    DisposableEffect(Unit) { onDispose { job.cancelled = true; view.keepScreenOn = false } }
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
            val making = progress
            // The on-screen map rests while exporting, so it doesn't compete for tiles.
            if (making == null) Canvas(Modifier.fillMaxSize()) { drawReplayMap(ctx, ride, t, total, window, marks, bySpeed) }
            else Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Making your video  ${(making * 100).toInt()}%", color = LeanTrackColors.CrispWhite, fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { making }, color = LeanTrackColors.ApexOrangeRed)
            }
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
        // A fixed height, so switching the gauge or its mode never shifts the screen.
        Row(Modifier.fillMaxWidth().height(92.dp), verticalAlignment = Alignment.CenterVertically) {
            val side = if (now.lean < -0.5f) " L" else if (now.lean > 0.5f) " R" else ""
            val lean = "${abs(now.lean).roundToInt()}°$side"
            val speed = "${now.kmh.roundToInt()}"
            if (bySpeed) Readout("LEAN", lean, Modifier.weight(1f), leanColorFor(abs(now.lean)))
            else Readout("KM/H", speed, Modifier.weight(1f))
            if (gauge) Canvas(Modifier.weight(1.8f).fillMaxHeight()) {
                if (bySpeed) drawSpeedGauge(Offset.Zero, size, now.kmh, topKmh) else drawLeanGauge(Offset.Zero, size, now.lean)
            } else if (bySpeed) Readout("KM/H", speed, Modifier.weight(1.8f))
            else Readout("LEAN", lean, Modifier.weight(1.8f), leanColorFor(abs(now.lean)))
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Lean", !bySpeed, Modifier.weight(1f)) { bySpeed = false }
            Chip("Speed", bySpeed, Modifier.weight(1f)) { bySpeed = true }
            Chip(if (gauge) "Gauge on" else "Gauge off", gauge, Modifier.weight(1.3f)) { gauge = !gauge }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (progress != null) "Cancel" else "Save $length s video", progress != null, Modifier.weight(2f)) {
                if (progress != null) job.cancelled = true else {
                    playing = false
                    progress = 0f
                    saved = null
                    message = ""
                    job.cancelled = false
                    view.keepScreenOn = true
                    job.start(ctx.applicationContext, ride, length, density, bySpeed, gauge, { progress = it }) { uri, text ->
                        progress = null
                        saved = uri
                        message = text
                        view.keepScreenOn = false
                    }
                }
            }
            saved?.let { uri ->
                Chip("Share", true, Modifier.weight(1f)) {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ctx.startActivity(android.content.Intent.createChooser(send, "Share replay"))
                }
            }
        }
        Text(message, Modifier.fillMaxWidth().height(16.dp), color = LeanTrackColors.UnitLabel, fontSize = 11.sp, maxLines = 1)
    }
}
