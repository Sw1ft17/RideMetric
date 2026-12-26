package com.leantrack.ui

import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculatePan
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

    /** Road route to the crew pin, as (lat, lon); empty until one is fetched. */
    /** 0 to 1 as a newly dropped pin falls into place. */
    var pinDrop by mutableFloatStateOf(1f)

    /** Turns along [route]: where, and what to say. */
    var turns: List<Pair<Pair<Double, Double>, String>> = emptyList()

    var route by mutableStateOf<List<Pair<Double, Double>>>(emptyList())

    val following: Boolean get() = free == null && manualZoom == null
    val isRotated: Boolean get() = abs(normalizeHeadingDeg(rotationDeg)) >= 1.5f

    fun recenter() {
        manualZoom = null
        free = null
        pan = Offset.Zero
        rotationDeg = 0f
    }

    fun resetNorth() {
        rotationDeg = 0f
    }
}

/** A round profile picture inside a ring of the rider's colour, kept upright however the map is turned. */
private fun DrawScope.drawPhotoBlip(at: Offset, photo: ImageBitmap, border: Color, turn: Float) {
    val r = 13.dp.toPx()
    drawCircle(LeanTrackColors.ScreenBackground, r + 4.dp.toPx(), at)
    drawCircle(border, r + 2.5.dp.toPx(), at)
    val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(at, r)) }
    rotate(-turn, pivot = at) {
        clipPath(circle) {
            drawImage(
                photo,
                dstOffset = IntOffset((at.x - r).toInt(), (at.y - r).toInt()),
                dstSize = IntSize((r * 2f).toInt() + 1, (r * 2f).toInt() + 1),
                filterQuality = FilterQuality.Medium
            )
        }
    }
}

