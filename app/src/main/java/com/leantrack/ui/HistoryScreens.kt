package com.leantrack.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.Crossfade
import com.leantrack.Options
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.CompositionLocalProvider
import kotlin.math.pow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.core.animate
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.activity.compose.BackHandler
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.leantrack.ui.theme.ambientGlow
import com.leantrack.ui.theme.glass
import com.leantrack.ui.theme.glassRim
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import com.leantrack.ui.theme.LeanThresholds
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.ride.PersonalBests
import com.leantrack.ride.RidePoint
import com.leantrack.ride.RideStore
import com.leantrack.ride.RideSummary
import com.leantrack.ui.theme.LeanPrimaryButton
import com.leantrack.ui.theme.LeanSecondaryButton
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.leanColorFor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------
// Formatting
// ---------------------------------------------------------------------------------------------

/** mm:ss, or h:mm:ss for long rides. */
internal fun formatClock(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

private fun formatDate(ms: Long): String =
    SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

private fun formatKm(meters: Float): String = String.format(Locale.US, "%.1f", meters / 1000f)

// ---------------------------------------------------------------------------------------------
// Small building blocks
// ---------------------------------------------------------------------------------------------

@Composable
private fun PbTag() {
    Text(
        "PB",
        color = LeanTrackColors.CarbonBlack,
        fontSize = 9.sp,
        lineHeight = 11.sp,
        fontWeight = FontWeight.Black,
        modifier = Modifier
            .background(LeanTrackColors.ApexOrangeRed, RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp)
    )
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier, pb: Boolean = false) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            label,
            color = LeanTrackColors.StatLabel,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.4.sp
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, color = LeanTrackColors.StatValue, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (pb) {
                Spacer(Modifier.width(4.dp))
                PbTag()
            }
        }
    }
}


