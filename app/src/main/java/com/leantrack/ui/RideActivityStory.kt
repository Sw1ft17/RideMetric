package com.leantrack.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.leantrack.ride.Ride
import com.leantrack.ride.RidePoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Share card layout matching the mockup carousel. */
enum class StoryLayout {
    /** Gradient route dominant, 4 compact stats along the bottom. */
    ROUTE,
    /** Dark map-style panel with 6-stat grid. */
    MAP,
    /** Big hero metric (max lean) + route + secondary row. */
    HERO_LEAN,
    /** Top speed hero above the route. */
    TOP_SPEED
}

enum class RouteColorMode {
    GRADIENT,   // speed-based blue→red
    WHITE,
    BLACK,
    ORANGE
}

data class StoryOptions(
    val layout: StoryLayout = StoryLayout.ROUTE,
    val colorMode: RouteColorMode = RouteColorMode.ORANGE,
    val transparent: Boolean = true,
    val shadow: Boolean = true,
    val background: Bitmap? = null,
    val showMaxLean: Boolean = true
)

private const val W = 1080
private const val H = 1920

/** High-res 9:16 story card. Transparent by default for Instagram Stories. */
fun createRideActivityStory(ride: Ride, options: StoryOptions = StoryOptions()): Bitmap {
    val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)

    // Background
    if (options.background != null) {
        drawScaledBackground(c, options.background)
        drawVignette(c)
    } else if (!options.transparent) {
        c.drawColor(android.graphics.Color.rgb(10, 10, 12))
    }
    // else fully transparent

    when (options.layout) {
        StoryLayout.ROUTE -> drawRouteLayout(c, ride, options)
        StoryLayout.MAP -> drawMapLayout(c, ride, options)
        StoryLayout.HERO_LEAN -> drawHeroLeanLayout(c, ride, options)
        StoryLayout.TOP_SPEED -> drawTopSpeedLayout(c, ride, options)
    }
    return bmp
}

// ── Layouts ──────────────────────────────────────────────────────────────────

private fun drawRouteLayout(c: Canvas, ride: Ride, opt: StoryOptions) {
    val s = ride.summary
    // Large centered route
    drawGradientRoute(c, ride.points, RectF(80f, 220f, 1000f, 1280f), opt, stroke = 16f)

    drawStatRow(c, listOfNotNull(
        "DISTANCE" to km(s.distanceM),
        "TOP SPEED" to "${s.topKmh.toInt()} km/h",
        if (opt.showMaxLean) "MAX LEAN" to "${max(s.maxLeftDeg, s.maxRightDeg).toInt()}°" else null,
        "DURATION" to formatClock(s.durationMs)
    ), 1480f)
    drawBrand(c, 1720f)
}

private fun drawMapLayout(c: Canvas, ride: Ride, opt: StoryOptions) {
    val s = ride.summary
    val card = RectF(72f, 180f, 1008f, 1680f)

    // Dark panel (map-like)
    val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(if (opt.transparent) 200 else 255, 22, 24, 28)
    }
    c.drawRoundRect(card, 36f, 36f, panel)

    // Subtle grid / contour feel
    val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(28, 255, 255, 255)
        strokeWidth = 1.5f
        style = Paint.Style.STROKE
    }
    for (i in 1..8) {
        val y = card.top + i * (card.height() * 0.45f / 9f)
        c.drawLine(card.left + 24f, y, card.right - 24f, y, grid)
    }

    // Route in upper portion of card
    drawGradientRoute(c, ride.points, RectF(120f, 220f, 960f, 980f), opt, stroke = 14f)

    // Stats grid
    val stats = listOfNotNull(
        "DISTANCE" to String.format(Locale.US, "%.1f km", s.distanceM / 1000f),
        "DURATION" to formatClock(s.durationMs),
        "AVG SPEED" to "${s.avgKmh.toInt()} km/h",
        "TOP SPEED" to "${s.topKmh.toInt()} km/h",
        if (opt.showMaxLean) "MAX LEAN" to "${max(s.maxLeftDeg, s.maxRightDeg).toInt()}°" else null,
        if (opt.showMaxLean) "L / R" to "${s.maxLeftDeg.toInt()}° / ${s.maxRightDeg.toInt()}°" else null
    )
    val col = 2
    val cellW = (card.width() - 80f) / col
    val baseY = 1080f
    stats.forEachIndexed { i, (label, value) ->
        val cx = card.left + 48f + (i % col) * cellW
        val cy = baseY + (i / col) * 120f
        c.drawText(label, cx, cy, paint(0xFF8A9098.toInt(), 22f, true))
        c.drawText(value, cx, cy + 48f, paint(android.graphics.Color.WHITE, 38f, true))
    }

    // Footer
    c.drawText("LEANTRACK", card.left + 48f, 1600f, paint(0xFFB0B4BC.toInt(), 26f, true))
    val date = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(s.id)).uppercase(Locale.US)
    c.drawText(date, card.right - 48f, 1600f, paint(0xFF8A9098.toInt(), 24f).apply {
        textAlign = Paint.Align.RIGHT
    })
}

