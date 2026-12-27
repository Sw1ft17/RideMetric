package com.leantrack.ui

import android.content.Context
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.leantrack.ui.theme.LeanTrackColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*

/** Saved map areas. Stadia allows 100 MB per device, so areas get 80 and the browsing cache 20. */
internal object OfflineMaps {
    const val LIMIT = 80L * 1024 * 1024
    const val TILE_GUESS = 15L * 1024

    class Area(val dir: File, val name: String, val bytes: Long)

    var areas by mutableStateOf(listOf<Area>())
        private set
    var progress by mutableStateOf<Float?>(null)
        private set
    var message by mutableStateOf("")
        private set

    @Volatile private var cancelled = false
    private val main = Handler(Looper.getMainLooper())

    private fun root(ctx: Context) = File(ctx.applicationContext.filesDir, "offline")
    private fun size(dir: File) = dir.walk().filter { it.isFile }.sumOf { it.length() }

    fun find(ctx: Context, key: String): File? =
        root(ctx).listFiles()?.map { File(it, "$key.png") }?.firstOrNull { it.exists() }

    fun refresh(ctx: Context) {
        if (progress != null) return
        areas = root(ctx).listFiles().orEmpty().sortedBy { it.name }.mapNotNull { d ->
            val label = File(d, "name.txt")
            // No label means a download that never finished.
            if (!label.exists()) { d.deleteRecursively(); null } else Area(d, label.readText(), size(d))
        }
    }

    fun delete(ctx: Context, a: Area) {
        a.dir.deleteRecursively()
        refresh(ctx)
    }

    /** Every tile from zoom 8 to 16 that touches the box. */
    fun tilesFor(north: Double, west: Double, south: Double, east: Double): List<Tile> = buildList {
        for (z in 8..16) {
            val n = 1 shl z
            for (x in floor(worldX(west) * n).toInt()..floor(worldX(east) * n).toInt())
                for (y in floor(worldY(north) * n).toInt()..floor(worldY(south) * n).toInt())
                    add(Tile(z, x, y, Offset.Zero, 0f))
        }
    }

    fun cancel() { cancelled = true }

    /** Moving the frame brings the size estimate back. */
    fun clearMessage() { if (progress == null) message = "" }

    fun download(ctx: Context, tiles: List<Tile>, name: String) {
        if (progress != null) return
        val app = ctx.applicationContext
        val used = areas.sumOf { it.bytes }
        val dir = File(root(app), System.currentTimeMillis().toString())
        cancelled = false
        progress = 0f
        message = "Downloading. Keep the app open."
        Thread {
            val pool = Executors.newFixedThreadPool(8)
            var error: String? = null
            var bytes = 0L
            try {
                var done = 0
                for (batch in tiles.chunked(32)) {
                    if (cancelled) { error = "Download cancelled"; break }
                    val files = batch.map { t ->
                        pool.submit<File> {
                            File(dir, "${t.z}/${t.x}/${t.y}.png").also { TileCache.download(t, it, savedTileUrl(t)) }
                        }
                    }
                    bytes += files.sumOf { it.get().length() }
                    if (used + bytes > LIMIT) { error = "Out of offline space. Pick a smaller area."; break }
                    done += batch.size
                    val p = done.toFloat() / tiles.size
                    main.post { progress = p }
                }
                if (error == null) File(dir, "name.txt").writeText(name)
            } catch (e: Exception) {
                android.util.Log.w("RideMetric", "offline download failed: $e")
                error = "Download failed. Check your connection and map key."
            } finally {
                pool.shutdown()
                pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS)
                if (error != null) dir.deleteRecursively()
                main.post {
                    progress = null
                    message = error ?: "Area saved"
                    refresh(app)
                }
            }
        }.start()
    }
}

private fun startPoint(ctx: Context): Pair<Double, Double> {
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val last = try {
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
    } catch (e: SecurityException) { null }
    return if (last != null) last.latitude to last.longitude else 7.07 to 125.61
}

