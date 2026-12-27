package com.leantrack.ui

import android.os.SystemClock
import androidx.compose.runtime.*
import com.leantrack.Options
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class Station(val id: Long, val lat: Double, val lon: Double, val name: String)

/** Gas stations from OpenStreetMap within 30 km, fetched again after riding 10 km. */
internal object Fuel {
    var stations by mutableStateOf<List<Station>>(emptyList())
        private set
    var selected by mutableStateOf<Station?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var at: Pair<Double, Double>? = null
    private var triedAt = -60_000L

    fun refresh(fix: LiveFix?) {
        if (!Options.gasStations || fix == null || job?.isActive == true) return
        val last = at
        if (last != null && metersBetween(last.first, last.second, fix.lat, fix.lon) < 10_000f) return
        if (SystemClock.elapsedRealtime() - triedAt < 60_000L) return
        triedAt = SystemClock.elapsedRealtime()
        job = scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { load(fix.lat, fix.lon) }.getOrNull() } ?: return@launch
            stations = found
            at = fix.lat to fix.lon
        }
    }

    // Public Overpass server: fine for testing, not for a widely released app.
    private fun load(lat: Double, lon: Double): List<Station> {
        val query = "[out:json][timeout:20];nwr[\"amenity\"=\"fuel\"](around:30000,$lat,$lon);out center;"
        val c = URL("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(query, "UTF-8"))
            .openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 25_000
        c.setRequestProperty("User-Agent", "RideMetric/0.0.3 (com.leantrack)")
        val list = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("elements")
        return (0 until list.length()).mapNotNull { i ->
            val e = list.getJSONObject(i)
            val p = e.optJSONObject("center") ?: e
            if (!p.has("lat")) return@mapNotNull null
            val tags = e.optJSONObject("tags")
            val name = tags?.optString("name").orEmpty().ifBlank { tags?.optString("brand").orEmpty() }
            Station(e.getLong("id"), p.getDouble("lat"), p.getDouble("lon"), name.ifBlank { "Gas station" })
        }
    }
}