private fun drawHeroLeanLayout(c: Canvas, ride: Ride, opt: StoryOptions) {
    val s = ride.summary
    val maxLean = max(s.maxLeftDeg, s.maxRightDeg).toInt()

    // With max lean hidden, distance takes the hero spot.
    c.drawText(if (opt.showMaxLean) "MAX LEAN" else "DISTANCE", 80f, 420f, paint(0xFF9AA0A8.toInt(), 28f, true))
    val hero = if (opt.showMaxLean) "${maxLean}°" else String.format(Locale.US, "%.1f", s.distanceM / 1000f)
    c.drawText(hero, 80f, 600f, paint(android.graphics.Color.WHITE, if (opt.showMaxLean) 160f else 130f, true))
    if (!opt.showMaxLean) c.drawText("km", 80f, 660f, paint(0xFF9AA0A8.toInt(), 40f, true))

    drawGradientRoute(c, ride.points, RectF(480f, 200f, 1020f, 1100f), opt, stroke = 14f)

    val stats = if (opt.showMaxLean) listOf(
        "L / R" to "${s.maxLeftDeg.toInt()}° / ${s.maxRightDeg.toInt()}°",
        "TOP SPEED" to "${s.topKmh.toInt()} km/h",
        "DISTANCE" to km(s.distanceM),
        "DURATION" to formatClock(s.durationMs)
    ) else listOf(
        "TOP SPEED" to "${s.topKmh.toInt()} km/h",
        "AVG SPEED" to "${s.avgKmh.toInt()} km/h",
        "DURATION" to formatClock(s.durationMs)
    )
    drawStatRow(c, stats, 1320f)
    c.drawText("LEANTRACK", 80f, 1680f, paint(0xFFB0B4BC.toInt(), 28f, true))
}

private fun drawTopSpeedLayout(c: Canvas, ride: Ride, opt: StoryOptions) {
    val s = ride.summary
    c.drawText("TOP SPEED", W / 2f, 220f, centered(0xFFFF5514.toInt(), 34f, true))
    c.drawText("${s.topKmh.toInt()}", W / 2f, 470f, centered(android.graphics.Color.WHITE, 260f, true))
    c.drawText("km/h", W / 2f, 540f, centered(0xFF9AA0A8.toInt(), 44f, true))

    drawGradientRoute(c, ride.points, RectF(80f, 600f, 1000f, 1360f), opt, stroke = 14f)

    drawStatRow(c, listOfNotNull(
        "DISTANCE" to km(s.distanceM),
        "DURATION" to formatClock(s.durationMs),
        "AVG SPEED" to "${s.avgKmh.toInt()} km/h",
        if (opt.showMaxLean) "MAX LEAN" to "${max(s.maxLeftDeg, s.maxRightDeg).toInt()}°" else null
    ), 1500f)
    drawBrand(c, 1720f)
}

private fun km(m: Float) = String.format(Locale.US, "%.1f km", m / 1000f)

private fun centered(color: Int, size: Float, bold: Boolean = false) =
    paint(color, size, bold).apply { textAlign = Paint.Align.CENTER }

private fun drawBrand(c: Canvas, y: Float) =
    c.drawText("LEANTRACK", W / 2f, y, centered(0xFFB0B4BC.toInt(), 28f, true))

/** Evenly spaced, centered columns, so hiding a stat leaves no gap. */
private fun drawStatRow(c: Canvas, stats: List<Pair<String, String>>, y: Float) {
    val colW = 960f / stats.size
    stats.forEachIndexed { i, (label, value) ->
        val x = 60f + colW * (i + 0.5f)
        c.drawText(label, x, y, centered(0xFF9AA0A8.toInt(), 22f, true))
        c.drawText(value, x, y + 75f, centered(android.graphics.Color.WHITE, 36f, true))
    }
}

/**
 * Puts each marker label where it covers neither the route, the other marker nor the
 * other label. If a route is too dense for that, a legend below the map is used.
 */
