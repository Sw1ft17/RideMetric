package com.leantrack.ui

import android.os.SystemClock
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.leantrack.ride.RidePoint
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.*

/** Turns the light OpenStreetMap tiles dark: inverts lightness but keeps hues (water stays blue-ish, parks green-ish). */
private val DarkTiles = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.574f, -1.430f, -0.144f, 0f, 255f,
            -0.426f, -0.430f, -0.144f, 0f, 255f,
            -0.426f, -1.430f, 0.856f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

/** Subtle cool graphite grade for CARTO's stock dark tiles. */
private val LeanTrackCartoTone = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.92f, 0.04f, 0.02f, 0f, 0f,
            0.03f, 0.91f, 0.06f, 0f, 0f,
            0.02f, 0.08f, 0.94f, 0f, 3f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

private val cartoKey: String = com.leantrack.BuildConfig.CARTO_KEY
private val stadiaKey: String = com.leantrack.BuildConfig.STADIA_KEY
internal val useStadia = stadiaKey.isNotBlank()
private val useCarto = cartoKey.isNotBlank()

/** Stadia brightness (first) to the usual map's colour: water, dark highway, land, roads, labels. */
private val SavedRamp: IntArray = run {
    val land = 0x0E0D12
    val road = 0x404659
    val water = 0x15161C
    val stops = listOf(0 to water, 34 to water, 41 to road, 44 to road, 49 to land, 53 to land,
        59 to road, 95 to road, 160 to 0x969CAC, 255 to 0xAFB4C0)
    IntArray(256) { l ->
        val hi = stops.indexOfFirst { it.first >= l }.coerceAtLeast(1)
        val (x0, c0) = stops[hi - 1]
        val (x1, c1) = stops[hi]
        val t = (l - x0).toFloat() / (x1 - x0)
        fun mix(shift: Int) = (((c0 shr shift) and 255) * (1 - t) + ((c1 shr shift) and 255) * t).toInt()
        (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }
}

/** Repaints a saved Stadia tile in the usual map's colours. */
private fun recolor(src: android.graphics.Bitmap): android.graphics.Bitmap {
    val w = src.width
    val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    for (i in px.indices) {
        val c = px[i]
        px[i] = SavedRamp[(((c shr 16) and 255) * 77 + ((c shr 8) and 255) * 150 + (c and 255) * 29) shr 8]
    }
    return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
}

/**
 * Takes rivers and streams out of a CARTO dark tile and tints the sea, leaving the streets. Their lines are a steel
 * blue (green well between red and blue), while roads are a violet grey (green close to red).
 */
private fun streetsOnly(src: android.graphics.Bitmap, zoom: Int): android.graphics.Bitmap {
    val w = src.width
    val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    // Paint over them with one fixed land colour (CARTO's own), so neighbouring tiles always match.
    // Picking it per tile gave all-sea and built-up tiles their own shade, which showed as blocks.
    val land = 0xFF0E0E0E.toInt()
    val water = BooleanArray(px.size) { i ->
        val c = px[i]
        val r = (c shr 16) and 255
        val blue = (c and 255) - r
        val green = ((c shr 8) and 255) - r
        blue >= 7 && green * 100 > blue * 39
    }
    // Only water wider than about 100 m counts as sea, so rivers and streams stay hidden.
    val metres = 40_075_016.0 / (w.toDouble() * (1 shl zoom))
    val sea = wideAreas(water, w, h, (50.0 / metres).toInt().coerceIn(3, 48))
    // Before the cool grade; shows on screen as a deep navy.
    val seaColour = 0xFF121F2C.toInt()
    for (i in px.indices) if (water[i]) px[i] = if (sea[i]) seaColour else land
    return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
}

/**
 * The parts of [mask] broad enough to hold a square of [radius] each way. Pixels past the tile edge
 * are ignored, so a coast that carries on into the next tile is not mistaken for a narrow channel.
 */
private fun wideAreas(mask: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
    /** For each pixel: how many set pixels are in the square around it, and that square's area. */
    fun scan(m: BooleanArray, keep: (Int, Int) -> Boolean): BooleanArray {
        val sum = IntArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                if (m[y * w + x]) row++
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
            }
        }
        return BooleanArray(w * h) { i ->
            val x0 = max(i % w - radius, 0)
            val x1 = min(i % w + radius + 1, w)
            val y0 = max(i / w - radius, 0)
            val y1 = min(i / w + radius + 1, h)
            val count = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]
            keep(count, (x1 - x0) * (y1 - y0))
        }
    }
    // Shrink (allowing a few stray pixels, such as labels), then grow back.
    val core = scan(mask) { count, area -> count * 100 >= area * 98 }
    return scan(core) { count, _ -> count > 0 }
}