@Composable
private fun Header(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(44.dp).height(44.dp).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
            Text("‹", color = LeanTrackColors.CrispWhite, fontSize = 34.sp)
        }
        Text(title, color = LeanTrackColors.CrispWhite, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** Nudges peak markers apart when they would overlap on screen. */
private fun spreadMarkers(at: List<Offset>, minGap: Float): List<Offset> {
    val out = at.toMutableList()
    for (i in out.indices) for (j in i + 1 until out.size) {
        val d = (out[j] - out[i]).getDistance()
        if (d < minGap) {
            val dir = if (d > 0.5f) (out[j] - out[i]) / d else Offset(1f, 0f)
            val push = (minGap - d) / 2f
            out[i] = out[i] - dir * push
            out[j] = out[j] + dir * push
        }
    }
    return out
}

@Composable
private fun Legend(mode: HeatMode, modifier: Modifier = Modifier) {
    val caution = LeanThresholds.CAUTION_START_DEG.toInt()
    val peak = LeanThresholds.PEAK_START_DEG.toInt()
    val items = if (mode == HeatMode.LEAN) listOf(
        LeanTrackColors.HeatGreen to "0–${caution}°",
        LeanTrackColors.SignalAmber to "21–${peak}°",
        LeanTrackColors.HeatRed to "36°+"
    ) else listOf(
        LeanTrackColors.TelemetryCyan to "≤60",
        LeanTrackColors.HeatGreen to "61–90",
        LeanTrackColors.SignalAmber to "91–120",
        LeanTrackColors.HeatOrange to "121–150",
        LeanTrackColors.HeatRed to "151+"
    )
    // Each new legend sweeps in from the left, one colour after the next.
    val sweep = remember(mode) { Animatable(if (Options.reducedMotion) 1f else 0f) }
    LaunchedEffect(sweep) { sweep.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }
    // One continuous bar in equal steps, each range written under its colour.
    Row(
        modifier.glass(RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Crossfade(mode, Modifier.width(38.dp), label = "legendUnit") { m ->
            Text(if (m == HeatMode.LEAN) "LEAN" else "KM/H", color = LeanTrackColors.UnitLabel,
                fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        items.forEachIndexed { i, (c, label) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val left = if (i == 0) 3.dp else 0.dp
                val right = if (i == items.lastIndex) 3.dp else 0.dp
                // How far this step is through its own slice of the sweep.
                fun step() = (sweep.value * 2f - i.toFloat() / items.size).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(5.dp)
                    .graphicsLayer { scaleX = step(); transformOrigin = TransformOrigin(0f, 0.5f) }
                    .background(c, RoundedCornerShape(left, right, right, left)))
                Text(label, Modifier.padding(top = 3.dp).graphicsLayer { alpha = step(); translationY = (1f - step()) * 6.dp.toPx() }, color = LeanTrackColors.CrispWhite, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

/**
 * A graph line cut down to 300 columns, keeping each column's highest and lowest sample so peaks survive.
 * [y] gives a sample's height as a fraction from the top.
 */
private fun graphPath(count: Int, area: Size, y: (Int) -> Float): Path {
    val path = Path()
    if (count < 2) return path
    val columns = minOf(count, 300)
    fun add(i: Int) {
        val x = i * area.width / (count - 1)
        if (path.isEmpty) path.moveTo(x, y(i) * area.height) else path.lineTo(x, y(i) * area.height)
    }
    for (c in 0 until columns) {
        var low = c * count / columns
        var high = low
        for (i in low until (c + 1) * count / columns) {
            if (y(i) < y(low)) low = i
            if (y(i) > y(high)) high = i
        }
        add(minOf(low, high))
        if (low != high) add(maxOf(low, high))
    }
    return path
}

/** A labelled button that drops its content down when tapped. */
@Composable
private fun CollapsiblePanel(title: String, open: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp), 0.9f)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, Modifier.weight(1f), color = LeanTrackColors.CrispWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(if (open) "▲" else "▼", color = LeanTrackColors.ApexOrangeRed, fontSize = 12.sp)
        }
        AnimatedVisibility(
            open,
            enter = if (Options.reducedMotion) fadeIn(tween(150)) else fadeIn() + expandVertically(),
            exit = if (Options.reducedMotion) fadeOut(tween(150)) else fadeOut() + shrinkVertically()
        ) {
            Column(
                motionBlur(8.dp).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content
            )
        }
    }
}

@Composable
private fun ScaleBar(metersPerPx: Double, modifier: Modifier = Modifier) {
    if (metersPerPx <= 0.0) return
    val density = LocalDensity.current.density
    val targetM = metersPerPx * 80 * density
    val steps = doubleArrayOf(10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0, 20000.0, 50000.0, 100000.0)
    val len = steps.lastOrNull { it <= targetM } ?: steps[0]
    val label = if (len >= 1000) "${(len / 1000).roundToInt()} km" else "${len.roundToInt()} m"
    Column(modifier.glass(RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(label, color = LeanTrackColors.CrispWhite, fontSize = 10.sp)
        Box(Modifier.width((len / metersPerPx / density).dp).height(2.dp).background(LeanTrackColors.CrispWhite))
    }
}

// ---------------------------------------------------------------------------------------------
// Trip list
// ---------------------------------------------------------------------------------------------

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val rides = remember { RideStore.list(ctx) }
    val best = remember(rides) { PersonalBests.of(rides) }

    Column(
        Modifier
            .fillMaxSize()
            .background(LeanTrackColors.ScreenBackground)
            .ambientGlow()
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        Header("RIDES", onBack)
        if (rides.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "No rides yet.\nHit Start ride on the dashboard.",
                    color = LeanTrackColors.UnitLabel,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 20.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
            ) {
                items(rides, key = { it.id }) { ride ->
                    Box(Modifier.animateItem()) { RideRow(ride, best, rides.size >= 2) { onOpen(ride.id) } }
                }
            }
        }
    }
}

@Composable
private fun RideRow(r: RideSummary, best: PersonalBests, showPb: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .morph("ride:${r.id}", 16.dp)
            .fillMaxWidth()
            .glass(RoundedCornerShape(16.dp), 0.8f)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(formatDate(r.id), color = LeanTrackColors.StatLabel, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth()) {
            Stat("TOP", "${r.topKmh.roundToInt()} km/h", Modifier.weight(1.3f), showPb && best.holdsTop(r))
            Stat("DIST", "${formatKm(r.distanceM)} km", Modifier.weight(1f))
            Stat("TIME", formatClock(r.durationMs), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            Stat("MAX L", "${r.maxLeftDeg.roundToInt()}°", Modifier.weight(1.3f), showPb && best.holdsLeft(r))
            Stat("MAX R", "${r.maxRightDeg.roundToInt()}°", Modifier.weight(1f), showPb && best.holdsRight(r))
            Stat("AVG", "${r.avgKmh.roundToInt()} km/h", Modifier.weight(1f))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Ride detail: route, heat coloring, peak markers
// ---------------------------------------------------------------------------------------------

private enum class HeatMode { LEAN, SPEED }

internal enum class Peak { SPEED, LEFT, RIGHT }

private class Marker(val kind: Peak, val index: Int)

/** Finds the points where top speed, max left lean and max right lean happened. */
private fun peakMarkers(points: List<RidePoint>): List<Marker> {
    if (points.isEmpty()) return emptyList()
    var s = 0
    var l = -1
    var r = -1
    for (i in points.indices) {
        val p = points[i]
        if (p.kmh > points[s].kmh) s = i
        if (p.lean < 0f && (l < 0 || p.lean < points[l].lean)) l = i
        if (p.lean > 0f && (r < 0 || p.lean > points[r].lean)) r = i
    }
    return buildList {
        if (points[s].kmh >= 5f) add(Marker(Peak.SPEED, s))
        if (l >= 0 && -points[l].lean >= 10f) add(Marker(Peak.LEFT, l))
        if (r >= 0 && points[r].lean >= 10f) add(Marker(Peak.RIGHT, r))
    }
}

private fun markerInfo(m: Marker, points: List<RidePoint>): String {
    val p = points[m.index]
    val title = when (m.kind) {
        Peak.SPEED -> "TOP SPEED"
        Peak.LEFT -> "MAX LEFT"
        Peak.RIGHT -> "MAX RIGHT"
    }
    return "$title  ${p.kmh.roundToInt()} km/h  ·  ${abs(p.lean).roundToInt()}°  ·  at ${formatClock(p.tMs)}"
}

/** Fixed speed-intensity bands; independent of the fastest point in this particular ride. */
internal fun speedColor(kmh: Float, top: Float): Color = when {
    kmh <= 60f -> LeanTrackColors.TelemetryCyan
    kmh <= 90f -> LeanTrackColors.HeatGreen
    kmh <= 120f -> LeanTrackColors.SignalAmber
    kmh <= 150f -> LeanTrackColors.HeatOrange
    else -> LeanTrackColors.HeatRed
}

/** Turns lat/lon into screen positions, fitted to the canvas with the route's true proportions. */
private class RouteProjection(points: List<RidePoint>, width: Float, height: Float, pad: Float) {
    private val xs = FloatArray(points.size)
    private val ys = FloatArray(points.size)

    init {
        val n = points.size
        if (n > 0 && width > 2f * pad && height > 2f * pad) {
            var latSum = 0.0
            for (p in points) latSum += p.lat
            val lat0 = latSum / n
            val lon0 = points[0].lon
            val kx = cos(Math.toRadians(lat0)) * 111_320.0
            val ky = 110_540.0
            val mx = DoubleArray(n) { (points[it].lon - lon0) * kx }
            val my = DoubleArray(n) { -(points[it].lat - lat0) * ky }
            var minX = mx[0]
            var maxX = mx[0]
            var minY = my[0]
            var maxY = my[0]
            for (i in 1 until n) {
                if (mx[i] < minX) minX = mx[i]
                if (mx[i] > maxX) maxX = mx[i]
                if (my[i] < minY) minY = my[i]
                if (my[i] > maxY) maxY = my[i]
            }
            val spanX = max(maxX - minX, MIN_SPAN_M)
            val spanY = max(maxY - minY, MIN_SPAN_M)
            val scale = min((width - 2f * pad) / spanX, (height - 2f * pad) / spanY)
            val offX = (width - spanX * scale) / 2.0 - minX * scale
            val offY = (height - spanY * scale) / 2.0 - minY * scale
            for (i in 0 until n) {
                xs[i] = (mx[i] * scale + offX).toFloat()
                ys[i] = (my[i] * scale + offY).toFloat()
            }
        }
    }

    fun at(i: Int): Offset = Offset(xs[i], ys[i])

    private companion object {
        const val MIN_SPAN_M = 30.0
    }
}

/** Telemetry badge marker: speedometer dial for top speed, tilted lean-angle wedge for L/R peaks. */
internal fun DrawScope.drawPeak(
    kind: Peak,
    at: Offset,
    radiusPx: Float,
    selected: Boolean,
    withHalo: Boolean = true
) {
    val r = radiusPx
    val rimColor = if (kind == Peak.SPEED) LeanTrackColors.CrispWhite else LeanTrackColors.ApexOrangeRed
    if (withHalo) {
        drawCircle(LeanTrackColors.ScreenBackground, r * 1.24f, at)
    }
    if (selected) {
        val ringColor = if (kind == Peak.SPEED) LeanTrackColors.TelemetryCyan else LeanTrackColors.CrispWhite
        drawCircle(ringColor, r * 1.15f, at, style = Stroke(width = (r * 0.14f).coerceAtLeast(1.5.dp.toPx())))
    }
    drawCircle(LeanTrackColors.ScreenBackground, r, at)
    drawCircle(rimColor, r, at, style = Stroke(width = (r * 0.15f).coerceAtLeast(1.4.dp.toPx())))

    when (kind) {
        Peak.SPEED -> {
            val gr = r * 0.56f
            val gcy = at.y + r * 0.08f
            val arcTopLeft = Offset(at.x - gr, gcy - gr)
            val arcSize = Size(gr * 2f, gr * 2f)
            // Base dial track
            drawArc(
                color = LeanTrackColors.MutedSteel,
                startAngle = 145f,
                sweepAngle = 250f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = (r * 0.13f).coerceAtLeast(1.2f), cap = StrokeCap.Round)
            )
            // High-speed arc segment
            drawArc(
                color = LeanTrackColors.CrispWhite,
                startAngle = 255f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = (r * 0.14f).coerceAtLeast(1.2f), cap = StrokeCap.Round)
            )
            // Redline accent at peak end of dial
            drawArc(
                color = LeanTrackColors.ApexOrangeRed,
                startAngle = 355f,
                sweepAngle = 40f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = (r * 0.15f).coerceAtLeast(1.3f), cap = StrokeCap.Round)
            )
            // Needle pointing into peak speed (~2 o'clock)
            val rad = Math.toRadians(330.0)
            val tip = Offset(
                at.x + gr * 0.88f * cos(rad).toFloat(),
                gcy + gr * 0.88f * sin(rad).toFloat()
            )
            drawLine(
                color = LeanTrackColors.CrispWhite,
                start = Offset(at.x, gcy),
                end = tip,
                strokeWidth = (r * 0.15f).coerceAtLeast(1.3f),
                cap = StrokeCap.Round
            )
            drawCircle(LeanTrackColors.CrispWhite, r * 0.14f, Offset(at.x, gcy))
        }
        Peak.LEFT, Peak.RIGHT -> {
            val baseY = at.y + r * 0.36f
            val lineHalf = r * 0.56f
            val sign = if (kind == Peak.LEFT) -1f else 1f
            val tiltDeg = 42f
            val rad = Math.toRadians(tiltDeg.toDouble())
            val armLen = r * 0.82f
            val pivot = Offset(at.x, baseY)
            val topVert = Offset(at.x, baseY - armLen * 0.90f)
            val tip = Offset(
                at.x + sign * armLen * sin(rad).toFloat(),
                baseY - armLen * cos(rad).toFloat()
            )
            // Shaded angle wedge sweeping from vertical reference toward the leaned bar
            val arcR = armLen * 0.62f
            val arcTopLeft = Offset(at.x - arcR, baseY - arcR)
            val arcSize = Size(arcR * 2f, arcR * 2f)
            val wedgeStart = if (kind == Peak.LEFT) 270f - tiltDeg else 270f
            drawArc(
                color = LeanTrackColors.ApexOrangeRed.copy(alpha = 0.38f),
                startAngle = wedgeStart,
                sweepAngle = tiltDeg,
                useCenter = true,
                topLeft = arcTopLeft,
                size = arcSize
            )
            drawArc(
                color = LeanTrackColors.HeatOrange,
                startAngle = wedgeStart,
                sweepAngle = tiltDeg,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = (r * 0.08f).coerceAtLeast(0.9f), cap = StrokeCap.Round)
            )
            // Ground line & vertical 0-degree reference hairline
            drawLine(
                color = LeanTrackColors.MutedSteel,
                start = Offset(at.x - lineHalf, baseY),
                end = Offset(at.x + lineHalf, baseY),
                strokeWidth = (r * 0.10f).coerceAtLeast(1.0f),
                cap = StrokeCap.Round
            )
            drawLine(
                color = LeanTrackColors.MutedSteel.copy(alpha = 0.85f),
                start = pivot,
                end = topVert,
                strokeWidth = (r * 0.075f).coerceAtLeast(0.9f),
                cap = StrokeCap.Round
            )
            // Bold leaned indicator bar + crisp tip dot
            drawLine(
                color = LeanTrackColors.ApexOrangeRed,
                start = pivot,
                end = tip,
                strokeWidth = (r * 0.18f).coerceAtLeast(1.5f),
                cap = StrokeCap.Round
            )
            drawCircle(LeanTrackColors.CrispWhite, r * 0.12f, tip)
            drawCircle(LeanTrackColors.ApexOrangeRed, r * 0.10f, pivot)
        }
    }
}

@Composable
private fun PeakLegendBadge(kind: Peak, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        drawPeak(
            kind = kind,
            at = center,
            radiusPx = size.minDimension / 2f - 1.5.dp.toPx(),
            selected = false,
            withHalo = false
        )
    }
}

