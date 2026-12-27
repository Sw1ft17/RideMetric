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
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.leantrack.ride.Ride
import com.leantrack.ui.theme.LeanTrackColors
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private const val W = 1080
private const val H = 1920
private const val FPS = 30

/** Renders the replay frame by frame into a vertical MP4 with Android's own encoder. */
internal class VideoJob {
    @Volatile var cancelled = false

    fun start(ctx: Context, ride: Ride, seconds: Int, density: Float, bySpeed: Boolean, gauge: Boolean, onProgress: (Float) -> Unit, onDone: (Uri?, String) -> Unit) {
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
                        encode(ctx, ride, seconds, density, bySpeed, gauge, MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) { p -> main.post { onProgress(p) } }
                    }
                    if (!cancelled) ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                } else {
                    file = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "RideMetric_${ride.summary.id}_${seconds}s.mp4")
                    encode(ctx, ride, seconds, density, bySpeed, gauge, MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) { p -> main.post { onProgress(p) } }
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

    private fun encode(ctx: Context, ride: Ride, seconds: Int, density: Float, bySpeed: Boolean, gauge: Boolean, muxer: MediaMuxer, onProgress: (Float) -> Unit) {
        var codec: MediaCodec? = null
        var surface: Surface? = null
        var track = -1
        var written = 0L
        val info = MediaCodec.BufferInfo()
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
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
                            info.presentationTimeUs = written++ * 1_000_000L / FPS
                            muxer.writeSampleData(track, enc.getOutputBuffer(i)!!, info)
                        }
                        enc.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    } else if (!toEnd || ++idle > 300) return
                }
            }

            val total = ride.points.last().tMs.toFloat().coerceAtLeast(1f)
            val window = total / seconds * 1.2f
            val marks = highlights(ride)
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
            val frames = seconds * FPS
            for (n in 0 until frames) {
                if (cancelled) return
                val began = SystemClock.elapsedRealtime()
                val t = total * n / (frames - 1)
                waitForTiles(ctx, replayCamera(ride, t, total, window, W.toFloat(), H.toFloat()).tiles(), missing)
                val canvas = input.lockHardwareCanvas()
                try {
                    scope.draw(Density(density), LayoutDirection.Ltr, Canvas(canvas), Size(W.toFloat(), H.toFloat())) {
                        drawReplayMap(ctx, ride, t, total, window, marks, bySpeed, animateTiles = false)
                        val now = momentAt(ride, t)
                        drawHud(now.kmh, now.lean, km[now.index], topKmh, bySpeed, gauge)
                        marks.lastOrNull { t - ride.points[it.index].tMs in 0f..window * 2f }?.let {
                            drawRoundRect(LeanTrackColors.ApexOrangeRed, Offset(290f, 90f), Size(500f, 190f), androidx.compose.ui.geometry.CornerRadius(44f))
                            drawLabel(it.title, Offset(W / 2f, 150f), 34f, LeanTrackColors.CrispWhite)
                            drawLabel(it.value, Offset(W / 2f, 245f), 82f, LeanTrackColors.CrispWhite)
                        }
                    }
                } finally {
                    input.unlockCanvasAndPost(canvas)
                }
                drain(false)
                if (n % 10 == 0) onProgress(n.toFloat() / frames)
                // Feed the encoder at about real speed so its bitrate stays right.
                SystemClock.sleep((1000L / FPS - (SystemClock.elapsedRealtime() - began)).coerceAtLeast(0L))
            }
            enc.signalEndOfInputStream()
            drain(true)
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            codec?.release()
            surface?.release()
            try { if (track >= 0) muxer.stop() } finally { muxer.release() }
        }
    }

    /** Holds a frame until its map tiles are in. A tile that never comes is only waited for once. */
    private fun waitForTiles(ctx: Context, tiles: List<Tile>, missing: MutableSet<String>) {
        val began = SystemClock.elapsedRealtime()
        while (!cancelled) {
            val need = tiles.filter { TileCache.peek(it.z, it.x, it.y) == null && "${it.z}/${it.x}/${it.y}" !in missing }
            if (need.isEmpty()) return
            if (SystemClock.elapsedRealtime() - began > 4000L) {
                need.forEach { missing.add("${it.z}/${it.x}/${it.y}") }
                return
            }
            TileCache.wanted = tiles.mapTo(HashSet()) { "${it.z}/${it.x}/${it.y}" }
            need.forEach { TileCache.get(ctx, it) }
            SystemClock.sleep(40)
        }
    }

    private fun DrawScope.drawHud(kmh: Float, lean: Float, km: Float, topKmh: Float, bySpeed: Boolean, gauge: Boolean) {
        drawRect(LeanTrackColors.ScreenBackground.copy(alpha = 0.92f), Offset(0f, 1520f), Size(W.toFloat(), 400f))
        val speed = "${kmh.roundToInt()}" to "KM/H"
        val angle = "${abs(lean).roundToInt()}°" to if (lean < -0.5f) "LEAN L" else if (lean > 0.5f) "LEAN R" else "LEAN"
        fun figure(x: Float, f: Pair<String, String>) {
            drawLabel(f.first, Offset(x, 1750f), 96f, LeanTrackColors.CrispWhite)
            drawLabel(f.second, Offset(x, 1810f), 32f, LeanTrackColors.UnitLabel)
        }
        figure(165f, if (bySpeed) angle else speed)
        figure(915f, "%.1f".format(km) to "KM")
        if (!gauge) figure(W / 2f, if (bySpeed) speed else angle)
        else if (bySpeed) drawSpeedGauge(Offset(290f, 1540f), Size(500f, 290f), kmh, topKmh)
        else drawLeanGauge(Offset(290f, 1540f), Size(500f, 290f), lean)
        drawLabel("RideMetric", Offset(W / 2f, 1885f), 34f, LeanTrackColors.ApexOrangeRed)
        drawLabel(MapAttribution, Offset(W / 2f, 1505f), 22f, LeanTrackColors.UnitLabel)
    }
}
