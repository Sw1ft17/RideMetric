package com.leantrack

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.*
import com.leantrack.crew.CrewManager
import com.leantrack.ride.RideConfig
import com.leantrack.ride.RideRecorder
import com.leantrack.ui.LiveFix
import kotlin.math.*

/** Owns the sensors, GPS and lean engine for the whole process, so a ride does not depend on the screen. */
@SuppressLint("StaticFieldLeak", "MissingPermission")
object Tracker : SensorEventListener, LocationListener {
    private lateinit var app: Context
    lateinit var engine: LeanEngine
        private set
    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    var uiVisible = false

    var lean by mutableFloatStateOf(0f)
    var maxL by mutableFloatStateOf(0f)
    var maxR by mutableFloatStateOf(0f)
    var kmh by mutableStateOf<Int?>(null)
    var liveLongG by mutableFloatStateOf(0f)
    var fix by mutableStateOf<LiveFix?>(null)
    var calibrating by mutableStateOf(false)
    var calibrationSeconds by mutableIntStateOf(0)
    var calibrated by mutableStateOf(false)
    var leanInvalid by mutableStateOf(false)
    private var prevSpeedMps = 0f
    private var prevSpeedAtMs = 0L
    private var lastBearing: Float? = null

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        engine = LeanEngine(app.getSharedPreferences("lean", Context.MODE_PRIVATE))
        calibrated = engine.calibrated
        sensors = app.getSystemService(SensorManager::class.java)
        locations = app.getSystemService(LocationManager::class.java)
    }

    /** Safe to call again: Android ignores a repeat registration of the same listener. */
    fun start() {
        for (type in intArrayOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE)) {
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
        startGps()
    }

    fun stop() {
        sensors.unregisterListener(this)
        locations.removeUpdates(this)
    }

    private fun startGps() {
        val fine = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        try {
            val recent = sequenceOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { it in locations.allProviders }
                .mapNotNull { provider -> runCatching { locations.getLastKnownLocation(provider) }.getOrNull() }
                .maxByOrNull { it.time }
            if (fix == null && recent != null) {
                fix = LiveFix(recent.latitude, recent.longitude, if (recent.hasBearing()) recent.bearing else lastBearing)
            }
            if (recent != null) {
                val f = fix ?: LiveFix(recent.latitude, recent.longitude, if (recent.hasBearing()) recent.bearing else lastBearing)
                val recentKmh = if (recent.hasSpeed() && recent.speed >= 0.8f) (recent.speed * 3.6f).roundToInt() else (kmh ?: 0)
                CrewManager.updateLocalLocation(f.lat, f.lon, f.bearing, recentKmh)
            }
            if (fine && LocationManager.GPS_PROVIDER in locations.allProviders) {
                locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
            }
            if (LocationManager.NETWORK_PROVIDER in locations.allProviders) {
                locations.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2500L, 0f, this)
            }
        } catch (e: SecurityException) {
            AppLog.w("RideMetric", "Location permission missing while starting updates", e)
        } catch (e: IllegalArgumentException) {
            AppLog.w("RideMetric", "Location provider unavailable", e)
        }
    }

    var autoArmed = true
    private var fastFixes = 0

    private fun autoStartCheck(location: Location) {
        val now = location.speed * 3.6f
        if (now < RideConfig.AUTO_REARM_KMH) autoArmed = true
        // Auto-start only with the app on screen: Android limits starting location services from the background.
        if (!uiVisible || RideRecorder.recording || !autoArmed) {
            fastFixes = 0
            return
        }
        val good = !location.hasAccuracy() || location.accuracy <= RideConfig.AUTO_START_MAX_ACCURACY_M
        fastFixes = if (good && now > RideConfig.AUTO_START_KMH) fastFixes + 1 else 0
        if (fastFixes >= RideConfig.AUTO_START_FIXES) {
            fastFixes = 0
            RideRecorder.start(app)
            Toast.makeText(app, "Ride started automatically", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            engine.onAccel(event.values)
            return
        }
        val degrees = engine.onGyro(event.values, event.timestamp)
        calibrating = engine.calibrating
        calibrationSeconds = engine.calibrationSecondsRemaining
        calibrated = engine.calibrated
        leanInvalid = calibrated && !calibrating && engine.outOfRange
        if (engine.consumeCalibrationFailed()) {
            Toast.makeText(app, "Calibration rejected: hold the bike still and try again", Toast.LENGTH_LONG).show()
        }
        if (SystemClock.elapsedRealtime() - engine.speedAt > 3000) { kmh = null; liveLongG = 0f }
        if (degrees != null) {
            lean = degrees
            maxR = max(maxR, degrees)
            maxL = max(maxL, -degrees)
            RideRecorder.onLean(degrees)
            val f = fix
            CrewManager.updateLocalTelemetry(f?.lat, f?.lon, f?.bearing, kmh ?: 0, degrees)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onLocationChanged(location: Location) {
        GpsStatus.onFix(location)
        if (location.hasBearing() && location.speed > 1.5f) lastBearing = location.bearing
        fix = LiveFix(location.latitude, location.longitude, lastBearing)
        val locKmh = if (location.hasSpeed()) {
            if (location.speed < 0.8f) 0 else (location.speed * 3.6f).roundToInt()
        } else {
            kmh ?: 0
        }
        CrewManager.updateLocalLocation(location.latitude, location.longitude, lastBearing, locKmh)
        if (!location.hasSpeed()) return
        val now = SystemClock.elapsedRealtime()
        val speedMps = if (location.speed < 0.8f) 0f else location.speed
        if (prevSpeedAtMs > 0L) {
            val dtS = (now - prevSpeedAtMs) / 1000f
            if (dtS in 0.5f..5f) {
                val rawG = ((speedMps - prevSpeedMps) / dtS / 9.81f).coerceIn(-1.5f, 1.5f)
                liveLongG += (rawG - liveLongG) * 0.45f
                if (abs(liveLongG) < 0.005f) liveLongG = 0f
            } else {
                liveLongG = 0f
            }
        }
        prevSpeedMps = speedMps
        prevSpeedAtMs = now
        engine.speed = location.speed
        engine.speedAt = now
        kmh = if (location.speed < 0.8f) 0 else (location.speed * 3.6f).roundToInt()
        RideRecorder.onFix(app, location)
        autoStartCheck(location)
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
