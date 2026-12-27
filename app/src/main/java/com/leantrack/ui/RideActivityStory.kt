package com.leantrack.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.leantrack.ui.theme.LeanTrackColors
import androidx.compose.ui.graphics.toArgb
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
    val shadow: Boolean = false,
    val background: Bitmap? = null,
    val showMaxLean: Boolean = true,
    val rider: Rider? = null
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
    options.rider?.takeIf { it.isSet }?.let { drawRider(c, it) }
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
    c.drawText("RIDEMETRIC", card.left + 48f, 1600f, paint(0xFFB0B4BC.toInt(), 26f, true))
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
    c.drawText("RIDEMETRIC", 80f, 1680f, paint(0xFFB0B4BC.toInt(), 28f, true))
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
    c.drawText("RIDEMETRIC", W / 2f, y, centered(0xFFB0B4BC.toInt(), 28f, true))

/** Evenly spaced, centered columns, so hiding a stat leaves no gap. */
private fun drawStatRow(c: Canvas, stats: List<Pair<String, String>>, y: Float) {
    val colW = 960f / stats.size
    stats.forEachIndexed { i, (label, value) ->
        val x = 60f + colW * (i + 0.5f)
        c.drawText(label, x, y, centered(0xFF9AA0A8.toInt(), 22f, true))
        c.drawText(value, x, y + 75f, centered(android.graphics.Color.WHITE, 36f, true))
    }
}

/** Photo (or initial), and name, centred above every layout. */
private fun drawRider(c: Canvas, rider: Rider) {
    val name = paint(android.graphics.Color.WHITE, 34f, true)
    val title = rider.name.ifBlank { "Rider" }
    val textW = name.measureText(title)
    val r = 48f
    val cx = (W - (r * 2 + 24f + textW)) / 2f + r
    val cy = 110f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = rider.accent }
    c.drawCircle(cx, cy, r, fill)
    val photo = rider.photo
    if (photo != null) {
        c.save()
        c.clipPath(Path().apply { addCircle(cx, cy, r - 5f, Path.Direction.CW) })
        c.drawBitmap(photo, null, RectF(cx - r, cy - r, cx + r, cy + r), Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
    } else {
        c.drawText(title.take(1).uppercase(Locale.getDefault()), cx, cy + 15f,
            centered(android.graphics.Color.rgb(14, 14, 18), 42f, true))
    }
    val x = cx + r + 24f
    c.drawText(title, x, cy + 12f, name)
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
            RouteColorMode.GRADIENT -> speedColor(points[i + 1].kmh)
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

    // Start / finish icon badges
    var (ax, ay) = pt(0)
    var (bx, by) = pt(points.lastIndex)
    // Loop rides start and end at about the same spot: sit the badges side by side.
    if (kotlin.math.hypot(bx - ax, by - ay) < BADGE_R * 2f + 6f) {
        val mx = (ax + bx) / 2f
        val my = (ay + by) / 2f
        ax = mx - BADGE_R - 4f; bx = mx + BADGE_R + 4f
        ay = my; by = my
    }
    drawBlip(c, ax, ay, finish = false)
    drawBlip(c, bx, by, finish = true)
}

private const val BADGE_R = 30f

/** The story's start and finish badges on a Compose canvas, side by side when a loop would stack them. */
internal fun DrawScope.drawEndBadges(start: Offset, end: Offset, radius: Float) {
    var a = start
    var b = end
    if ((b - a).getDistance() < radius * 2.2f) {
        val mid = (a + b) / 2f
        a = mid - Offset(radius * 1.15f, 0f)
        b = mid + Offset(radius * 1.15f, 0f)
    }
    val k = radius / BADGE_R
    drawIntoCanvas { canvas ->
        val c = canvas.nativeCanvas
        for ((at, finish) in listOf(a to false, b to true)) {
            c.save()
            c.translate(at.x, at.y)
            c.scale(k, k)
            drawBlip(c, 0f, 0f, finish)
            c.restore()
        }
    }
}

/** Dark badge with a rim, matching the peak markers on the ride map: play = start, checkered flag = finish. */
private fun drawBlip(c: Canvas, x: Float, y: Float, finish: Boolean) {
    val orange = android.graphics.Color.rgb(255, 85, 20)
    val white = android.graphics.Color.WHITE
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(14, 14, 18) }
    c.drawCircle(x, y, BADGE_R, fill)
    fill.style = Paint.Style.STROKE
    fill.strokeWidth = 5f
    fill.color = if (finish) white else orange
    c.drawCircle(x, y, BADGE_R, fill)

    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white }
    if (!finish) {
        val play = Path().apply {
            moveTo(x - 8f, y - 13f); lineTo(x + 14f, y); lineTo(x - 8f, y + 13f); close()
        }
        c.drawPath(play, ink)
    } else {
        // Pole, then a 4 x 3 checkered flag.
        ink.strokeWidth = 3.5f
        ink.strokeCap = Paint.Cap.ROUND
        c.drawLine(x - 12f, y - 15f, x - 12f, y + 17f, ink)
        val cell = 6.5f
        for (col in 0..3) for (row in 0..2) {
            ink.color = if ((col + row) % 2 == 0) white else orange
            val left = x - 10f + col * cell
            val top = y - 14f + row * cell
            c.drawRect(left, top, left + cell, top + cell, ink)
        }
    }
}

/** Same fixed bands and colors as the ride map legend. */
private fun speedColor(kmh: Float): Int = when {
    kmh <= 60f -> LeanTrackColors.TelemetryCyan
    kmh <= 90f -> LeanTrackColors.HeatGreen
    kmh <= 120f -> LeanTrackColors.SignalAmber
    kmh <= 150f -> LeanTrackColors.HeatOrange
    else -> LeanTrackColors.HeatRed
}.toArgb()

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
        put(MediaStore.Images.Media.DISPLAY_NAME, "RideMetric_RideActivity_${ride.summary.id}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RideMetric")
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

/** Hands the image straight to Instagram; falls back to the share sheet when it isn't installed. */
fun shareToInstagram(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        setPackage("com.instagram.android")
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(send)
    } catch (e: android.content.ActivityNotFoundException) {
        shareRideActivityStory(context, uri)
    }
}

/** Copy PNG to clipboard (Android 13+ uses system visual clipboard). */
fun copyRideActivityToClipboard(context: Context, ride: Ride, options: StoryOptions): Boolean {
    val bitmap = createRideActivityStory(ride, options)
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "RideMetric_clipboard_${ride.summary.id}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RideMetric")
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
        val clip = android.content.ClipData.newUri(context.contentResolver, "RideMetric Ride", uri)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(clip)
        true
    } catch (_: Exception) {
        false
    } finally {
        bitmap.recycle()
    }
}