private fun drawBlipLabels(
    c: Canvas, route: List<Pair<Float, Float>>, rect: RectF, stroke: Float
) {
    val text = centered(android.graphics.Color.WHITE, 26f, true)
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(225, 18, 18, 22) }
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(170, 255, 255, 255); strokeWidth = 2f
    }
    // Sample along each segment so sparse GPS points can't slip under a label.
    val samples = route.zipWithNext().flatMap { (a, b) ->
        val n = (max(kotlin.math.abs(b.first - a.first), kotlin.math.abs(b.second - a.second)) / 8f).toInt() + 1
        (0..n).map { k ->
            a.first + (b.first - a.first) * k / n to a.second + (b.second - a.second) * k / n
        }
    }
    val marks = listOf("Starting blip" to route.first(), "Finish blip" to route.last())
    val used = mutableListOf<RectF>()
    val placed = marks.map { (label, at) ->
        val w = text.measureText(label) + 32f
        val h = 48f
        val spot = listOf(48f, 80f, 130f).asSequence().flatMap { d ->
            listOf(0 to -1, 0 to 1, 1 to 0, -1 to 0, 1 to -1, -1 to -1, 1 to 1, -1 to 1)
                .asSequence().map { (dx, dy) ->
                    val cx = at.first + dx * (d + w / 2f)
                    val cy = at.second + dy * (d + h / 2f)
                    RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
                }
        }.firstOrNull { r ->
            val grown = RectF(r).apply { inset(-stroke, -stroke) }
            rect.contains(r) && used.none { RectF.intersects(it, r) } &&
                samples.none { grown.contains(it.first, it.second) } &&
                marks.none { grown.contains(it.second.first, it.second.second) }
        }
        spot?.let { used.add(it) }
        spot
    }
    if (placed.all { it != null }) {
        placed.forEachIndexed { i, r ->
            val (label, at) = marks[i]
            val box = r!!
            val tx = at.first.coerceIn(box.left, box.right)
            val ty = at.second.coerceIn(box.top, box.bottom)
            val len = kotlin.math.hypot(tx - at.first, ty - at.second)
            if (len > 24f) c.drawLine(
                at.first + (tx - at.first) * 22f / len, at.second + (ty - at.second) * 22f / len, tx, ty, line
            )
            c.drawRoundRect(box, 24f, 24f, bg)
            c.drawText(label, box.centerX(), box.centerY() + 9f, text)
        }
    } else {
        // Legend keys match the markers: filled = start, ringed white = finish.
        val y = rect.bottom + 36f
        listOf(rect.centerX() - 130f, rect.centerX() + 130f).forEachIndexed { i, cx ->
            c.drawRoundRect(RectF(cx - 118f, y - 26f, cx + 118f, y + 26f), 26f, 26f, bg)
            c.drawCircle(cx - 92f, y, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (i == 0) 0xFFFF5514.toInt() else android.graphics.Color.WHITE
            })
            c.drawText(marks[i].first, cx + 14f, y + 9f, text)
        }
    }
}

// ── Route drawing ────────────────────────────────────────────────────────────

private fun drawGradientRoute(
    c: Canvas,
    points: List<RidePoint>,
    rect: RectF,
    opt: StoryOptions,
    stroke: Float
) {
    if (points.isEmpty()) return

    val lat0 = points.map { it.lat }.average()
    val kx = cos(Math.toRadians(lat0)) * 111320.0
    val xs = points.map { (it.lon - points.first().lon) * kx }
    val ys = points.map { -(it.lat - points.first().lat) * 110540.0 }
    val minX = xs.minOrNull() ?: 0.0
    val maxX = xs.maxOrNull() ?: 1.0
    val minY = ys.minOrNull() ?: 0.0
    val maxY = ys.maxOrNull() ?: 1.0
    val sx = max(maxX - minX, 20.0)
    val sy = max(maxY - minY, 20.0)
    val pad = 100.0
    val scale = min((rect.width() - pad) / sx, (rect.height() - pad) / sy)
    val ox = rect.left + (rect.width() - sx * scale) / 2.0 - minX * scale
    val oy = rect.top + (rect.height() - sy * scale) / 2.0 - minY * scale

    fun pt(i: Int): Pair<Float, Float> {
        val x = (xs[i] * scale + ox).toFloat()
        val y = (ys[i] * scale + oy).toFloat()
        return x to y
    }

    val speeds = points.map { it.kmh }
    val minSpd = speeds.minOrNull() ?: 0f
    val maxSpd = max(speeds.maxOrNull() ?: 1f, minSpd + 1f)

    // Shadow pass
    if (opt.shadow) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke + 6f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = android.graphics.Color.argb(90, 0, 0, 0)
            setShadowLayer(24f, 0f, 8f, android.graphics.Color.argb(120, 0, 0, 0))
        }
        val path = Path()
        points.indices.forEach { i ->
            val (x, y) = pt(i)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, shadowPaint)
    }

    // Colored segments
    for (i in 0 until points.lastIndex) {
        val (x0, y0) = pt(i)
        val (x1, y1) = pt(i + 1)
        val color = when (opt.colorMode) {
            RouteColorMode.WHITE -> android.graphics.Color.WHITE
            RouteColorMode.BLACK -> android.graphics.Color.rgb(30, 30, 32)
            RouteColorMode.ORANGE -> android.graphics.Color.rgb(255, 85, 20)
            RouteColorMode.GRADIENT -> speedColor((speeds[i] + speeds[i + 1]) / 2f, minSpd, maxSpd)
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }
        c.drawLine(x0, y0, x1, y1, p)
    }

    // Start / end dots
    val (sx0, sy0) = pt(0)
    val (ex, ey) = pt(points.lastIndex)
    val startColor = when (opt.colorMode) {
        RouteColorMode.GRADIENT -> speedColor(speeds.first(), minSpd, maxSpd)
        RouteColorMode.WHITE -> android.graphics.Color.WHITE
        RouteColorMode.BLACK -> android.graphics.Color.rgb(80, 80, 90)
        RouteColorMode.ORANGE -> android.graphics.Color.rgb(255, 85, 20)
    }
    val endColor = when (opt.colorMode) {
        RouteColorMode.GRADIENT -> speedColor(speeds.last(), minSpd, maxSpd)
        else -> startColor
    }
    c.drawCircle(sx0, sy0, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = startColor })
    c.drawCircle(sx0, sy0, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; color = android.graphics.Color.WHITE
    })
    c.drawCircle(ex, ey, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
    c.drawCircle(ex, ey, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 6f; color = endColor
    })
    drawBlipLabels(c, points.indices.map { pt(it) }, rect, stroke)
}

