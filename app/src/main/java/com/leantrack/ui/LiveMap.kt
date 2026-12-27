package com.leantrack.ui

import androidx.compose.ui.graphics.drawscope.scale
import com.leantrack.crew.PinNav
import com.leantrack.Options
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.lerp
import com.leantrack.ride.RideRecorder
import com.leantrack.AppLog
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.Color
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.leantrack.crew.CrewRider
import com.leantrack.crew.CrewLooks
import com.leantrack.crew.LostRider
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.leantrack.crew.CrewManager
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.GlassPanel
import com.leantrack.ui.theme.leanColorFor
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/** Where the rider is now. [bearing] is the direction of travel in degrees, when known. */
data class LiveFix(val lat: Double, val lon: Double, val bearing: Float?)

internal fun normalizeHeadingDeg(deg: Float): Float {
    var d = deg % 360f
    if (d > 180f) d -= 360f
    if (d <= -180f) d += 360f
    return d
}

internal fun rotateOffset(v: Offset, deg: Float): Offset {
    if (abs(deg) < 0.001f) return v
    val r = Math.toRadians(deg.toDouble())
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    return Offset(v.x * c - v.y * s, v.x * s + v.y * c)
}

/** What the rider has done to the live map: zoomed, dragged, or twisted it away from North-up. */
@Stable
class LiveMapState {
    /** Zoom chosen by pinching; null lets the map ease out with speed. */
    var manualZoom by mutableStateOf<Double?>(null)

    /** Map centre once the rider drags the map; null means it follows the rider. */
    var free by mutableStateOf<LiveFix?>(null)
    var pan by mutableStateOf(Offset.Zero)

    /** Clockwise map rotation in degrees (0 = North-up). */
    var rotationDeg by mutableFloatStateOf(0f)

    /** Extra zoom levels out while a recorded ride is moving. */
    /** True while fingers are zooming or dragging the map. */
    var touching by mutableStateOf(false)

    var rideZoomOut by mutableFloatStateOf(0f)

    /** The follow zoom and position actually drawn: both ease towards the GPS instead of jumping to it. */
    var autoZoom by mutableFloatStateOf(17f)
    var shown by mutableStateOf<LiveFix?>(null)

    /** Road route to the crew pin, as (lat, lon); empty until one is fetched. */
    /** 0 to 1 as a newly dropped pin falls into place. */
    var pinDrop by mutableFloatStateOf(1f)

    /** Turns along [route]: where, and what to say. */
    var turns: List<Pair<Pair<Double, Double>, String>> = emptyList()

    var route by mutableStateOf<List<Pair<Double, Double>>>(emptyList())

    /** The pin [route] leads to, kept while its line fades out. */
    var routePin by mutableStateOf<CrewRider?>(null)
    var routeTo: Pair<Double, Double>? = null
    var routeAlpha by mutableFloatStateOf(0f)

    /** 0 to 1 as gas stations appear (first load, or the setting switched). */
    var fuelShow by mutableFloatStateOf(0f)

    val following: Boolean get() = free == null && manualZoom == null
    val isRotated: Boolean get() = abs(normalizeHeadingDeg(rotationDeg)) >= 1.5f

    /** A button press waiting to be animated by the map; a drag or pinch cancels it. */
    internal var homing by mutableStateOf<Homing?>(null)

    /**
     * Makes whatever is at the map's centre the new [free] spot, so zoom, twist and the compass
     * always turn about the centre rather than a point left behind by a drag.
     */
    internal fun settle(size: Size, zoom: Double) {
        val c = free ?: return
        if (pan == Offset.Zero) return
        val a = Offset(size.width / 2f, size.height * 0.40f) + pan
        val proj = FollowProjection(c.lat, c.lon, zoom, size.width, size.height, a.x, a.y)
        val (lat, lon) = proj.latLonAt(a + rotateOffset(Offset.Zero - pan, -rotationDeg))
        free = LiveFix(lat, lon, c.bearing)
        pan = Offset.Zero
    }

    fun recenter() {
        homing = Homing.FOLLOW
    }

    fun resetNorth() {
        if (homing == null) homing = Homing.NORTH
    }

