package com.leantrack.ui

import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.leantrack.crew.CrewRider
import com.leantrack.ui.theme.LeanTrackColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.hypot

/** The newest pin dropped by anyone in the crew. */
internal fun crewPin(riders: List<CrewRider>): CrewRider? =
    riders.filter { it.pinLat != null && it.pinLon != null }.maxByOrNull { it.pinAtMs }

internal fun metersBetween(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Float {
    val out = FloatArray(1)
    Location.distanceBetween(aLat, aLon, bLat, bLon, out)
    return out[0]
}

/** Fetches a road route when the pin changes, and again after moving off it (at most every 15 s). */
@Composable
internal fun PinRouteUpdater(fix: LiveFix?, riders: List<CrewRider>, state: LiveMapState) {
    val pin = crewPin(riders)
    val fixNow by rememberUpdatedState(fix)
    LaunchedEffect(pin?.pinLat, pin?.pinLon) {
        state.route = emptyList()
        val lat = pin?.pinLat ?: return@LaunchedEffect
        val lon = pin?.pinLon ?: return@LaunchedEffect
        var last = 0L
        while (true) {
            val f = fixNow
            val off = f != null && state.route.none { metersBetween(f.lat, f.lon, it.first, it.second) < 80f }
            if (f != null && off && SystemClock.elapsedRealtime() - last >= 15_000L) {
                last = SystemClock.elapsedRealtime()
                fetchRoute(f.lat, f.lon, lat, lon)?.let { state.route = it }
            }
            delay(2000)
        }
    }
}

// Public OSRM demo server: fine for testing, not for a released app.
private suspend fun fetchRoute(aLat: Double, aLon: Double, bLat: Double, bLon: Double) =
    withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("https://router.project-osrm.org/route/v1/driving/$aLon,$aLat;$bLon,$bLat?overview=full&geometries=geojson")
                .openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "RideMetric/0.0.3 (com.leantrack)")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val pts = JSONObject(body).getJSONArray("routes").getJSONObject(0)
                .getJSONObject("geometry").getJSONArray("coordinates")
            List(pts.length()) { pts.getJSONArray(it).getDouble(1) to pts.getJSONArray(it).getDouble(0) }
        }.getOrNull()
    }

/** Route line with arrowheads pointing toward the pin; a straight line until a route arrives. */
internal fun DrawScope.drawPinRoute(
    route: List<Pair<Double, Double>>,
    me: LiveFix,
    pin: CrewRider,
    drop: Float,
    at: (Double, Double) -> Offset
) {
    val end = at(pin.pinLat!!, pin.pinLon!!)
    // Skip the part of the route already ridden.
    val nearest = route.indices.minByOrNull { metersBetween(me.lat, me.lon, route[it].first, route[it].second) }
    val ahead = if (nearest == null) emptyList() else route.drop(nearest + 1)
    val pts = listOf(at(me.lat, me.lon)) + ahead.map { at(it.first, it.second) } + end
    val gap = 34.dp.toPx()
    val w = 5.dp.toPx()
    var next = gap
    for (i in 0 until pts.size - 1) {
        val a = pts[i]
        val b = pts[i + 1]
        drawLine(LeanTrackColors.TelemetryCyan.copy(alpha = 0.8f), a, b, strokeWidth = w * 1.8f, cap = StrokeCap.Round)
        val len = hypot(b.x - a.x, b.y - a.y)
        // Don't step through very long segments that are zoomed far off screen.
        if (len > 20_000f) continue
        while (next <= len) {
            val d = (b - a) / len
            val p = a + d * next
            val n = Offset(-d.y, d.x)
            val arrow = Path().apply {
                val l = p - d * w * 0.5f + n * w * 0.6f
                val t = p + d * w * 0.5f
                val r = p - d * w * 0.5f - n * w * 0.6f
                moveTo(l.x, l.y); lineTo(t.x, t.y); lineTo(r.x, r.y)
            }
            drawPath(arrow, LeanTrackColors.ScreenBackground, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            next += gap
        }
        next -= len
    }
    // Shadow stays on the spot while the pin falls onto it.
    drawCircle(LeanTrackColors.ScreenBackground.copy(alpha = 0.7f), 3.dp.toPx() + 4.dp.toPx() * drop, end)
    val tip = end - Offset(0f, (1f - drop) * 120.dp.toPx())
    val head = tip - Offset(0f, 24.dp.toPx())
    drawLine(LeanTrackColors.CrispWhite, tip, head, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
    drawCircle(LeanTrackColors.ScreenBackground, 13.dp.toPx(), head)
    drawCircle(LeanTrackColors.ApexOrangeRed, 11.dp.toPx(), head)
    drawCircle(LeanTrackColors.CrispWhite, 4.dp.toPx(), head)
}