/** Credit line the tile providers require on the map. */
internal val MapAttribution: String
    get() {
        // Reading the version keeps this in step as tiles arrive.
        TileCache.version.intValue
        return if (TileCache.savedKeys.isNotEmpty()) "© Stadia Maps © OpenMapTiles © OpenStreetMap"
        else if (useCarto) "© OpenStreetMap © CARTO"
        else "© OpenStreetMap contributors"
    }

/** Only for saved areas: Stadia's terms allow keeping these offline. */
internal fun savedTileUrl(t: Tile) =
    "https://tiles.stadiamaps.com/tiles/alidade_smooth_dark/${t.z}/${t.x}/${t.y}.png?api_key=$stadiaKey"

private fun tileUrl(t: Tile) =
    if (useCarto) "https://basemaps.cartocdn.com/rastertiles/dark_all/${t.z}/${t.x}/${t.y}.png?key=$cartoKey"
    else "https://tile.openstreetmap.org/${t.z}/${t.x}/${t.y}.png"

internal fun worldX(lon: Double) = (lon + 180.0) / 360.0

internal fun worldY(lat: Double): Double {
    val s = sin(Math.toRadians(lat.coerceIn(-85.0511, 85.0511)))
    return 0.5 - ln((1 + s) / (1 - s)) / (4 * PI)
}

internal class Tile(val z: Int, val x: Int, val y: Int, val at: Offset, val size: Float)

/** Web Mercator projection fitted to the box, so the route lines up with OpenStreetMap tiles behind it. */
internal class MapProjection(
    points: List<RidePoint>,
    private val width: Float,
    private val height: Float,
    pad: Float,
    zoom: Float = 1f,
    pan: Offset = Offset.Zero
) {
    private val xs = FloatArray(points.size)
    private val ys = FloatArray(points.size)
    private var scale = 0.0
    private var baseScale = 0.0
    private var left = 0.0
    private var top = 0.0

    init {
        val n = points.size
        if (n > 0 && width > 2f * pad && height > 2f * pad) {
            val wx = DoubleArray(n) { worldX(points[it].lon) }
            val wy = DoubleArray(n) { worldY(points[it].lat) }
            val spanX = max(wx.max() - wx.min(), MIN_SPAN)
            val spanY = max(wy.max() - wy.min(), MIN_SPAN)
            baseScale = min((width - 2f * pad) / spanX, (height - 2f * pad) / spanY)
            scale = baseScale * zoom
            left = (wx.max() + wx.min()) / 2 - (width / 2 + pan.x) / scale
            top = (wy.max() + wy.min()) / 2 - (height / 2 + pan.y) / scale
            for (i in 0 until n) {
                xs[i] = ((wx[i] - left) * scale).toFloat()
                ys[i] = ((wy[i] - top) * scale).toFloat()
            }
        }
    }

    fun at(i: Int) = Offset(xs[i], ys[i])

    /** Lowest zoom: out to a thin strip of the whole world. */
    fun minZoom(): Float = if (baseScale <= 0.0) 1f else min(1f, (60.0 / baseScale).toFloat())

    /** Highest zoom that keeps map tiles sensible. */
    fun maxZoom(): Float = if (baseScale <= 0.0) 1f else max(1f, min(64f, (2.5e8 / baseScale).toFloat()))

    fun metersPerPixel(): Double {
        if (scale <= 0.0) return 0.0
        val y = top + height / 2 / scale
        val lat = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
        return 40_075_016.686 * cos(Math.toRadians(lat)) / scale
    }

    fun tiles(): List<Tile> {
        if (scale <= 0.0) return emptyList()
        val z = floor(log2(scale / 192.0)).toInt().coerceIn(0, 18)
        val n = 1 shl z
        val size = (scale / n).toFloat()
        val tx0 = floor(left * n).toInt()
        val tx1 = floor((left + width / scale) * n).toInt()
        val ty0 = max(floor(top * n).toInt(), 0)
        val ty1 = min(floor((top + height / scale) * n).toInt(), n - 1)
        return buildList {
            for (ty in ty0..ty1) for (tx in tx0..tx1) {
                val at = Offset(((tx.toDouble() / n - left) * scale).toFloat(), ((ty.toDouble() / n - top) * scale).toFloat())
                add(Tile(z, ((tx % n) + n) % n, ty, at, size))
            }
        }
    }

    private companion object {
        const val MIN_SPAN = 7.5e-7 // about 30 m
    }
}