    /** Eases back to North-up and, for [Homing.FOLLOW], glides and zooms back to the rider. */
    internal suspend fun goHome(kind: Homing) {
        val fromRot = normalizeHeadingDeg(rotationDeg)
        val fromZoom = manualZoom
        val fromFree = free
        val fromPan = pan
        animate(0f, 1f, animationSpec = tween(if (kind == Homing.FOLLOW) 750 else 450, easing = FastOutSlowInEasing)) { v, _ ->
            rotationDeg = fromRot * (1f - v)
            if (kind == Homing.FOLLOW) {
                val target = shown
                val followZoom = (autoZoom - rideZoomOut).toDouble()
                val z0 = fromZoom ?: followZoom
                val z = z0 + (followZoom - z0) * v
                manualZoom = z
                pan = fromPan * (1f - v)
                if (fromFree != null && target != null) {
                    // The gap closes evenly on screen: it must shrink faster as the map grows.
                    val left = (1.0 - v) * minOf(1.0, 2.0.pow(z0 - z))
                    free = LiveFix(target.lat + (fromFree.lat - target.lat) * left,
                        target.lon + (fromFree.lon - target.lon) * left, fromFree.bearing)
                }
            }
        }
        if (kind == Homing.FOLLOW) {
            manualZoom = null
            free = null
            pan = Offset.Zero
        }
        rotationDeg = 0f
        homing = null
    }
}

internal enum class Homing { NORTH, FOLLOW }

/**
 * A rider on the map. Close in it is our round blip; zoomed out ([pin] rising to 1) it grows into a
 * white photo pin whose tip marks the spot. Kept upright however the map is turned.
 */
private fun DrawScope.drawBlip(at: Offset, photo: ImageBitmap?, name: String, colour: Color, pin: Float, turn: Float) {
    fun mix(a: Float, b: Float) = a + (b - a) * pin
    val r = mix(13.dp.toPx(), 21.dp.toPx())
    val ring = r + mix(2.5.dp.toPx(), 3.5.dp.toPx())
    val tail = 8.dp.toPx() * pin
    val c = at - Offset(0f, (ring + tail) * pin)
    val border = lerp(colour, LeanTrackColors.CrispWhite, pin)
    rotate(-turn, pivot = at) {
        if (pin > 0f) {
            drawCircle(Color.Black.copy(alpha = 0.3f * pin), ring * 0.5f, at)
            val point = Path().apply {
                moveTo(c.x - ring * 0.42f, c.y + ring * 0.85f)
                lineTo(c.x, c.y + ring + tail)
                lineTo(c.x + ring * 0.42f, c.y + ring * 0.85f)
                close()
            }
            drawPath(point, border)
        }
        drawCircle(LeanTrackColors.ScreenBackground, ring + 1.5.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
        drawCircle(border, ring, c)
        if (photo != null) {
            clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }) {
                drawImage(photo, dstOffset = IntOffset((c.x - r).toInt(), (c.y - r).toInt()),
                    dstSize = IntSize((r * 2f).toInt() + 1, (r * 2f).toInt() + 1), filterQuality = FilterQuality.Medium)
            }
        } else {
            drawCircle(colour, r, c)
            drawLabel(name.trim().take(1).uppercase().ifBlank { "R" }, c + Offset(0f, r * 0.36f), r, LeanTrackColors.ScreenBackground)
        }
    }
}

/** A greyed blip with the rider's name and age; held at the screen edge when it's out of view. */
private fun DrawScope.drawLostRider(l: LostRider, at: Offset, mapSize: Size, turn: Float, pivot: Offset, pinned: Float) {
    // Work in real screen coordinates to clamp, then turn back into the rotated map's coordinates.
    val screen = pivot + rotateOffset(at - pivot, turn)
    val margin = 40.dp.toPx()
    val held = Offset(
        screen.x.coerceIn(margin, (mapSize.width - margin).coerceAtLeast(margin)),
        screen.y.coerceIn(margin * 3f, (mapSize.height * 0.6f).coerceAtLeast(margin * 3f))
    )
    val shown = pivot + rotateOffset((if (screen.x in 0f..mapSize.width && screen.y in 0f..mapSize.height) screen else held) - pivot, -turn)
    val photo = CrewLooks.byRider[l.rider.riderId]?.photo
    // Held at the screen edge it isn't marking a spot, so it stays round.
    val pin = if (screen.x in 0f..mapSize.width && screen.y in 0f..mapSize.height) pinned else 0f
    drawBlip(shown, photo, l.rider.name, LeanTrackColors.MutedSteel, pin, turn)
    rotate(-turn, pivot = shown) {
        drawCircle(LeanTrackColors.ScreenBackground.copy(alpha = 0.5f), 13.dp.toPx() + 8.dp.toPx() * pin,
            shown - Offset(0f, 33.dp.toPx() * pin))
    }
    val age = if (l.minutes < 1) "just now" else "${l.minutes} min ago"
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 11.dp.toPx()
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setShadowLayer(4.dp.toPx(), 0f, 0f, android.graphics.Color.BLACK)
    }
    rotate(-turn, pivot = shown) {
        drawContext.canvas.nativeCanvas.drawText("${l.rider.name} · $age", shown.x, shown.y + 30.dp.toPx(), paint)
    }
}

