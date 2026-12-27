package com.leantrack.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import android.content.Context
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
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

internal class Highlight(val kind: Peak, val index: Int, val title: String, val value: String)

internal fun highlights(ride: Ride): List<Highlight> {
    val p = ride.points
    val top = p.indices.maxByOrNull { p[it].kmh } ?: 0
    val left = p.indices.minByOrNull { p[it].lean } ?: 0
    val right = p.indices.maxByOrNull { p[it].lean } ?: 0
    return buildList {
        if (p[top].kmh > 5f) add(Highlight(Peak.SPEED, top, "TOP SPEED", "${p[top].kmh.roundToInt()} km/h"))
        if (p[left].lean < -10f) add(Highlight(Peak.LEFT, left, "MAX LEFT", "${abs(p[left].lean).roundToInt()}°"))
        if (p[right].lean > 10f) add(Highlight(Peak.RIGHT, right, "MAX RIGHT", "${p[right].lean.roundToInt()}°"))
    }
}

/** The route's map coordinates and bounds, worked out once per ride rather than on every frame. */
private class RouteGeometry(val ride: Ride) {
    val x = DoubleArray(ride.points.size) { worldX(ride.points[it].lon) }
    val y = DoubleArray(ride.points.size) { worldY(ride.points[it].lat) }
    val west = x.min()
    val east = x.max()
    val top = y.min()
    val bottom = y.max()
    val midLat = (ride.points.minOf { it.lat } + ride.points.maxOf { it.lat }) / 2
    val midLon = (ride.points.minOf { it.lon } + ride.points.maxOf { it.lon }) / 2
}

@Volatile private var lastGeometry: RouteGeometry? = null

private fun geometry(ride: Ride) = lastGeometry?.takeIf { it.ride === ride } ?: RouteGeometry(ride).also { lastGeometry = it }

/**
 * Chase camera: starts on the whole route, dives to the rider, pulls back out at the end.
 * It depends only on [t], so scrubbing and video export give the same picture.
 */
internal fun replayCamera(ride: Ride, t: Float, total: Float, window: Float, width: Float, height: Float): FollowProjection {
    val pts = ride.points
    val geo = geometry(ride)
    val west = geo.west
    val east = geo.east
    val top = geo.top
    val bottom = geo.bottom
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
    // Dive in quickly so the rider is still near the start, and pull out more gently at the end.
    val diveIn = t / minOf(window, total * 0.1f)
    val pullOut = (total - t) / minOf(window * 2.5f, total * 0.25f)
    val edge = minOf(diveIn, pullOut).coerceIn(0f, 1f)
    val dive = (edge * edge * (3f - 2f * edge)).toDouble()
    val zoom = fit + (close - fit) * dive
    // How much of the route's middle is left in the aim. It shrinks as fast as the map grows,
    // so the rider slides steadily to the centre instead of swinging off screen and back.
    val end = 2.0.pow(fit - close)
    val away = if (close - fit < 0.01) 1.0 - dive else (2.0.pow(fit - zoom) - end) / (1.0 - end)
    val midLat = geo.midLat
    val midLon = geo.midLon
    return FollowProjection(lat + (midLat - lat) * away, lon + (midLon - lon) * away, zoom, width, height, width / 2f, height * 0.45f)
}