/** Loads OpenStreetMap tiles in the background and keeps them on disk, so a ride's map works offline after the first view. */
internal object TileCache {
    private val memory = LruCache<String, ImageBitmap>(320)
    private val pending = HashSet<String>()
    val savedKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** True while downloads are queued or running. */
    val loading: Boolean get() = synchronized(pending) { pending.isNotEmpty() }
    private val pool = Executors.newFixedThreadPool(8)
    private val main = Handler(Looper.getMainLooper())

    /** Bumped when a tile arrives, so drawing code that reads it redraws. */
    val version = mutableIntStateOf(0)

    /** Counts failed tile downloads, so the map can say when it can't load. */
    val failures = mutableIntStateOf(0)

    /** Tiles the latest frame needs. Queued downloads for anything else are skipped. */
    @Volatile
    var wanted: Set<String> = emptySet()

    /** A tile that is already in memory, without starting a download. */
    fun peek(z: Int, x: Int, y: Int): ImageBitmap? = memory.get("$z/$x/$y")

    private val arrivals = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var nudgePending = false

    /** 0 to 1: how far a tile that has just arrived has faded in. */
    fun fade(key: String): Float {
        val t = arrivals[key] ?: return 1f
        return ((SystemClock.elapsedRealtime() - t) / 200f).coerceIn(0f, 1f)
    }

    /** Asks for one more frame, so a fade that is in progress keeps animating. */
    fun nudge() {
        if (nudgePending) return
        nudgePending = true
        main.postDelayed({ nudgePending = false; version.intValue++ }, 16)
    }

    fun get(ctx: Context, t: Tile): ImageBitmap? {
        val key = "${t.z}/${t.x}/${t.y}"
        memory.get(key)?.let { return it }
        // Don't hammer a bad connection: wait before retrying a tile that just failed.
        if (SystemClock.elapsedRealtime() - (failedAt[key] ?: -10_000L) < 5_000L) return null
        synchronized(pending) { if (!pending.add(key)) return null }
        val dir = File(ctx.applicationContext.cacheDir, if (useCarto) "tiles-carto-dark" else "tiles-osm")
        pool.execute {
            try {
                if (key !in wanted) return@execute
                var file = File(dir, "$key.png")
                var saved = false
                if (!file.exists()) try {
                    download(t, file)
                } catch (e: java.io.IOException) {
                    // No connection: use a saved area if one covers this tile.
                    file = (if (useStadia) OfflineMaps.find(ctx, key) else null) ?: throw e
                    saved = true
                }
                val bmp = BitmapFactory.decodeFile(file.path)
                if (bmp == null) {
                    file.delete()
                } else {
                    if (saved) savedKeys.add(key) else savedKeys.remove(key)
                    memory.put(key, (if (saved) recolor(bmp) else if (useCarto) streetsOnly(bmp, t.z) else bmp).asImageBitmap())
                    arrivals[key] = SystemClock.elapsedRealtime()
                    main.post { failures.intValue = 0; version.intValue++ }
                }
            } catch (e: Exception) {
                android.util.Log.w("RideMetric", "tile $key failed: $e")
                failedAt[key] = SystemClock.elapsedRealtime()
                main.post { failures.intValue++ }
            } finally {
                synchronized(pending) { pending.remove(key) }
                main.postDelayed({ if (!loading) version.intValue++ }, 50)
            }
        }
        return null
    }

