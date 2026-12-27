package com.leantrack.ui

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.leantrack.AppLog
import com.leantrack.Options
import com.leantrack.ride.Ride
import com.leantrack.ui.theme.LeanTrackColors
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private const val W = 1080
private const val H = 1920

/** Renders the replay frame by frame into a vertical MP4 with Android's own encoder. */
internal class VideoJob {
    @Volatile var cancelled = false

    fun start(ctx: Context, ride: Ride, seconds: Int, density: Float, mode: GaugeMode, gauge: Boolean, photo: ImageBitmap?, onProgress: (Float) -> Unit, onDone: (Uri?, String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        Thread {
            var uri: Uri? = null
            var text: String
            try {
                var file: File? = null
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, "RideMetric_${ride.summary.id}_${seconds}s.mp4")
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/RideMetric")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                    uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
                    ctx.contentResolver.openFileDescriptor(uri, "rw")!!.use { fd ->
                        encode(ctx, ride, seconds, density, mode, gauge, photo, MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) { p -> main.post { onProgress(p) } }
                    }
                    if (!cancelled) ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                } else {
                    file = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "RideMetric_${ride.summary.id}_${seconds}s.mp4")
                    encode(ctx, ride, seconds, density, mode, gauge, photo, MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) { p -> main.post { onProgress(p) } }
                }
                text = if (cancelled) "Video cancelled" else if (file == null) "Saved to Movies/RideMetric" else "Saved in the app's Movies folder"
                if (cancelled) { file?.delete(); uri?.let { ctx.contentResolver.delete(it, null, null) }; uri = null }
            } catch (e: Exception) {
                android.util.Log.w("RideMetric", "video export failed: $e")
                uri?.let { ctx.contentResolver.delete(it, null, null) }
                uri = null
                text = "Couldn't make the video"
            }
            val result = uri
            main.post { onDone(result, text) }
        }.start()
    }

    private fun encode(ctx: Context, ride: Ride, seconds: Int, density: Float, mode: GaugeMode, gauge: Boolean, photo: ImageBitmap?, muxer: MediaMuxer, onProgress: (Float) -> Unit) {
        var codec: MediaCodec? = null
        var surface: Surface? = null
        var track = -1
        var written = 0L
        // Read once, so flipping the setting mid-export cannot change the timing.
        val fps = if (Options.highFpsVideo) 60 else 30
        val info = MediaCodec.BufferInfo()
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, if (fps == 60) 18_000_000 else 12_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { codec = it }
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val input = enc.createInputSurface().also { surface = it }
            enc.start()

            fun drain(toEnd: Boolean) {
                var idle = 0
                while (true) {
                    val i = enc.dequeueOutputBuffer(info, if (toEnd) 10_000L else 0L)
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(enc.outputFormat)
                        muxer.start()
                    } else if (i >= 0) {
                        if (info.size > 0 && track >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            // Stamp frames evenly, however long each took to draw.
                            info.presentationTimeUs = written++ * 1_000_000L / fps
                            muxer.writeSampleData(track, enc.getOutputBuffer(i)!!, info)
                        }
                        enc.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    } else if (!toEnd || ++idle > 300) return
                }
            }

            val total = ride.points.last().tMs.toFloat().coerceAtLeast(1f)
            val window = total / seconds * 1.2f
            val marks = highlights(ride).filter { mode != GaugeMode.TIME || it.kind == Peak.SPEED }
            val km = FloatArray(ride.points.size)
            for (i in 1..ride.points.lastIndex) {
                val a = ride.points[i - 1]
                val b = ride.points[i]
                val out = FloatArray(1)
                android.location.Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, out)
                km[i] = km[i - 1] + out[0] / 1000f
            }
            val topKmh = ride.points.maxOf { it.kmh }
            val scope = CanvasDrawScope()
            val missing = HashSet<String>()
            val frames = seconds * fps
            fun timeOf(n: Int) = total * minOf(n, frames - 1) / (frames - 1)
            fun tilesAt(n: Int) = replayCamera(ride, timeOf(n), total, window, W.toFloat(), H.toFloat()).tiles()

            // Fetch every tile the video will show before drawing, so frames don't queue behind the network.
            val began = SystemClock.elapsedRealtime()
            val all = HashMap<String, Tile>()
            for (n in 0 until frames) for (tile in tilesAt(n)) {
                all["${tile.z}/${tile.x}/${tile.y}"] = tile
                if (tile.z >= 2) all["${tile.z - 2}/${tile.x shr 2}/${tile.y shr 2}"] = Tile(tile.z - 2, tile.x shr 2, tile.y shr 2, Offset.Zero, 0f)
            }
            val failed = TileCache.prefetch(ctx, all.values, { cancelled }) { onProgress(it * 0.15f) }
            // With saved areas, a tile that failed online may still load from them.
            if (!useStadia) missing.addAll(failed)
            AppLog.i("Video", "${seconds}s export: ${ride.points.size} points, ${all.size} tiles, ${failed.size} failed, tiles took ${SystemClock.elapsedRealtime() - began} ms")

            var waitMs = 0L
            var drawMs = 0L
            var encodeMs = 0L
            for (n in 0 until frames) {
                if (cancelled) return
                val t = timeOf(n)
                val start = SystemClock.elapsedRealtime()
                // Tiles a few frames ahead are read from disk while this one is drawn.
                waitForTiles(ctx, tilesAt(n), tilesAt(n + fps / 3), missing)
                val ready = SystemClock.elapsedRealtime()
                val canvas = input.lockHardwareCanvas()
                try {
                    scope.draw(Density(density), LayoutDirection.Ltr, Canvas(canvas), Size(W.toFloat(), H.toFloat())) {
                        drawReplayMap(ctx, ride, t, total, window, marks, photo, animateTiles = false)
                        val now = momentAt(ride, t)
                        drawHud(now.kmh, now.lean, km[now.index], topKmh, t, total, mode, gauge)
                    }
                } finally {
                    input.unlockCanvasAndPost(canvas)
                }
                val drawn = SystemClock.elapsedRealtime()
                drain(false)
                waitMs += ready - start
                drawMs += drawn - ready
                encodeMs += SystemClock.elapsedRealtime() - drawn
                if (n % 10 == 0) onProgress(0.15f + 0.85f * n / frames)
                if (n % 150 == 149) AppLog.i("Video", "frame ${n + 1}/$frames: tiles $waitMs ms, draw $drawMs ms, encode $encodeMs ms")
            }
            enc.signalEndOfInputStream()
            drain(true)
            AppLog.i("Video", "${seconds}s export done in ${SystemClock.elapsedRealtime() - began} ms: tiles $waitMs ms, draw $drawMs ms, encode $encodeMs ms")
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            codec?.release()
            surface?.release()
            try { if (track >= 0) muxer.stop() } finally { muxer.release() }
        }
    }

    /** Holds a frame until its map tiles are in. A tile that never comes is only waited for once. */
    private fun waitForTiles(ctx: Context, tiles: List<Tile>, ahead: List<Tile>, missing: MutableSet<String>) {
        fun key(t: Tile) = "${t.z}/${t.x}/${t.y}"
        val wanted = (tiles + ahead).mapTo(HashSet()) { key(it) }
        fun absent(t: Tile) = TileCache.peek(t.z, t.x, t.y) == null && key(t) !in missing
        TileCache.wanted = wanted
        ahead.filter(::absent).forEach { TileCache.get(ctx, it) }
        val began = SystemClock.elapsedRealtime()
        while (!cancelled) {
            val need = tiles.filter(::absent)
            if (need.isEmpty()) return
            if (SystemClock.elapsedRealtime() - began > 1500L) {
                need.forEach { missing.add(key(it)) }
                return
            }
            TileCache.wanted = wanted
            need.forEach { TileCache.get(ctx, it) }
            SystemClock.sleep(4)
        }
    }

    private fun DrawScope.drawHud(kmh: Float, lean: Float, km: Float, topKmh: Float, t: Float, total: Float, mode: GaugeMode, gauge: Boolean) {
        drawRect(LeanTrackColors.ScreenBackground.copy(alpha = 0.92f), Offset(0f, 1520f), Size(W.toFloat(), 400f))
        val speed = "${kmh.roundToInt()}" to "KM/H"
        val angle = "${abs(lean).roundToInt()}°" to if (lean < -0.5f) "LEAN L" else if (lean > 0.5f) "LEAN R" else "LEAN"
        fun figure(x: Float, f: Pair<String, String>) {
            drawLabel(f.first, Offset(x, 1750f), 96f, LeanTrackColors.CrispWhite)
            drawLabel(f.second, Offset(x, 1810f), 32f, LeanTrackColors.UnitLabel)
        }
        figure(165f, if (mode == GaugeMode.SPEED) angle else speed)
        figure(915f, "%.1f".format(km) to "KM")
        val middle = when (mode) {
            GaugeMode.LEAN -> angle
            GaugeMode.SPEED -> speed
            GaugeMode.TIME -> formatClock(t.toLong()) to "TIME"
        }
        val corner = Offset(290f, 1540f)
        val area = Size(500f, 290f)
        if (!gauge) figure(W / 2f, middle)
        else when (mode) {
            GaugeMode.LEAN -> drawLeanGauge(corner, area, lean)
            GaugeMode.SPEED -> drawSpeedGauge(corner, area, kmh, topKmh)
            GaugeMode.TIME -> drawTimeGauge(corner, area, t, total)
        }
        drawLabel("RideMetric", Offset(W / 2f, 1885f), 34f, LeanTrackColors.ApexOrangeRed)
        drawLabel(MapAttribution, Offset(W / 2f, 1505f), 22f, LeanTrackColors.UnitLabel)
    }
}