internal fun DrawScope.drawReplayMap(ctx: Context, ride: Ride, t: Float, total: Float, window: Float, marks: List<Highlight>, photo: ImageBitmap?, animateTiles: Boolean = true) {
    val pts = ride.points
    val proj = replayCamera(ride, t, total, window, size.width, size.height)
    val geo = geometry(ride)
    fun at(i: Int) = proj.atWorld(geo.x[i], geo.y[i])

    drawRect(LeanTrackColors.ScreenBackground)
    drawTiles(ctx, proj.tiles(), animateTiles)
    val now = momentAt(ride, t)
    val width = 5.dp.toPx()
    // The road ahead and the trail behind are each drawn as a few paths, not one call per sample.
    val ahead = buildRoutePaths(pts.size - now.index, { at(now.index + it) }) { LeanTrackColors.MutedSteel }
    val thin = Stroke(width * 0.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for ((_, path) in ahead) drawPath(path, LeanTrackColors.MutedSteel.copy(alpha = 0.35f), style = thin)
    val from = at(now.index)
    val me = from + (at(minOf(now.index + 1, pts.lastIndex)) - from) * now.f
    for (i in maxOf(1, now.index - 24)..now.index) {
        val glow = speedFade(pts[i].kmh).copy(alpha = 0.012f * (i - now.index + 25))
        drawLine(glow, at(i - 1), at(i), width * 3f, StrokeCap.Round)
    }
    // Colours step every 3 km/h, too fine to see, so neighbouring samples share a path.
    val trail = buildRoutePaths(now.index + 1, ::at) { speedFade((pts[it].kmh / 3f).roundToInt() * 3f) }
    val solid = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for ((c, path) in trail) drawPath(path, c, style = solid)
    // The trail, dot and photo border all follow speed.
    val colour = speedFade(now.kmh)
    drawLine(colour, from, me, width, StrokeCap.Round)
    drawEndBadges(at(0), at(pts.lastIndex), 13.dp.toPx())
    // The farther out the camera, the bigger the blip, so it stays easy to spot on long trips.
    // 1x at street zoom (15.5 and closer), growing smoothly to 1.6x at 10.5 and farther.
    val grow = 1f + 0.6f * ((15.5 - proj.zoom) / 5.0).coerceIn(0.0, 1.0).toFloat()
    if (photo == null) {
        drawCircle(colour.copy(alpha = 0.25f), 11.dp.toPx() * grow, me)
        drawCircle(colour, 6.dp.toPx() * grow, me)
    } else {
        val radius = 9.dp.toPx() * grow
        drawCircle(colour.copy(alpha = 0.25f), radius * 1.6f, me)
        drawCircle(colour, radius + 2.dp.toPx(), me)
        clipPath(Path().apply { addOval(Rect(me, radius)) }) {
            drawImage(photo, dstOffset = IntOffset((me.x - radius).roundToInt(), (me.y - radius).roundToInt()),
                dstSize = IntSize((radius * 2).roundToInt(), (radius * 2).roundToInt()))
        }
    }
    drawHighlights(ride, t, total, window, marks, ::at)
}

/** Picks the colour for [v], blending [soft] units either side of each band edge. */
private fun bands(v: Float, edges: List<Float>, colours: List<Color>, soft: Float): Color {
    var c = colours.first()
    for ((i, edge) in edges.withIndex()) c = lerp(c, colours[i + 1], ((v - edge + soft) / (soft * 2)).coerceIn(0f, 1f))
    return c
}

/** The speed and lean bands, fading into each other around each threshold. */
private fun speedFade(kmh: Float) = bands(kmh, listOf(60f, 90f, 120f, 150f), listOf(LeanTrackColors.TelemetryCyan,
    LeanTrackColors.HeatGreen, LeanTrackColors.SignalAmber, LeanTrackColors.HeatOrange, LeanTrackColors.HeatRed), 8f)

private fun leanFade(lean: Float) = bands(abs(lean), listOf(20f, 35f),
    listOf(LeanTrackColors.HeatGreen, LeanTrackColors.SignalAmber, LeanTrackColors.HeatRed), 5f)

private fun backOut(x: Float): Float {
    val p = x.coerceIn(0f, 1f) - 1f
    return 1f + p * p * (2.7f * p + 1.7f)
}

/**
 * Each highlight pops up as a card, flies to where it happened and stays there as its icon.
 * Everything follows from [t], so scrubbing and the video match.
 */
private fun DrawScope.drawHighlights(ride: Ride, t: Float, total: Float, window: Float, marks: List<Highlight>, at: (Int) -> Offset) {
    val landed = mutableListOf<Offset>()
    var cards = 0
    for (h in marks.sortedBy { it.index }) {
        // A highlight right at the finish starts early enough to complete.
        val start = minOf(ride.points[h.index].tMs.toFloat(), total - window * 2f).coerceAtLeast(0f)
        val age = (t - start) / window
        if (age <= 0f) continue
        val home = at(h.index)
        var spot = home
        while (landed.any { (it - spot).getDistance() < 26.dp.toPx() }) spot += Offset(28.dp.toPx(), 0f)
        landed.add(spot)

        val pin = ((age - 1.25f) / 0.4f).coerceIn(0f, 1f)
        if (pin > 0f) {
            val ring = ((age - 1.3f) / 0.8f).coerceIn(0f, 1f)
            if (ring > 0f && ring < 1f) drawCircle(LeanTrackColors.ApexOrangeRed.copy(alpha = 1f - ring), 14.dp.toPx() + 40.dp.toPx() * ring, spot, style = Stroke(3.dp.toPx()))
            drawPeak(h.kind, spot, 14.dp.toPx() * backOut(pin), false)
        }
        if (age < 1.4f) {
            val fly = ((age - 0.9f) / 0.5f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
            val rest = Offset(size.width / 2f, 48.dp.toPx() + cards++ * 74.dp.toPx())
            val mid = rest + (spot - rest) * fly
            val grow = backOut(age / 0.35f) * (1f - 0.8f * fly)
            val alpha = 1f - fly * fly
            val w = 190.dp.toPx()
            val height = 64.dp.toPx()
            scale(grow.coerceAtLeast(0.01f), mid) {
                val corner = mid - Offset(w / 2, height / 2)
                drawRoundRect(LeanTrackColors.ScreenBackground.copy(alpha = 0.94f * alpha), corner, Size(w, height), CornerRadius(height / 2))
                drawRoundRect(LeanTrackColors.ApexOrangeRed.copy(alpha = alpha), corner, Size(w, height), CornerRadius(height / 2), style = Stroke(2.dp.toPx()))
                if (alpha > 0.6f) drawPeak(h.kind, corner + Offset(height / 2, height / 2), 20.dp.toPx(), false, false)
                val tx = corner.x + height + (w - height) / 2 - 8.dp.toPx()
                drawLabel(h.title, Offset(tx, mid.y - 7.dp.toPx()), 11.dp.toPx(), LeanTrackColors.UnitLabel.copy(alpha = alpha))
                drawLabel(h.value, Offset(tx, mid.y + 20.dp.toPx()), 24.dp.toPx(), LeanTrackColors.CrispWhite.copy(alpha = alpha))
            }
        }
    }
}

/** What the gauge shows. */
internal enum class GaugeMode { LEAN, SPEED, TIME }

/** The same half circle filling as the trip goes by, with the time taken inside. */
internal fun DrawScope.drawTimeGauge(topLeft: Offset, area: Size, t: Float, total: Float) {
    val w = area.height * 0.085f
    val radius = minOf(area.width / 2f, area.height * 0.92f) - w * 1.6f
    val c = Offset(topLeft.x + area.width / 2f, topLeft.y + area.height * 0.92f)
    val box = Offset(c.x - radius, c.y - radius)
    val arc = Size(radius * 2, radius * 2)
    drawArc(LeanTrackColors.GaugeTrack, 180f, 180f, false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
    drawArc(LeanTrackColors.ApexOrangeRed, 180f, 180f * (t / total).coerceIn(0f, 1f), false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
    drawLabel(formatClock(t.toLong()), Offset(c.x, c.y - radius * 0.22f), radius * 0.36f, LeanTrackColors.CrispWhite)
    drawLabel("TIME", Offset(c.x, c.y), radius * 0.15f, LeanTrackColors.UnitLabel)
}

/** Half-circle gauge: the arc fills from upright toward the lean, with the angle inside. */
internal fun DrawScope.drawLeanGauge(topLeft: Offset, area: Size, lean: Float) {
    val w = area.height * 0.085f
    val radius = minOf(area.width / 2f, area.height * 0.92f) - w * 1.6f
    val c = Offset(topLeft.x + area.width / 2f, topLeft.y + area.height * 0.92f)
    val box = Offset(c.x - radius, c.y - radius)
    val arc = Size(radius * 2, radius * 2)
    val swing = lean.coerceIn(-65f, 65f)
    val colour = leanFade(lean)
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
    drawArc(speedFade(kmh), 180f, 180f * (kmh / topKmh.coerceAtLeast(1f)).coerceIn(0f, 1f), false, box, arc, style = Stroke(w, cap = StrokeCap.Round))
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

private enum class Icon { PLAY, PAUSE, GAUGE, SAVE, SHARE, CLOSE }

private fun DrawScope.drawIcon(icon: Icon, color: Color) {
    val u = size.minDimension / 24f
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, p(x1, y1), p(x2, y2), 2.2f * u, StrokeCap.Round)
    when (icon) {
        Icon.PLAY -> drawPath(Path().apply { moveTo(8 * u, 5 * u); lineTo(19 * u, 12 * u); lineTo(8 * u, 19 * u); close() }, color)
        Icon.PAUSE -> { line(9f, 6f, 9f, 18f); line(15f, 6f, 15f, 18f) }
        Icon.GAUGE -> {
            drawArc(color, 160f, 220f, false, p(3f, 4f), Size(18 * u, 18 * u), style = Stroke(2.2f * u, cap = StrokeCap.Round))
            line(12f, 13f, 16f, 9f)
        }
        Icon.SAVE -> { line(12f, 4f, 12f, 15f); line(7f, 10.5f, 12f, 15.5f); line(17f, 10.5f, 12f, 15.5f); line(5f, 20f, 19f, 20f) }
        Icon.SHARE -> { line(7f, 17f, 17f, 7f); line(9f, 7f, 17f, 7f); line(17f, 7f, 17f, 15f) }
        Icon.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
    }
}

@Composable
private fun IconButton(icon: Icon, label: String, active: Boolean, onClick: () -> Unit) {
    val fill by animateColorAsState(if (active) LeanTrackColors.ApexOrangeRed else LeanTrackColors.GaugeTrack, label = "icon")
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(fill).clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { Canvas(Modifier.size(20.dp)) { drawIcon(icon, LeanTrackColors.CrispWhite) } }
}

@Composable
private fun ActionButton(icon: Icon, label: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(50.dp).clip(RoundedCornerShape(16.dp)).background(LeanTrackColors.ApexOrangeRed)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(18.dp)) { drawIcon(icon, LeanTrackColors.CrispWhite) }
        Spacer(Modifier.width(8.dp))
        Text(label, color = LeanTrackColors.CrispWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ControlLabel(text: String) {
    Text(text, Modifier.width(58.dp), color = LeanTrackColors.UnitLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

/** A single track whose highlight slides to the chosen option. */
@Composable
private fun Segments(options: List<String>, selected: Int, modifier: Modifier, onSelect: (Int) -> Unit) {
    val at by animateFloatAsState(selected.toFloat(), tween(220), label = "segment")
    BoxWithConstraints(modifier.height(40.dp).clip(CircleShape).background(LeanTrackColors.ScreenBackground)) {
        val each = maxWidth / options.size
        Box(Modifier.offset(x = each * at).width(each).fillMaxHeight().padding(3.dp).clip(CircleShape).background(LeanTrackColors.ApexOrangeRed))
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, label ->
                Box(Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, indication = null) { onSelect(i) },
                    contentAlignment = Alignment.Center) {
                    Text(label, color = LeanTrackColors.CrispWhite, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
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
    var mode by remember { mutableStateOf(GaugeMode.LEAN) }
    var gauge by remember { mutableStateOf(true) }
    val photo = remember { RiderProfile.current.photo?.asImageBitmap() }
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
        val allMarks = remember { highlights(ride) }
        // Time mode is for cars too, so it leaves lean out altogether.
        val marks = if (mode == GaugeMode.TIME) allMarks.filter { it.kind == Peak.SPEED } else allMarks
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
            if (making == null) Canvas(Modifier.fillMaxSize()) { drawReplayMap(ctx, ride, t, total, window, marks, photo) }
            else Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Making your video  ${(making * 100).toInt()}%", color = LeanTrackColors.CrispWhite, fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { making }, color = LeanTrackColors.ApexOrangeRed)
            }
        }
        Text(MapAttribution, Modifier.align(Alignment.End).padding(end = 6.dp), color = LeanTrackColors.MutedSteel, fontSize = 8.sp, maxLines = 1)
        // A fixed height, so switching the gauge or its mode never shifts the screen.
        Row(Modifier.fillMaxWidth().height(92.dp), verticalAlignment = Alignment.CenterVertically) {
            val side = if (now.lean < -0.5f) " L" else if (now.lean > 0.5f) " R" else ""
            val lean = "${abs(now.lean).roundToInt()}°$side"
            val speed = "${now.kmh.roundToInt()}"
            if (mode == GaugeMode.SPEED) Readout("LEAN", lean, Modifier.weight(1f), leanFade(now.lean))
            else Readout("KM/H", speed, Modifier.weight(1f))
            if (gauge) Canvas(Modifier.weight(1.8f).fillMaxHeight()) {
                when (mode) {
                    GaugeMode.LEAN -> drawLeanGauge(Offset.Zero, size, now.lean)
                    GaugeMode.SPEED -> drawSpeedGauge(Offset.Zero, size, now.kmh, topKmh)
                    GaugeMode.TIME -> drawTimeGauge(Offset.Zero, size, t, total)
                }
            } else when (mode) {
                GaugeMode.LEAN -> Readout("LEAN", lean, Modifier.weight(1.8f), leanFade(now.lean))
                GaugeMode.SPEED -> Readout("KM/H", speed, Modifier.weight(1.8f))
                GaugeMode.TIME -> Readout("TIME", formatClock(t.toLong()), Modifier.weight(1.8f))
            }
            Readout("KM", "%.1f".format(travelled[now.index] / 1000f), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(if (playing) Icon.PAUSE else Icon.PLAY, if (playing) "Pause" else "Play", true) {
                if (!playing && t >= total) t = 0f
                playing = !playing
            }
            Spacer(Modifier.width(10.dp))
            Text(formatClock(t.toLong()), style = timeStyle)
            Scrubber(t / total, Modifier.weight(1f)) { playing = false; t = it * total }
            Text(formatClock(total.toLong()), style = timeStyle)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(LeanTrackColors.GaugeTrack.copy(alpha = 0.55f)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ControlLabel("LENGTH")
                Segments(listOf("15 s", "30 s", "60 s"), listOf(15, 30, 60).indexOf(length), Modifier.weight(1f)) { length = listOf(15, 30, 60)[it] }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ControlLabel("SHOW")
                Segments(listOf("Lean", "Speed", "Time"), mode.ordinal, Modifier.weight(1f)) { mode = GaugeMode.entries[it] }
                Spacer(Modifier.width(8.dp))
                IconButton(Icon.GAUGE, if (gauge) "Hide gauge" else "Show gauge", gauge) { gauge = !gauge }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val busy = progress != null
            ActionButton(if (busy) Icon.CLOSE else Icon.SAVE, if (busy) "Cancel" else "Save $length s video", Modifier.weight(2f)) {
                if (busy) job.cancelled = true else {
                    playing = false
                    progress = 0f
                    saved = null
                    message = ""
                    job.cancelled = false
                    view.keepScreenOn = true
                    job.start(ctx.applicationContext, ride, length, density, mode, gauge, photo, { progress = it }) { uri, text ->
                        progress = null
                        saved = uri
                        message = text
                        view.keepScreenOn = false
                    }
                }
            }
            saved?.let { uri ->
                ActionButton(Icon.SHARE, "Share", Modifier.weight(1f)) {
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