/** Draws the whole live map (tiles, pin route, crew, rider) at [mapSize]. */
internal fun DrawScope.drawLiveMap(
    ctx: Context,
    mapSize: Size,
    fix: LiveFix?,
    speedKmh: Int?,
    state: LiveMapState,
    crewRiders: List<CrewRider> = emptyList(),
    lost: List<LostRider> = emptyList()
) {
    drawRect(LeanTrackColors.ScreenBackground, size = mapSize)
    val f = fix ?: return
    val here = state.shown ?: f
    val center = state.free ?: here
    val a = Offset(mapSize.width / 2f, mapSize.height * 0.40f) + state.pan
    val rot = normalizeHeadingDeg(state.rotationDeg)
    val isRotated = abs(rot) >= 0.5f

    // Only pad the tile viewport when rotated, so North-up never over-fetches off-screen tiles.
    val pad = if (isRotated) {
        val reach = kotlin.math.hypot(maxOf(abs(a.x), abs(mapSize.width - a.x)), maxOf(abs(a.y), abs(mapSize.height - a.y)))
        (reach - minOf(a.x, mapSize.width - a.x, a.y, mapSize.height - a.y)).coerceAtLeast(0f)
    } else 0f
    val zoom = state.manualZoom ?: (state.autoZoom - state.rideZoomOut).toDouble()
    // Photo pins once pinched out. The limit stays under the follow zoom, so riding fast never triggers them.
    val pinFrom = minOf(15.6, (state.autoZoom - state.rideZoomOut) - 0.3)
    val pinned = ((pinFrom - zoom) / 0.8).coerceIn(0.0, 1.0).toFloat()
    val turned = if (isRotated) rot else 0f
    val proj = FollowProjection(
        center.lat, center.lon,
        zoom,
        mapSize.width + pad * 2f,
        mapSize.height + pad * 2f,
        a.x + pad,
        a.y + pad
    )

    rotate(degrees = if (isRotated) rot else 0f, pivot = a) {
        val shiftedTiles = proj.tiles().map { t ->
            Tile(t.z, t.x, t.y, Offset(t.at.x - pad, t.at.y - pad), t.size)
        }
        drawTiles(ctx, if (!isRotated) shiftedTiles else shiftedTiles.filter { t ->
            val half = t.size / 2f
            val p = a + rotateOffset(t.at + Offset(half, half) - a, rot)
            val r = t.size * 0.71f
            p.x > -r && p.x < mapSize.width + r && p.y > -r && p.y < mapSize.height + r
        })

        fun screenAt(lat: Double, lon: Double): Offset = proj.at(lat, lon) - Offset(pad, pad)

        val pin = crewPin(crewRiders)
        (pin ?: state.routePin)?.let { to ->
            if (state.routeAlpha > 0f) drawPinRoute(state.route, f, to, state.routeAlpha) { la, lo -> screenAt(la, lo) }
        }

        // Gas stations show until the view reaches more than 10 km either side.
        val fuel = state.fuelShow * fuelAlpha(f.lat, zoom, mapSize.width)
        if (fuel > 0f) Fuel.stations.forEach { s ->
            val p = screenAt(s.lat, s.lon)
            rotate(-turned, pivot = p) {
                scale(0.6f + 0.4f * fuel, pivot = p) { drawPump(p, s.id == Fuel.selected?.id, fuel) }
            }
        }
        val newest = crewRiders.maxOfOrNull { it.pinAtMs }
        crewRiders.filter { it.pinLat != null && it.pinLon != null }.sortedBy { it.pinAtMs }.forEach { rider ->
            val mineLook = RiderProfile.current.takeIf { rider.isSelf }
            val look = CrewLooks.byRider[rider.riderId]
            val p = screenAt(rider.pinLat!!, rider.pinLon!!)
            rotate(-turned, pivot = p) {
                drawPinHead(p, if (rider.pinAtMs == newest) state.pinDrop else 1f,
                    mineLook?.photo?.asImageBitmap() ?: look?.photo, rider.name,
                    Color(mineLook?.accent ?: look?.accent ?: RiderProfile.current.accent),
                    rider.riderId == pin?.riderId)
            }
        }

        val me = screenAt(here.lat, here.lon)
        val r = 9.dp.toPx()
        val mine = Color(RiderProfile.current.accent)
        val myPhoto = RiderProfile.current.photo?.asImageBitmap()
        drawCircle(mine.copy(alpha = 0.22f * (1f - pinned)), r * 2.4f, me)
        here.bearing?.let { bearing ->
            rotate(bearing, pivot = me) {
                val arrow = Path().apply {
                    moveTo(me.x, me.y - r * 3.1f)
                    lineTo(me.x + r * 0.8f, me.y - r * 2.05f)
                    lineTo(me.x - r * 0.8f, me.y - r * 2.05f)
                    close()
                }
                drawPath(arrow, mine.copy(alpha = 1f - pinned))
            }
        }

        // Connected Crew Up riders (excluding self, which is drawn as the primary cyan dot).
        val crewR = 7.dp.toPx()
        for (l in lost) drawLostRider(l, screenAt(l.rider.lat!!, l.rider.lon!!), mapSize, turned, a, pinned)
        val lostIds = lost.mapTo(HashSet()) { it.rider.riderId }
        for (rider in crewRiders) {
            if (rider.isSelf || rider.riderId in lostIds) continue
            val rLat = rider.lat ?: continue
            val rLon = rider.lon ?: continue
            val pt = screenAt(rLat, rLon)
            val look = CrewLooks.byRider[rider.riderId]
            val col = look?.accent?.let { Color(it) } ?: leanColorFor(abs(rider.leanDeg))
            val photo = look?.photo
            // Keep riders visible even when their map position is outside the viewport.
            if (pt.x < 0f || pt.x > mapSize.width || pt.y < 0f || pt.y > mapSize.height) {
                val cx = mapSize.width * 0.5f
                val cy = mapSize.height * 0.5f
                val dx = pt.x - cx
                val dy = pt.y - cy
                val scale = minOf((mapSize.width * 0.44f) / abs(dx).coerceAtLeast(1f), (mapSize.height * 0.44f) / abs(dy).coerceAtLeast(1f))
                val edge = Offset(cx + dx * scale, cy + dy * scale)
                drawBlip(edge, photo, rider.name, col, 0f, turned)
                continue
            }
            drawCircle(col.copy(alpha = 0.25f * (1f - pinned)), crewR * 2.6f, pt)
            rider.bearing?.let { b ->
                rotate(b, pivot = pt) {
                    val arrow = Path().apply {
                        moveTo(pt.x, pt.y - crewR * 3.7f)
                        lineTo(pt.x + crewR * 0.8f, pt.y - crewR * 2.65f)
                        lineTo(pt.x - crewR * 0.8f, pt.y - crewR * 2.65f)
                        close()
                    }
                    drawPath(arrow, col.copy(alpha = 1f - pinned))
                }
            }
            drawBlip(pt, photo, rider.name, col, pinned, turned)
        }

        drawBlip(me, myPhoto, RiderProfile.current.name, mine, pinned, turned)
    }
}