/** Blue (slow) → cyan → yellow → orange → red (fast). */
private fun speedColor(kmh: Float, min: Float, max: Float): Int {
    val t = ((kmh - min) / (max - min)).coerceIn(0f, 1f)
    val stops = listOf(
        0.00f to android.graphics.Color.rgb(56, 189, 248),   // sky
        0.25f to android.graphics.Color.rgb(34, 211, 238),   // cyan
        0.50f to android.graphics.Color.rgb(250, 204, 21),   // yellow
        0.75f to android.graphics.Color.rgb(251, 146, 60),   // orange
        1.00f to android.graphics.Color.rgb(239, 68, 68)     // red
    )
    for (i in 0 until stops.lastIndex) {
        val (t0, c0) = stops[i]
        val (t1, c1) = stops[i + 1]
        if (t <= t1) {
            val u = if (t1 > t0) (t - t0) / (t1 - t0) else 0f
            return lerpColor(c0, c1, u)
        }
    }
    return stops.last().second
}

private fun lerpColor(a: Int, b: Int, t: Float): Int {
    val ar = android.graphics.Color.red(a)
    val ag = android.graphics.Color.green(a)
    val ab = android.graphics.Color.blue(a)
    val br = android.graphics.Color.red(b)
    val bg = android.graphics.Color.green(b)
    val bb = android.graphics.Color.blue(b)
    return android.graphics.Color.rgb(
        (ar + (br - ar) * t).toInt(),
        (ag + (bg - ag) * t).toInt(),
        (ab + (bb - ab) * t).toInt()
    )
}

// ── Helpers ──────────────────────────────────────────────────────────────────

private fun paint(color: Int, size: Float, bold: Boolean = false) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = if (bold)
            android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
        else
            android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    }

private fun drawScaledBackground(c: Canvas, bg: Bitmap) {
    val srcW = bg.width.toFloat()
    val srcH = bg.height.toFloat()
    val scale = max(W / srcW, H / srcH)
    val sw = srcW * scale
    val sh = srcH * scale
    val left = (W - sw) / 2f
    val top = (H - sh) / 2f
    c.drawBitmap(bg, null, RectF(left, top, left + sw, top + sh), null)
}

private fun drawVignette(c: Canvas) {
    val p = Paint().apply {
        shader = RadialGradient(
            W / 2f, H / 2f, H * 0.7f,
            intArrayOf(0x00000000, 0xAA000000.toInt()),
            floatArrayOf(0.4f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
}

fun saveRideActivityStory(context: Context, ride: Ride, options: StoryOptions): Uri? {
    val bitmap = createRideActivityStory(ride, options)
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "LeanTrack_RideActivity_${ride.summary.id}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LeanTrack")
        }
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: return null
    context.contentResolver.openOutputStream(uri)?.use {
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
    }
    bitmap.recycle()
    return uri
}

fun shareRideActivityStory(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share Ride Activity"))
}

/** Copy PNG to clipboard (Android 13+ uses system visual clipboard). */
fun copyRideActivityToClipboard(context: Context, ride: Ride, options: StoryOptions): Boolean {
    val bitmap = createRideActivityStory(ride, options)
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "LeanTrack_clipboard_${ride.summary.id}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LeanTrack")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        context.contentResolver.openOutputStream(uri)?.use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
        val clip = android.content.ClipData.newUri(context.contentResolver, "LeanTrack Ride", uri)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(clip)
        true
    } catch (_: Exception) {
        false
    } finally {
        bitmap.recycle()
    }
}