/** A greyed blip with the rider's name and age; held at the screen edge when it's out of view. */
private fun DrawScope.drawLostRider(l: LostRider, at: Offset, mapSize: Size, turn: Float, pivot: Offset) {
    // Work in real screen coordinates to clamp, then turn back into the rotated map's coordinates.
    val screen = pivot + rotateOffset(at - pivot, turn)
    val margin = 40.dp.toPx()
    val held = Offset(
        screen.x.coerceIn(margin, (mapSize.width - margin).coerceAtLeast(margin)),
        screen.y.coerceIn(margin * 3f, (mapSize.height * 0.6f).coerceAtLeast(margin * 3f))
    )
    val shown = pivot + rotateOffset((if (screen.x in 0f..mapSize.width && screen.y in 0f..mapSize.height) screen else held) - pivot, -turn)
    val photo = CrewLooks.byRider[l.rider.riderId]?.photo
    val grey = LeanTrackColors.MutedSteel
    if (photo != null) {
        drawPhotoBlip(shown, photo, grey, turn)
        drawCircle(LeanTrackColors.ScreenBackground.copy(alpha = 0.55f), 13.dp.toPx(), shown)
    } else {
        drawCircle(LeanTrackColors.ScreenBackground, 10.dp.toPx(), shown)
        drawCircle(grey, 7.dp.toPx(), shown)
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
    val autoZoom = 17.0 - ((speedKmh ?: 0) - 20).coerceIn(0, 60) / 30.0 - state.rideZoomOut
    val center = state.free ?: f
    val a = Offset(mapSize.width / 2f, mapSize.height * 0.40f) + state.pan
    val rot = normalizeHeadingDeg(state.rotationDeg)
    val isRotated = abs(rot) >= 0.5f

    // Only pad the tile viewport when rotated, so North-up never over-fetches off-screen tiles.
    val pad = if (isRotated) {
        val reach = kotlin.math.hypot(maxOf(abs(a.x), abs(mapSize.width - a.x)), maxOf(abs(a.y), abs(mapSize.height - a.y)))
        (reach - minOf(a.x, mapSize.width - a.x, a.y, mapSize.height - a.y)).coerceAtLeast(0f)
    } else 0f
    val proj = FollowProjection(
        center.lat, center.lon,
        state.manualZoom ?: autoZoom,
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
        if (pin != null) drawPinRoute(state.route, f, pin, state.pinDrop) { la, lo -> screenAt(la, lo) }

        val me = screenAt(f.lat, f.lon)
        val r = 9.dp.toPx()
        drawCircle(Color(RiderProfile.current.accent).copy(alpha = 0.22f), r * 2.4f, me)
        val myPhoto = RiderProfile.current.photo?.asImageBitmap()
        f.bearing?.let { bearing ->
            rotate(bearing, pivot = me) {
                val arrow = Path().apply {
                    moveTo(me.x, me.y - r * 2.6f)
                    lineTo(me.x + r * 0.9f, me.y - r * 1.3f)
                    lineTo(me.x - r * 0.9f, me.y - r * 1.3f)
                    close()
                }
                // A photo blip is bigger, so push the arrow out past it.
                translate(top = if (myPhoto != null) -6.dp.toPx() else 0f) {
                    drawPath(arrow, Color(RiderProfile.current.accent))
                }
            }
        }

        // Connected Crew Up riders (excluding self, which is drawn as the primary cyan dot).
        val crewR = 7.dp.toPx()
        for (l in lost) drawLostRider(l, screenAt(l.rider.lat!!, l.rider.lon!!), mapSize, if (isRotated) rot else 0f, a)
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
                if (photo != null) {
                    drawPhotoBlip(edge, photo, col, if (isRotated) rot else 0f)
                    continue
                }
                drawCircle(LeanTrackColors.ScreenBackground, crewR + 3.dp.toPx(), edge)
                drawCircle(col, crewR + 1.dp.toPx(), edge)
                val initials = rider.name.trim().split(Regex("\\s+")).take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("")
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 10.dp.toPx(); textAlign = android.graphics.Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD }
                drawContext.canvas.nativeCanvas.drawText(initials.ifBlank { "R" }, edge.x, edge.y + 3.dp.toPx(), paint)
                continue
            }
            drawCircle(col.copy(alpha = 0.25f), crewR * 2.1f, pt)
            rider.bearing?.let { b ->
                rotate(b, pivot = pt) {
                    val arrow = Path().apply {
                        moveTo(pt.x, pt.y - crewR * 2.2f)
                        lineTo(pt.x + crewR * 0.78f, pt.y - crewR * 1.15f)
                        lineTo(pt.x - crewR * 0.78f, pt.y - crewR * 1.15f)
                        close()
                    }
                    translate(top = if (photo != null) -8.dp.toPx() else 0f) { drawPath(arrow, col) }
                }
            }
            if (photo != null) {
                drawPhotoBlip(pt, photo, col, if (isRotated) rot else 0f)
            } else {
                drawCircle(LeanTrackColors.ScreenBackground, crewR + 2.5.dp.toPx(), pt)
                drawCircle(col, crewR, pt)
            }
        }

        if (myPhoto != null) {
            drawPhotoBlip(me, myPhoto, Color(RiderProfile.current.accent), if (isRotated) rot else 0f)
        } else {
            drawCircle(LeanTrackColors.ScreenBackground, r + 3.dp.toPx(), me)
            drawCircle(Color(RiderProfile.current.accent), r, me)
        }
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
            modifier = Modifier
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
    val autoZoom = 17.0 - ((speedKmh ?: 0) - 20).coerceIn(0, 60) / 30.0 - state.rideZoomOut
    // Starts above 10 km/h and ends below 6, so stop-and-go traffic doesn't make the map pump.
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(speedKmh) {
        val v = speedKmh ?: 0
        if (v > 10) moving = true else if (v < 6) moving = false
    }
    val zoomOut by animateFloatAsState(if (moving && RideRecorder.recording) 1.3f else 0f, tween(1200), label = "rideZoom")
    SideEffect { state.rideZoomOut = zoomOut }
    val autoNow by rememberUpdatedState(autoZoom)
    val fixNow by rememberUpdatedState(fix)
    val crewNow by rememberUpdatedState(crewRiders)
    PinRouteUpdater(fix, crewRiders, state)

    // Every phone replays the drop when a newer pin arrives.
    val pinAt = crewPin(crewRiders)?.pinAtMs
    LaunchedEffect(pinAt) {
        if (pinAt != null) animate(0f, 1f, animationSpec = tween(700, easing = Easing {
            android.view.animation.BounceInterpolator().getInterpolation(it)
        })) { v, _ -> state.pinDrop = v }
    }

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
                if (crewNow.isEmpty()) return@awaitEachGesture
                val p = down.position
                holdAt = p
                try {
                    // Returns early (non-null) if the finger lifts, drags or gets company.
                    val cancelled = withTimeoutOrNull(1000L) {
                        while (true) {
                            val changes = awaitPointerEvent().changes
                            val c = changes.firstOrNull { it.id == down.id }
                            if (changes.size > 1 || c == null || !c.pressed ||
                                (c.position - p).getDistance() > viewConfiguration.touchSlop) break
                        }
                        true
                    }
                    if (cancelled == null) {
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
        }.pointerInput(Unit) {
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                var pinched = false
                var dragging = false
                var dragged = Offset.Zero
                // What to restore if a "drag" turns out to be the first finger of a pinch.
                val freeBefore = state.free
                val panBefore = state.pan
                var dragStartedAt = 0L
                // Where the pinch landed; held still until the set of fingers changes.
                var pinchAt = Offset.Zero
                var pinchIds = emptySet<PointerId>()
                // Twisting only counts once it's clearly on purpose.
                var twist = 0f
                var rawRot: Float? = null
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.count { it.pressed }
                        if (down == 0) break
                        val f = fixNow ?: continue
                        if (down >= 2) {
                            if (!pinched && dragStartedAt != 0L &&
                                event.changes.first().uptimeMillis - dragStartedAt < 250L
                            ) {
                                state.free = freeBefore
                                state.pan = panBefore
                            }
                            pinched = true
                            state.touching = true
                            val fingers = event.changes.filter { it.pressed }
                            val ids = fingers.mapTo(HashSet()) { it.id }
                            if (ids != pinchIds) {
                                pinchIds = ids
                                pinchAt = fingers.fold(Offset.Zero) { sum, c -> sum + c.position } / fingers.size.toFloat()
                            }
                            val old = state.manualZoom ?: autoNow
                            val new = (old + log2(event.calculateZoom().toDouble())).coerceIn(2.0, 19.0)

                            val step = event.calculateRotation()
                            twist += step
                            if (rawRot == null && abs(twist) > 10f) rawRot = state.rotationDeg
                            var turn = 0f
                            rawRot?.let {
                                val raw = normalizeHeadingDeg(it + step)
                                rawRot = raw
                                // Gentle magnetic snap within 2° of North-up when twisting back.
                                val next = if (abs(raw) < 2f) 0f else raw
                                turn = normalizeHeadingDeg(next - state.rotationDeg)
                                state.rotationDeg = next
                            }

                            // Dragged away: the spot the pinch landed on stays put. Finger movement is
                            // ignored, so the map can't slide. Following: everything turns about the rider.
                            if (state.free != null) {
                                val q = pinchAt - Offset(size.width / 2f, size.height * 0.40f)
                                state.pan = q + rotateOffset((state.pan - q) * 2.0.pow(new - old).toFloat(), turn)
                            }
                            state.manualZoom = new
                        } else if (!pinched) {
                            // After a pinch, lift both fingers before dragging. The next touch drags at once.
                            val now = event.changes.first().uptimeMillis
                            val move = event.calculatePan()
                            dragged += move
                            if (!dragging && dragged.getDistance() > viewConfiguration.touchSlop) {
                                dragging = true
                                if (dragStartedAt == 0L) dragStartedAt = now
                            }
                            if (dragging) {
                                state.touching = true
                                if (state.free == null) state.free = f
                                state.pan += move
                            }
                        }
                    }
                } finally {
                    state.touching = false
                    if (pinched) AppLog.d("Map", "pinch end free=${state.free != null} pan=${state.pan.x.toInt()},${state.pan.y.toInt()} " +
                        "zoom=${state.manualZoom} rot=${state.rotationDeg}")
                }
            }
        }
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