/** Minimal glass compass pill that fades in when the map is rotated and snaps back to North-up on tap. */
@Composable
internal fun FadingCompass(
    rotationDeg: Float,
    visible: Boolean,
    onResetNorth: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: (DrawScope.(Size) -> Unit)? = null,
    backdropSize: Size = Size.Zero
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(260)),
        modifier = modifier
    ) {
        GlassPanel(
            modifier = motionBlur(8.dp)
                .size(42.dp)
                .semantics {
                    role = Role.Button
                    contentDescription = "Reset map to North"
                },
            shape = CircleShape,
            backdrop = backdrop,
            backdropSize = backdropSize,
            strength = 1.0f,
            blurRadius = 14.dp,
            contentAlignment = Alignment.Center,
            onClick = onResetNorth
        ) {
            Canvas(Modifier.size(24.dp)) {
                val r = size.minDimension / 2f
                drawCircle(
                    color = LeanTrackColors.MutedSteel.copy(alpha = 0.32f),
                    radius = r - 1.dp.toPx(),
                    style = Stroke(width = 1.dp.toPx())
                )
                rotate(degrees = rotationDeg, pivot = center) {
                    val needleLen = r * 0.76f
                    val halfW = r * 0.24f
                    val north = Path().apply {
                        moveTo(center.x, center.y - needleLen)
                        lineTo(center.x + halfW, center.y)
                        lineTo(center.x - halfW, center.y)
                        close()
                    }
                    val south = Path().apply {
                        moveTo(center.x, center.y + needleLen)
                        lineTo(center.x + halfW, center.y)
                        lineTo(center.x - halfW, center.y)
                        close()
                    }
                    drawPath(north, LeanTrackColors.ApexOrangeRed)
                    drawPath(south, LeanTrackColors.MutedSteel.copy(alpha = 0.75f))
                    drawPath(
                        north,
                        LeanTrackColors.ApexOrangeRed,
                        style = Stroke(width = 0.8.dp.toPx(), join = StrokeJoin.Round)
                    )
                    drawCircle(LeanTrackColors.ScreenBackground, r * 0.14f, center)
                    drawCircle(LeanTrackColors.CrispWhite, r * 0.08f, center)
                }
            }
        }
    }
}