@Composable
internal fun OfflineMapsDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var center by remember { mutableStateOf(startPoint(ctx)) }
    var zoom by remember { mutableDoubleStateOf(11.0) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val inset = with(LocalDensity.current) { 24.dp.toPx() }
    LaunchedEffect(Unit) { OfflineMaps.refresh(ctx) }

    fun projection(w: Float, h: Float) =
        FollowProjection(center.first, center.second, zoom, w, h, w / 2f, h / 2f)

    // The framed part of the map, as north/west and south/east corners.
    val w = box.width.toFloat()
    val h = box.height.toFloat()
    val proj = projection(w, h)
    val nw = proj.latLonAt(Offset(inset, inset))
    val se = proj.latLonAt(Offset(w - inset, h - inset))
    val km = ((se.second - nw.second) * 111.32 * cos(Math.toRadians(center.first))).roundToInt()
    // Zoomed far out, the list would be huge, so it isn't built at all.
    val tiles = if (box == IntSize.Zero || km > 80) null else OfflineMaps.tilesFor(nw.first, nw.second, se.first, se.second)
    val need = (tiles?.size ?: 0) * OfflineMaps.TILE_GUESS
    val used = OfflineMaps.areas.sumOf { it.bytes }
    val fits = tiles != null && used + need <= OfflineMaps.LIMIT
    val progress = OfflineMaps.progress
    val bar by animateFloatAsState(progress ?: 0f, label = "offlineBar")

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(LeanTrackColors.ScreenBackground).safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("‹  Offline maps", Modifier.clickable(onClick = onClose).padding(8.dp),
                    color = LeanTrackColors.CrispWhite, fontSize = 20.sp)
                Spacer(Modifier.weight(1f))
                Text("${used / 1048576} / 80 MB", color = LeanTrackColors.UnitLabel, fontSize = 12.sp)
            }
            Canvas(
                Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)).clipToBounds()
                    .onSizeChanged { box = it }
                    .pointerInput(Unit) {
                        // Zoom stays on the middle of the frame, so pinching can't drift.
                        detectTransformGestures { _, pan, pinch, _ ->
                            OfflineMaps.clearMessage()
                            val cw = size.width.toFloat()
                            val ch = size.height.toFloat()
                            if (pinch == 1f) center = projection(cw, ch).latLonAt(Offset(cw / 2f, ch / 2f) - pan)
                            zoom = (zoom + log2(pinch.toDouble())).coerceIn(8.0, 16.0)
                        }
                    }
            ) {
                drawTiles(ctx, projection(size.width, size.height).tiles())
                drawRoundRect(LeanTrackColors.ApexOrangeRed, Offset(inset, inset),
                    Size(size.width - inset * 2, size.height - inset * 2), CornerRadius(16.dp.toPx()), Stroke(2.dp.toPx()))
            }
            Text(MapAttribution, color = LeanTrackColors.UnitLabel, fontSize = 10.sp)
            Text(
                when {
                    progress != null || OfflineMaps.message.isNotEmpty() -> OfflineMaps.message
                    fits -> "About $km km wide, about ${max(1L, need / 1048576)} MB"
                    else -> if (used + need > OfflineMaps.LIMIT && tiles != null) "Not enough space. Zoom in or delete an area." else "Too big. Zoom in."
                },
                color = LeanTrackColors.CrispWhite, fontSize = 13.sp, maxLines = 1
            )
            LinearProgressIndicator(progress = { bar }, modifier = Modifier.fillMaxWidth(), color = LeanTrackColors.ApexOrangeRed)
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (fits || progress != null) LeanTrackColors.ApexOrangeRed else LeanTrackColors.MutedSteel)
                    .clickable(enabled = fits || progress != null) {
                        if (progress != null) OfflineMaps.cancel()
                        else OfflineMaps.download(ctx, tiles!!, "$km km area · " + SimpleDateFormat("d MMM, HH:mm", Locale.US).format(Date()))
                    },
                contentAlignment = Alignment.Center
            ) { Text(if (progress != null) "Cancel" else "Download this area", color = LeanTrackColors.CrispWhite) }
            Column(Modifier.fillMaxWidth().height(120.dp).verticalScroll(rememberScrollState())) {
                for (a in OfflineMaps.areas) key(a.dir.name) {
                    var sure by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${a.name} · ${max(1L, a.bytes / 1048576)} MB", Modifier.weight(1f), color = LeanTrackColors.CrispWhite, fontSize = 13.sp)
                        Text(if (sure) "Confirm" else "Delete",
                            Modifier.clickable { if (sure) OfflineMaps.delete(ctx, a) else sure = true }.padding(8.dp),
                            color = LeanTrackColors.ApexOrangeRed, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