/** Its own composable, so a tile arriving redraws this line and not the whole ride screen. */
@Composable
private fun MapCredit() {
    Text(MapAttribution, Modifier.fillMaxWidth().padding(end = 6.dp), color = LeanTrackColors.MutedSteel,
        fontSize = 8.sp, textAlign = TextAlign.End, maxLines = 1)
}

/** Joins the route into one path per run of colour, skipping points closer than 2 px to the last one. */
internal fun buildRoutePaths(count: Int, at: (Int) -> Offset, colorAt: (Int) -> Color): List<Pair<Color, Path>> {
    val runs = ArrayList<Pair<Color, Path>>()
    if (count < 2) return runs
    var last = at(0)
    var length = 0
    for (i in 1 until count) {
        val p = at(i)
        val color = colorAt(i)
        val sameColor = runs.isNotEmpty() && runs.last().first == color
        if (sameColor && i < count - 1 && (p - last).getDistance() < 2f) continue
        // Start a new path on a colour change, and keep each path short.
        if (!sameColor || length >= 200) {
            runs.add(color to Path().apply { moveTo(last.x, last.y) })
            length = 0
        }
        runs.last().second.lineTo(p.x, p.y)
        length++
        last = p
    }
    return runs
}

@Composable
private fun RouteView(
    points: List<RidePoint>,
    mode: HeatMode,
    markers: List<Marker>,
    selected: Marker?,
    onSelect: (Marker?) -> Unit,
    heatMapEnabled: Boolean,
    selectedTelemetryIndex: Int = -1,
    modifier: Modifier = Modifier
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val pad = with(LocalDensity.current) { 60.dp.toPx() }
    val topKmh = remember(points) { points.maxOfOrNull { it.kmh } ?: 0f }
    var zoom by remember(points) { mutableStateOf(1f) }
    var pan by remember(points) { mutableStateOf(Offset.Zero) }
    var rotationDeg by remember(points) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var homing by remember(points) { mutableStateOf<Job?>(null) }

    val w = boxSize.width.toFloat()
    val h = boxSize.height.toFloat()
    val extraPad = if (w > 0f && h > 0f) (hypot(w.toDouble(), h.toDouble()).toFloat() - min(w, h)) * 0.5f else 0f
    val proj = remember(points, boxSize, pad, zoom, pan, extraPad) {
        MapProjection(points, w + extraPad * 2f, h + extraPad * 2f, pad + extraPad, zoom, pan)
    }
    val projNow by rememberUpdatedState(proj)
    val ctx = LocalContext.current
    val tiles = remember(proj) { proj.tiles() }
    val minMarkerGap = with(LocalDensity.current) { 36.dp.toPx() }

    val screenCenter = Offset(w / 2f, h / 2f)
    fun screenPos(projPt: Offset): Offset {
        val unrotated = projPt - Offset(extraPad, extraPad)
        return screenCenter + rotateOffset(unrotated - screenCenter, rotationDeg)
    }

    val shown = remember(proj, markers, minMarkerGap, rotationDeg, extraPad) {
        spreadMarkers(markers.map { screenPos(proj.at(it.index)) }, minMarkerGap)
    }

    // The route is built into paths once per view, so drawing it costs a few calls instead of thousands.
    val route = remember(proj, mode, heatMapEnabled, extraPad) {
        buildRoutePaths(points.size, { proj.at(it) - Offset(extraPad, extraPad) }) { i ->
            if (!heatMapEnabled) LeanTrackColors.TelemetryCyan else when (mode) {
                HeatMode.LEAN -> leanColorFor(points[i].lean)
                HeatMode.SPEED -> speedColor(points[i].kmh, topKmh)
            }
        }
    }

    Box(modifier) {
    // Map tiles have their own layer: a tile arriving on a slow connection repaints only the map.
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        rotate(degrees = rotationDeg, pivot = screenCenter) {
            drawTiles(ctx, tiles.map { t ->
                Tile(t.z, t.x, t.y, Offset(t.at.x - extraPad, t.at.y - extraPad), t.size)
            })
        }
    }
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer()
            .onSizeChanged { boxSize = it }
            .mapGestures(
                key = points,
                rotation = { rotationDeg },
                onRotate = { rotationDeg = it },
                onZoom = {
                    val z = (zoom * it).coerceIn(projNow.minZoom(), projNow.maxZoom())
                    pan *= z / zoom
                    zoom = z
                },
                onDrag = { pan += rotateOffset(it, -rotationDeg) },
                hold = {
                    val held = pan
                    val restore: () -> Unit = { pan = held }
                    restore
                },
                onTouch = { if (it) homing?.cancel() }
            )
            .pointerInput(proj, markers, rotationDeg, extraPad) {
                detectTapGestures { tap ->
                    val reach = 36.dp.toPx()
                    var nearest: Marker? = null
                    var nearestDist = Float.MAX_VALUE
                    for (m in markers) {
                        val d = (shown[markers.indexOf(m)] - tap).getDistance()
                        if (d < nearestDist) {
                            nearestDist = d
                            nearest = m
                        }
                    }
                    onSelect(if (nearestDist <= reach) nearest else null)
                }
            }
    ) {
        rotate(degrees = rotationDeg, pivot = screenCenter) {
            val stroke = 5.dp.toPx()
            val edge = Stroke(stroke + 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val line = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            for ((_, path) in route) drawPath(path, LeanTrackColors.ScreenBackground.copy(alpha = 0.85f), style = edge)
            for ((color, path) in route) drawPath(path, color, style = line)
        }
        if (selectedTelemetryIndex in points.indices) {
            val cursor = screenPos(proj.at(selectedTelemetryIndex))
            drawCircle(LeanTrackColors.TelemetryCyan.copy(alpha = 0.22f), 18.dp.toPx(), cursor)
            drawCircle(LeanTrackColors.CrispWhite, 8.dp.toPx(), cursor, style = Stroke(width = 2.dp.toPx()))
            drawCircle(LeanTrackColors.TelemetryCyan, 5.dp.toPx(), cursor)
        }
        // Peak telemetry badges are drawn upright in screen space so they never turn upside down.
        if (points.size >= 2) {
            for (m in markers) {
                val isSelected = m === selected
                val badgeRadius = (if (isSelected) 17.dp else 13.5.dp).toPx()
                drawPeak(m.kind, shown[markers.indexOf(m)], badgeRadius, isSelected)
            }
            var end = screenPos(proj.at(points.lastIndex))
            if (shown.any { (it - end).getDistance() < 28.dp.toPx() }) end += Offset(0f, 30.dp.toPx())
            drawEndBadges(screenPos(proj.at(0)), end, 13.dp.toPx())
        }
    }
    Row(
        Modifier.align(Alignment.TopEnd).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FadingCompass(
            rotationDeg = rotationDeg,
            visible = abs(normalizeHeadingDeg(rotationDeg)) >= 1.5f,
            onResetNorth = {
                homing?.cancel()
                homing = scope.launch {
                    val from = normalizeHeadingDeg(rotationDeg)
                    animate(0f, 1f, animationSpec = tween(450, easing = FastOutSlowInEasing)) { v, _ ->
                        rotationDeg = from * (1f - v)
                    }
                }
            }
        )
        MapButton("FIT") {
            homing?.cancel()
            homing = scope.launch {
                val fromRot = normalizeHeadingDeg(rotationDeg)
                val z0 = zoom
                val p0 = pan
                animate(0f, 1f, animationSpec = tween(750, easing = FastOutSlowInEasing)) { v, _ ->
                    val z = z0 * (1f / z0).pow(v)
                    // The gap closes evenly on screen: it must shrink faster as the map grows.
                    pan = p0 * (z / z0) * ((1f - v) * min(1f, z0 / z))
                    zoom = z
                    rotationDeg = fromRot * (1f - v)
                }
            }
        }
    }
    ScaleBar(proj.metersPerPixel(), Modifier.align(Alignment.BottomStart).padding(8.dp))
    if (TileCache.failures.intValue > 0) {
        Text(
            "Map tiles unavailable, check internet",
            color = LeanTrackColors.MutedSteel,
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 46.dp, end = 8.dp)
        )
    }
    }
}