/** Dark map that follows the rider (until dragged), with pinch-zoom, two-finger rotation, and lean-colored trail. */
@Composable
internal fun LiveMap(
    fix: LiveFix?,
    speedKmh: Int?,
    state: LiveMapState,
    modifier: Modifier = Modifier,
    crewRiders: List<CrewRider> = emptyList(),
    lost: List<LostRider> = emptyList()
) {
    val ctx = LocalContext.current
    // Starts above 10 km/h and ends below 6, so stop-and-go traffic doesn't make the map pump.
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(speedKmh) {
        val v = speedKmh ?: return@LaunchedEffect
        if (v > 10) moving = true else if (v < 6) moving = false
    }
    val zoomOut by animateFloatAsState(if (moving && RideRecorder.recording) 1.3f else 0f, tween(1200), label = "rideZoom")
    SideEffect { state.rideZoomOut = zoomOut }
    // Only a real change of pace moves the zoom, so GPS speed noise can't pump the map.
    var zoomKmh by remember { mutableStateOf(speedKmh ?: 0) }
    LaunchedEffect(speedKmh) {
        val v = speedKmh ?: return@LaunchedEffect
        if (abs(v - zoomKmh) >= 8) zoomKmh = v
    }
    val speedZoom by animateFloatAsState(17f - (zoomKmh - 20).coerceIn(0, 60) / 30f, tween(2500), label = "speedZoom")
    SideEffect { state.autoZoom = speedZoom }
    // Glide between GPS fixes. 30 steps a second is smooth without redrawing on every screen refresh.
    LaunchedEffect(fix) {
        val to = fix ?: return@LaunchedEffect
        val from = state.shown
        if (from == null || abs(to.lat - from.lat) + abs(to.lon - from.lon) > 0.005) {
            state.shown = to
            return@LaunchedEffect
        }
        var drawn = 0f
        animate(0f, 1f, animationSpec = tween(900, easing = LinearEasing)) { v, _ ->
            if (v - drawn >= 0.036f || v == 1f) {
                drawn = v
                state.shown = LiveFix(from.lat + (to.lat - from.lat) * v, from.lon + (to.lon - from.lon) * v, to.bearing)
            }
        }
    }
    val autoNow by rememberUpdatedState((state.autoZoom - state.rideZoomOut).toDouble())
    val fixNow by rememberUpdatedState(state.shown ?: fix)
    val crewNow by rememberUpdatedState(crewRiders)
    PinRouteUpdater(fix, crewRiders, state)
    val fuelShow by animateFloatAsState(if (Options.gasStations && Fuel.stations.isNotEmpty()) 1f else 0f, tween(700), label = "fuel")
    SideEffect { state.fuelShow = fuelShow }
    LaunchedEffect(fix, Options.gasStations) { Fuel.refresh(fix) }
    LaunchedEffect(state.homing) { state.homing?.let { state.goHome(it) } }

    // Every phone replays the drop when a newer pin arrives.
    val pinAt = crewRiders.filter { it.pinLat != null }.maxOfOrNull { it.pinAtMs }
    LaunchedEffect(pinAt) {
        if (Options.reducedMotion) state.pinDrop = 1f
        else if (pinAt != null) animate(0f, 1f, animationSpec = tween(700, easing = Easing {
            android.view.animation.BounceInterpolator().getInterpolation(it)
        })) { v, _ -> state.pinDrop = v }
    }

    var viewSize by remember { mutableStateOf<Size?>(null) }
    var holdAt by remember { mutableStateOf<Offset?>(null) }
    var holdFill by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(holdAt) {
        holdFill = 0f
        if (holdAt != null) animate(0f, 1f, animationSpec = tween(1000, easing = LinearEasing)) { v, _ -> holdFill = v }
    }
    val haptic = LocalHapticFeedback.current
    Canvas(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val f = fixNow ?: return@awaitEachGesture
                if (crewNow.isEmpty() && Fuel.stations.isEmpty()) return@awaitEachGesture
                val p = down.position
                var lifted = false
                if (crewNow.isNotEmpty() && CrewManager.canPin) holdAt = p
                try {
                    // Returns early (non-null) if the finger lifts, drags or gets company.
                    val cancelled = withTimeoutOrNull(1000L) {
                        while (true) {
                            val changes = awaitPointerEvent().changes
                            val c = changes.firstOrNull { it.id == down.id }
                            if (changes.size > 1 || c == null || !c.pressed ||
                                (c.position - p).getDistance() > viewConfiguration.touchSlop) {
                                lifted = changes.size == 1 && c != null && !c.pressed
                                break
                            }
                        }
                        true
                    }
                    if (lifted) {
                        val c = state.free ?: f
                        val anchor = Offset(size.width / 2f, size.height * 0.40f) + state.pan
                        val zoom = state.manualZoom ?: autoNow
                        val proj = FollowProjection(c.lat, c.lon, zoom, size.width.toFloat(), size.height.toFloat(), anchor.x, anchor.y)
                        fun screen(lat: Double, lon: Double) = anchor + rotateOffset(proj.at(lat, lon) - anchor, state.rotationDeg)
                        val pinHit = crewNow.filter { it.pinLat != null }.minByOrNull {
                            (screen(it.pinLat!!, it.pinLon!!) - Offset(0f, 24.dp.toPx()) - p).getDistance()
                        }?.takeIf { (screen(it.pinLat!!, it.pinLon!!) - Offset(0f, 24.dp.toPx()) - p).getDistance() < 28.dp.toPx() }
                        val fuelHit = if (pinHit == null && Options.gasStations && fuelAlpha(f.lat, zoom, size.width.toFloat()) > 0.35f)
                            Fuel.stations.minByOrNull { (screen(it.lat, it.lon) - p).getDistance() }
                                ?.takeIf { (screen(it.lat, it.lon) - p).getDistance() < 24.dp.toPx() } else null
                        PinNav.tapped = pinHit?.riderId
                        Fuel.selected = fuelHit
                    } else if (cancelled == null && crewNow.isNotEmpty() && CrewManager.canPin) {
                        val c = state.free ?: f
                        val anchor = Offset(size.width / 2f, size.height * 0.40f) + state.pan
                        val unrotated = anchor + rotateOffset(p - anchor, -state.rotationDeg)
                        val proj = FollowProjection(c.lat, c.lon, state.manualZoom ?: autoNow,
                            size.width.toFloat(), size.height.toFloat(), anchor.x, anchor.y)
                        val (lat, lon) = proj.latLonAt(unrotated)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        CrewManager.dropPin(lat, lon)
                    }
                } finally {
                    holdAt = null
                }
            }
        }.mapGestures(
            key = Unit,
            rotation = { state.rotationDeg },
            onRotate = { state.rotationDeg = it },
            // The map centre (the rider, while following) is the fixed point.
            onZoom = { state.manualZoom = ((state.manualZoom ?: autoNow) + log2(it.toDouble())).coerceIn(2.0, 19.0) },
            onDrag = { move ->
                fixNow?.let { f ->
                    if (state.free == null) state.free = f
                    state.pan += move
                    state.settle(viewSize ?: return@let, state.manualZoom ?: autoNow)
                }
            },
            hold = {
                viewSize?.let { state.settle(it, state.manualZoom ?: autoNow) }
                val free = state.free
                val pan = state.pan
                val restore: () -> Unit = { state.free = free; state.pan = pan }
                restore
            },
            onTouch = {
                state.touching = it
                if (it) state.homing = null
            }
        ).onSizeChanged { viewSize = Size(it.width.toFloat(), it.height.toFloat()) }
    ) {
        drawLiveMap(ctx, size, fix, speedKmh, state, crewRiders, lost)
        holdAt?.let { at ->
            val r = 36.dp.toPx()
            val ring = Size(r * 2f, r * 2f)
            val corner = at - Offset(r, r)
            drawCircle(LeanTrackColors.ScreenBackground.copy(alpha = 0.6f), r, at, style = Stroke(6.dp.toPx()))
            drawArc(LeanTrackColors.ApexOrangeRed, -90f, 360f * holdFill, false, corner, ring,
                style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

/** Solid while the view reaches 6 km either side, gone at 10 km, easing between so a pinch fades them. */
private fun fuelAlpha(lat: Double, zoom: Double, width: Float): Float {
    val reach = 40_075_016.0 * cos(Math.toRadians(lat)) / (384.0 * 2.0.pow(zoom)) * width / 2
    val t = ((10_000.0 - reach) / 4_000.0).coerceIn(0.0, 1.0).toFloat()
    return t * t * (3f - 2f * t)
}

private fun DrawScope.drawPump(at: Offset, selected: Boolean, alpha: Float) {
    val ink = (if (selected) LeanTrackColors.ScreenBackground else LeanTrackColors.CrispWhite).copy(alpha = alpha)
    drawCircle((if (selected) LeanTrackColors.ApexOrangeRed else LeanTrackColors.ScreenBackground).copy(alpha = alpha), 11.dp.toPx(), at)
    drawCircle(LeanTrackColors.MutedSteel.copy(alpha = alpha), 11.dp.toPx(), at, style = Stroke(1.dp.toPx()))
    val u = 1.dp.toPx()
    drawRect(ink, at + Offset(-4f * u, -5f * u), Size(6f * u, 10f * u), style = Stroke(1.4f * u))
    drawLine(ink, at + Offset(2f * u, -1f * u), at + Offset(5f * u, 3f * u), 1.4f * u, StrokeCap.Round)
    drawLine(ink, at + Offset(5f * u, 3f * u), at + Offset(5f * u, -4f * u), 1.4f * u, StrokeCap.Round)
}

/** A dropped pin carrying the face (or initial) of whoever dropped it. */
private fun DrawScope.drawPinHead(end: Offset, drop: Float, photo: ImageBitmap?, name: String, colour: Color, active: Boolean) {
    drawCircle(LeanTrackColors.ScreenBackground.copy(alpha = 0.7f), 3.dp.toPx() + 4.dp.toPx() * drop, end)
    val tip = end - Offset(0f, (1f - drop) * 120.dp.toPx())
    val head = tip - Offset(0f, 24.dp.toPx())
    val r = 13.dp.toPx()
    drawLine(LeanTrackColors.CrispWhite, tip, head, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
    drawCircle(if (active) LeanTrackColors.TelemetryCyan else LeanTrackColors.CrispWhite, r + 2.5.dp.toPx(), head)
    drawCircle(colour, r, head)
    if (photo != null) {
        clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(head, r)) }) {
            drawImage(photo, dstOffset = IntOffset((head.x - r).toInt(), (head.y - r).toInt()),
                dstSize = IntSize((r * 2f).toInt() + 1, (r * 2f).toInt() + 1), filterQuality = FilterQuality.Medium)
        }
    } else {
        drawLabel(name.trim().take(1).uppercase().ifBlank { "R" }, head + Offset(0f, r * 0.36f), r, LeanTrackColors.ScreenBackground)
    }
}