    /**
     * Saves [tiles] to disk, several at a time, and returns the keys that couldn't be fetched.
     * Gives up once nothing has arrived for 10 seconds, so a dead connection can't stall the caller.
     */
    fun prefetch(ctx: Context, tiles: Collection<Tile>, cancelled: () -> Boolean, onProgress: (Float) -> Unit): Set<String> {
        val dir = File(ctx.applicationContext.cacheDir, if (useCarto) "tiles-carto-dark" else "tiles-osm")
        val need = tiles.associateBy { "${it.z}/${it.x}/${it.y}" }.filterKeys { !File(dir, "$it.png").exists() }
        if (need.isEmpty()) return emptySet()
        val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        failed.addAll(need.keys)
        val done = java.util.concurrent.atomic.AtomicInteger()
        val lastArrival = java.util.concurrent.atomic.AtomicLong(SystemClock.elapsedRealtime())
        val workers = Executors.newFixedThreadPool(8)
        for ((key, tile) in need) workers.execute {
            try {
                download(tile, File(dir, "$key.png"))
                failed.remove(key)
                lastArrival.set(SystemClock.elapsedRealtime())
            } catch (e: Exception) {
                android.util.Log.w("RideMetric", "tile $key failed: $e")
            } finally {
                done.incrementAndGet()
            }
        }
        workers.shutdown()
        while (!workers.awaitTermination(200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            onProgress(done.get().toFloat() / need.size)
            if (cancelled() || SystemClock.elapsedRealtime() - lastArrival.get() > 10_000L) {
                workers.shutdownNow()
                break
            }
        }
        return HashSet(failed)
    }

    fun download(t: Tile, file: File, url: String = tileUrl(t)) {
        file.parentFile?.mkdirs()
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "RideMetric/0.0.3 (com.leantrack; Android; personal ride logger)")
        c.connectTimeout = 8000
        c.readTimeout = 8000
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val tmp = File(file.path + ".tmp")
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(file)
        } catch (e: java.io.IOException) {
            // Only drop the connection on failure; reusing it saves a handshake per tile.
            c.disconnect()
            throw e
        }
    }
}