@Composable
private fun MapButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(32.dp)
            .glass(RoundedCornerShape(10.dp), 1.0f)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = LeanTrackColors.CrispWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun RideDetailScreen(id: Long, onBack: () -> Unit, onDeleted: () -> Unit, heatMapEnabled: Boolean = true) {
    val ctx = LocalContext.current
    val ride = remember(id) { RideStore.load(ctx, id) }
    val rides = remember(id) { RideStore.list(ctx) }
    val best = remember(rides) { PersonalBests.of(rides) }
    var heat by remember { mutableStateOf(HeatMode.LEAN) }
    var selected by remember(id) { mutableStateOf<Marker?>(null) }
    var telemetryIndex by remember(id) { mutableIntStateOf(0) }
    var confirmDelete by remember(id) { mutableStateOf(false) }
    var menuOpen by remember(id) { mutableStateOf(false) }
    var showShareOverlay by remember(id) { mutableStateOf(false) }
    var showReplay by remember(id) { mutableStateOf(false) }
    var telemetryOpen by remember(id) { mutableStateOf(false) }
    var elevationOpen by remember(id) { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    BackHandler { if (showReplay) showReplay = false else if (showShareOverlay) showShareOverlay = false else onBack() }

    AnimatedContent(
        targetState = if (ride == null) 0 else if (showReplay) 2 else if (showShareOverlay) 1 else 0,
        modifier = Modifier.fillMaxSize().background(LeanTrackColors.ScreenBackground),
        transitionSpec = {
            val ms = if (Options.reducedMotion) 150 else 280
            fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))
        },
        label = "rideShare"
    ) { page ->
        CompositionLocalProvider(LocalScreenScope provides this, LocalMoving provides movingState()) {
        Box(motionBlur(incomingOnly = true)) {
        if (page == 2 && ride != null) {
            Box(Modifier.morph("replay", 24.dp).fillMaxSize()) { RideReplayScreen(ride) { showReplay = false } }
        } else if (page == 1 && ride != null) {
            Box(Modifier.morph("share", 24.dp).fillMaxSize()) { ShareOverlayScreen(ride = ride, onClose = { showShareOverlay = false }) }
        } else {
    Column(
        Modifier
            .fillMaxSize()
            .edgeFade()
            .background(LeanTrackColors.ScreenBackground)
            .ambientGlow()
            .verticalScroll(scrollState)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Header(if (ride == null) "RIDE" else formatDate(ride.summary.id), onBack) {
            if (ride != null) {
                Box {
                    Box(Modifier.width(44.dp).height(44.dp).clickable { menuOpen = true }, contentAlignment = Alignment.Center) {
                        Text("⋯", color = LeanTrackColors.CrispWhite, fontSize = 28.sp)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, modifier = Modifier.background(LeanTrackColors.GaugeTrack)) {
                        DropdownMenuItem(
                            text = { Text("Export CSV", color = LeanTrackColors.CrispWhite) },
                            onClick = {
                    menuOpen = false
                    val csv = buildString {
                        appendLine("time_ms,latitude,longitude,speed_kmh,lean_deg,longitudinal_g,altitude_m")
                        ride.points.forEach { p -> appendLine("${p.tMs},${p.lat},${p.lon},${p.kmh},${p.lean},${p.longitudinalG},${p.altitudeM}") }
                    }
                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/csv"; putExtra(Intent.EXTRA_SUBJECT, "RideMetric ride ${ride.summary.id} telemetry CSV"); putExtra(Intent.EXTRA_TEXT, csv) }
                    ctx.startActivity(Intent.createChooser(send, "Export ride telemetry"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete ride", color = LeanTrackColors.DestructiveRed) },
                            onClick = { menuOpen = false; confirmDelete = true }
                        )
                    }
                }
            }
        }
        if (ride == null) {
            Text("Couldn't open this ride.", color = LeanTrackColors.UnitLabel)
        } else {
            val s = ride.summary
            val showPb = rides.size >= 2
            val markers = remember(ride) { peakMarkers(ride.points) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(380.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(LeanTrackColors.GaugeTrack)
                    .glassRim(RoundedCornerShape(18.dp))
            ) {
                RouteView(
                    points = ride.points,
                    mode = heat,
                    markers = markers,
                    selected = selected,
                    onSelect = { selected = it },
                    heatMapEnabled = heatMapEnabled,
                    selectedTelemetryIndex = telemetryIndex,
                    modifier = Modifier.fillMaxSize()
                )
                if (heatMapEnabled) SlidingSegments(
                    labels = listOf("LEAN", "SPEED"),
                    selected = heat.ordinal,
                    onSelect = { heat = HeatMode.entries[it] },
                    track = LeanTrackColors.ScreenBackground.copy(alpha = 0.8f),
                    thumb = LeanTrackColors.ApexOrangeRed,
                    selectedText = LeanTrackColors.CrispWhite,
                    idleText = LeanTrackColors.CrispWhite,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    segmentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                )
                if (ride.points.size > 1) Text(
                    "▶  Replay",
                    color = LeanTrackColors.CrispWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                        .morph("replay", 18.dp)
                        .clip(RoundedCornerShape(50)).background(LeanTrackColors.ApexOrangeRed)
                        .clickable { showReplay = true }.padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
            MapCredit()
            if (heatMapEnabled) Legend(heat, Modifier.fillMaxWidth())
            val sel = selected
            if (sel == null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        PeakLegendBadge(Peak.SPEED)
                        Text("Top speed", color = LeanTrackColors.UnitLabel, fontSize = 11.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        PeakLegendBadge(Peak.LEFT)
                        PeakLegendBadge(Peak.RIGHT)
                        Text("Lean L/R", color = LeanTrackColors.UnitLabel, fontSize = 11.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Text("Tap for details", color = LeanTrackColors.MutedSteel, fontSize = 11.sp)
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PeakLegendBadge(sel.kind)
                    Text(markerInfo(sel, ride.points), color = LeanTrackColors.CrispWhite, fontSize = 13.sp)
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(18.dp), 0.9f)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("RIDE ACTIVITY", color = LeanTrackColors.CrispWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.weight(1f))
                    Text("Share ↗", color = LeanTrackColors.ApexOrangeRed, fontWeight = FontWeight.Bold,
                        modifier = Modifier.morph("share", 12.dp).clickable { showShareOverlay = true })
                }
                Row(Modifier.fillMaxWidth()) {
                    Stat("TOP SPEED", "${s.topKmh.roundToInt()} km/h", Modifier.weight(1.25f), showPb && best.holdsTop(s))
                    Stat("DISTANCE", "${formatKm(s.distanceM)} km", Modifier.weight(1f))
                    Stat("TIME", formatClock(s.durationMs), Modifier.weight(0.95f))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                Row(Modifier.fillMaxWidth()) {
                    Stat("MAX LEFT", "${s.maxLeftDeg.roundToInt()}°", Modifier.weight(1.25f), showPb && best.holdsLeft(s))
                    Stat("MAX RIGHT", "${s.maxRightDeg.roundToInt()}°", Modifier.weight(1f), showPb && best.holdsRight(s))
                    Stat("AVG", "${s.avgKmh.roundToInt()} km/h", Modifier.weight(0.95f))
                }
            }
            if (ride.points.isNotEmpty()) {
                val sample = ride.points[telemetryIndex.coerceIn(ride.points.indices)]
                val gLabel = String.format(Locale.US, "%.2f", sample.longitudinalG)
                val latG = kotlin.math.tan(Math.toRadians(sample.lean.toDouble())).toFloat().coerceIn(-2f, 2f)
                CollapsiblePanel("TELEMETRY", telemetryOpen, { telemetryOpen = !telemetryOpen }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MiniLegendDot(LeanTrackColors.TelemetryCyan, "SPD")
                            MiniLegendDot(LeanTrackColors.ApexOrangeRed, "LEAN")
                            MiniLegendDot(LeanTrackColors.HeatGreen, "GPS G")
                        }
                        Text(formatClock(sample.tMs), color = LeanTrackColors.CrispWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Spacer(Modifier.fillMaxWidth().height(72.dp).drawWithCache {
                                // Built once per size; frames while expanding or scrolling only redraw three paths.
                                val pts = ride.points
                                val maxSpeed = (pts.maxOfOrNull { it.kmh } ?: 1f).coerceAtLeast(1f)
                                val speed = graphPath(pts.size, size) { 1f - pts[it].kmh / maxSpeed }
                                val lean = graphPath(pts.size, size) { 0.5f - pts[it].lean.coerceIn(-60f, 60f) / 120f }
                                val force = graphPath(pts.size, size) { 0.5f - pts[it].longitudinalG.coerceIn(-1.5f, 1.5f) / 3f }
                                onDrawBehind {
                                    drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, size.height * 0.5f),
                                        Offset(size.width, size.height * 0.5f), 1.dp.toPx())
                                    if (pts.size > 1) {
                                        drawPath(speed, LeanTrackColors.TelemetryCyan, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                                        drawPath(lean, LeanTrackColors.ApexOrangeRed, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
                                        drawPath(force, LeanTrackColors.HeatGreen, style = Stroke(1.3.dp.toPx(), join = StrokeJoin.Round))
                                        val cx = telemetryIndex.coerceIn(pts.indices) * size.width / (pts.size - 1)
                                        drawLine(LeanTrackColors.CrispWhite, Offset(cx, 0f), Offset(cx, size.height), 1.5.dp.toPx())
                                    }
                                }
                            })
                            Slider(
                                value = telemetryIndex.toFloat(),
                                onValueChange = { telemetryIndex = it.roundToInt().coerceIn(ride.points.indices) },
                                valueRange = 0f..(ride.points.lastIndex.coerceAtLeast(1)).toFloat(),
                                modifier = Modifier.fillMaxWidth().height(24.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = LeanTrackColors.CrispWhite,
                                    activeTrackColor = LeanTrackColors.ApexOrangeRed,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                                )
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${sample.kmh.roundToInt()} km/h", color = LeanTrackColors.TelemetryCyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text("${sample.lean.roundToInt()}° lean", color = LeanTrackColors.ApexOrangeRed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text("$gLabel G", color = LeanTrackColors.HeatGreen, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box(Modifier.width(1.dp).height(104.dp).background(Color.White.copy(alpha = 0.10f)))
                        GgFrictionPlotCompact(
                            lateralG = latG,
                            longitudinalG = sample.longitudinalG,
                            modifier = Modifier.width(102.dp)
                        )
                    }
                    if (sample.altitudeM != 0f) {
                        Text(
                            "Elevation ${sample.altitudeM.roundToInt()} m",
                            color = LeanTrackColors.UnitLabel,
                            fontSize = 11.sp
                        )
                    }
                }
            }
            // Elevation & grade profile: GPS altitude is noisy, so ignore tiny changes when
            // calculating ascent/descent and show the full ride's elevation envelope.
            val elevationPoints = remember(ride) { ride.points.filter { it.altitudeM > 0f } }
            if (elevationPoints.size >= 2) {
                var ascent = 0f
                var descent = 0f
                var ref = elevationPoints.first().altitudeM
                for (point in elevationPoints) {
                    val delta = point.altitudeM - ref
                    if (abs(delta) >= 3f) {
                        if (delta > 0f) ascent += delta else descent -= delta
                        ref = point.altitudeM
                    }
                }
                val minElev = elevationPoints.minOf { it.altitudeM }
                val maxElev = elevationPoints.maxOf { it.altitudeM }
                CollapsiblePanel("ELEVATION PROFILE", elevationOpen, { elevationOpen = !elevationOpen }) {
                    Spacer(Modifier.fillMaxWidth().height(90.dp).drawWithCache {
                        val span = (maxElev - minElev).coerceAtLeast(1f)
                        val line = graphPath(elevationPoints.size, size) { 1f - (elevationPoints[it].altitudeM - minElev) / span }
                        onDrawBehind { drawPath(line, LeanTrackColors.TelemetryCyan, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round)) }
                    })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${minElev.roundToInt()} m low", color = LeanTrackColors.UnitLabel, fontSize = 11.sp)
                        Text("+${ascent.roundToInt()} m ascent", color = LeanTrackColors.HeatGreen, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text("−${descent.roundToInt()} m descent", color = LeanTrackColors.SignalAmber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text("GPS altitude · grade is estimated between recorded fixes", color = LeanTrackColors.UnitLabel, fontSize = 10.sp)
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = LeanTrackColors.GaugeTrack,
            titleContentColor = LeanTrackColors.CrispWhite,
            textContentColor = LeanTrackColors.UnitLabel,
            title = { Text("Delete this ride?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { RideStore.delete(ctx, id); onDeleted() }) {
                    Text("Delete", color = LeanTrackColors.DestructiveRed)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = LeanTrackColors.CrispWhite) } }
        )
    }
        }
        }
        }
    }
}


@Composable
private fun MiniLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        Text(label, color = LeanTrackColors.UnitLabel, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Compact G-G plot: lateral load estimated from lean angle, longitudinal from recorded GPS speed change. */
@Composable
private fun GgFrictionPlotCompact(
    lateralG: Float,
    longitudinalG: Float,
    modifier: Modifier = Modifier
) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("G-G LOAD", color = LeanTrackColors.UnitLabel, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
        Canvas(Modifier.size(76.dp)) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = size.minDimension * 0.46f
            drawCircle(Color.White.copy(alpha = 0.06f), radius)
            drawCircle(LeanTrackColors.MutedSteel.copy(alpha = 0.50f), radius, style = Stroke(1.dp.toPx()))
            drawCircle(LeanTrackColors.MutedSteel.copy(alpha = 0.28f), radius * 0.60f, style = Stroke(1.dp.toPx()))
            drawLine(LeanTrackColors.MutedSteel.copy(alpha = 0.42f), Offset(cx - radius, cy), Offset(cx + radius, cy), 1.dp.toPx())
            drawLine(LeanTrackColors.MutedSteel.copy(alpha = 0.42f), Offset(cx, cy - radius), Offset(cx, cy + radius), 1.dp.toPx())
            val x = (longitudinalG / 1.5f).coerceIn(-1f, 1f) * radius
            val y = (-lateralG / 1.5f).coerceIn(-1f, 1f) * radius
            drawCircle(LeanTrackColors.SignalAmber.copy(alpha = 0.24f), 8.dp.toPx(), Offset(cx + x, cy + y))
            drawCircle(LeanTrackColors.SignalAmber, 4.dp.toPx(), Offset(cx + x, cy + y))
        }
        Text(
            "Lat ${String.format(Locale.US, "%.2f", abs(lateralG))} · Lon ${String.format(Locale.US, "%.2f", longitudinalG)}",
            color = LeanTrackColors.CrispWhite,
            fontSize = 9.sp,
            maxLines = 1
        )
    }
}