internal fun DrawScope.drawTiles(ctx: Context, tiles: List<Tile>, animate: Boolean = true) {
    if (TileCache.version.intValue < 0) return
    val keys = HashSet<String>()
    for (t in tiles) {
        keys.add("${t.z}/${t.x}/${t.y}")
        if (t.z >= 2) keys.add("${t.z - 2}/${t.x shr 2}/${t.y shr 2}")
    }
    // Saved areas stop at zoom 16, so ask for that level to stretch when zoomed closer.
    val deep = tiles.filter { it.z > 16 }.map { Tile(16, it.x shr (it.z - 16), it.y shr (it.z - 16), Offset.Zero, 0f) }
        .distinctBy { it.x to it.y }
    if (useStadia) deep.forEach { keys.add("16/${it.x}/${it.y}") }
    TileCache.wanted = keys
    if (useStadia) deep.forEach { TileCache.get(ctx, it) }
    // One coarse tile covers 16 fine ones, so ask for those first: the map shows something almost at once.
    for (t in tiles) {
        if (t.z >= 2 && TileCache.peek(t.z, t.x, t.y) == null) {
            TileCache.get(ctx, Tile(t.z - 2, t.x shr 2, t.y shr 2, Offset.Zero, 0f))
        }
    }
    // CARTO's raster basemap can't be restyled feature-by-feature; apply a restrained cool grade.
    // Keep the existing OSM fallback's dark inversion untouched.
    val online = if (useCarto) LeanTrackCartoTone else DarkTiles
    fun toneFor(key: String) = if (key in TileCache.savedKeys) null else online
    for (t in tiles) {
        val dst = IntOffset(t.at.x.roundToInt(), t.at.y.roundToInt())
        val s = ceil(t.size).toInt() + 1
        val img = TileCache.get(ctx, t)
        val fade = if (img == null) 0f else if (animate) TileCache.fade("${t.z}/${t.x}/${t.y}") else 1f
        if (img != null && fade >= 1f) {
            drawImage(img, dstOffset = dst, dstSize = IntSize(s, s), colorFilter = toneFor("${t.z}/${t.x}/${t.y}"))
            continue
        }
        // Not here yet, or still fading in: stretch a lower-zoom tile we already have, so there are no blank blocks.
        for (up in 1..3) {
            if (t.z - up < 0) break
            val parent = TileCache.peek(t.z - up, t.x shr up, t.y shr up) ?: continue
            val n = 1 shl up
            val sw = parent.width / n
            val sh = parent.height / n
            val sx = (t.x - ((t.x shr up) shl up)) * sw
            val sy = (t.y - ((t.y shr up) shl up)) * sh
            drawImage(parent, srcOffset = IntOffset(sx, sy), srcSize = IntSize(sw, sh), dstOffset = dst, dstSize = IntSize(s, s), colorFilter = toneFor("${t.z - up}/${t.x shr up}/${t.y shr up}"))
            break
        }
        if (img != null) {
            drawImage(img, dstOffset = dst, dstSize = IntSize(s, s), alpha = fade, colorFilter = toneFor("${t.z}/${t.x}/${t.y}"))
            TileCache.nudge()
        }
    }
}

internal fun computeTiles(left: Double, top: Double, width: Float, height: Float, scale: Double): List<Tile> {
    val z = floor(log2(scale / 256.0)).toInt().coerceIn(0, 18)
    val n = 1 shl z
    val size = (scale / n).toFloat()
    val tx0 = floor(left * n).toInt()
    val tx1 = floor((left + width / scale) * n).toInt()
    val ty0 = max(floor(top * n).toInt(), 0)
    val ty1 = min(floor((top + height / scale) * n).toInt(), n - 1)
    return buildList {
        for (ty in ty0..ty1) for (tx in tx0..tx1) {
            val at = Offset(((tx.toDouble() / n - left) * scale).toFloat(), ((ty.toDouble() / n - top) * scale).toFloat())
            add(Tile(z, ((tx % n) + n) % n, ty, at, size))
        }
    }
}

/** Map that stays centred on the rider (a little above the middle), at a street zoom that eases out with speed. */
internal class FollowProjection(
    lat: Double,
    lon: Double,
    val zoom: Double,
    private val width: Float,
    private val height: Float,
    anchorX: Float,
    anchorY: Float
) {
    private val scale = 384.0 * 2.0.pow(zoom)
    private val cx = worldX(lon)
    private val cy = worldY(lat)
    private val ax = anchorX.toDouble()
    private val ay = anchorY.toDouble()

    fun at(lat: Double, lon: Double) =
        Offset(((worldX(lon) - cx) * scale + ax).toFloat(), ((worldY(lat) - cy) * scale + ay).toFloat())

    /** Same as [at], for a point already converted with [worldX] and [worldY]. */
    fun atWorld(x: Double, y: Double) = Offset(((x - cx) * scale + ax).toFloat(), ((y - cy) * scale + ay).toFloat())

    /** Inverse of [at]: the latitude and longitude under a screen point. */
    fun latLonAt(p: Offset): Pair<Double, Double> {
        val x = (p.x - ax) / scale + cx
        val y = (p.y - ay) / scale + cy
        val lat = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(Math.PI * (1.0 - 2.0 * y))))
        return lat to x * 360.0 - 180.0
    }

    fun tiles(): List<Tile> = computeTiles(cx - ax / scale, cy - ay / scale, width, height, scale)
}
