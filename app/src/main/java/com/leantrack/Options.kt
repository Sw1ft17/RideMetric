package com.leantrack

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.leantrack.crew.CrewConnectionStatus
import com.leantrack.crew.CrewManager
import com.leantrack.ride.RideRecorder

enum class Cue(val title: String, val detail: String) {
    TURNS("Turn directions", "\"In 200 metres, turn left\""),
    PIN("Pin dropped", "When a rider shares a spot"),
    ARRIVE("Pin reached", "When you arrive at a pin"),
    RIDER("Rider stopped or far", "When someone needs the crew to wait"),
    JOINS("Joins and leaves", "When riders come and go")
}

/** Battery saver and voice cue settings, saved on this device. */
object Options {
    private var prefs: SharedPreferences? = null
    var batterySaver by mutableStateOf(false)
        private set
    var gasStations by mutableStateOf(false)
        private set
    var highFpsVideo by mutableStateOf(false)
        private set
    var reducedMotion by mutableStateOf(false)
        private set
    var arriveMeters by mutableIntStateOf(50)
        private set

    fun saveGasStations(on: Boolean) {
        gasStations = on
        prefs?.edit()?.putBoolean("gas_stations", on)?.apply()
    }

    fun saveHighFpsVideo(on: Boolean) {
        highFpsVideo = on
        prefs?.edit()?.putBoolean("high_fps_video", on)?.apply()
    }

    fun saveReducedMotion(on: Boolean) {
        reducedMotion = on
        prefs?.edit()?.putBoolean("reduced_motion", on)?.apply()
    }

    fun saveArriveMeters(m: Int) {
        arriveMeters = m
        prefs?.edit()?.putInt("arrive_m", m)?.apply()
    }

    private var muted by mutableStateOf(emptySet<String>())

    fun load(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences("leantrack_settings", Context.MODE_PRIVATE)
        prefs = p
        batterySaver = p.getBoolean("battery_saver", false)
        gasStations = p.getBoolean("gas_stations", false)
        arriveMeters = p.getInt("arrive_m", 50)
        highFpsVideo = p.getBoolean("high_fps_video", false)
        reducedMotion = p.getBoolean("reduced_motion", false)
        muted = Cue.entries.filter { !p.getBoolean("voice_${it.name}", true) }.map { it.name }.toSet()
    }

    fun saveBatterySaver(on: Boolean) {
        batterySaver = on
        prefs?.edit()?.putBoolean("battery_saver", on)?.apply()
    }

    fun cueOn(cue: Cue) = cue.name !in muted

    fun saveCue(cue: Cue, on: Boolean) {
        muted = if (on) muted - cue.name else muted + cue.name
        prefs?.edit()?.putBoolean("voice_${cue.name}", on)?.apply()
    }
}

/** Speaks short cues, lowering any music while it talks. */
object Voice {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var audio: AudioManager? = null
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()

    fun init(ctx: Context) {
        if (tts != null) return
        audio = ctx.applicationContext.getSystemService(AudioManager::class.java)
        tts = TextToSpeech(ctx.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            tts?.setAudioAttributes(attributes)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { audio?.abandonAudioFocusRequest(focus) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { audio?.abandonAudioFocusRequest(focus) }
            })
        }
    }

    fun say(cue: Cue, text: String) {
        if (!ready || !Options.cueOn(cue)) return
        audio?.requestAudioFocus(focus)
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text)
    }
}

/** Keeps the screen on, except in battery saver where only an unrecorded crew ride holds it. */
@Composable
fun ScreenAwake() {
    val window = (LocalContext.current as? Activity)?.window ?: return
    val crew by CrewManager.state.collectAsState()
    val inCrew = crew.status == CrewConnectionStatus.CONNECTED || crew.status == CrewConnectionStatus.RECONNECTING
    val keep = !Options.batterySaver || (inCrew && !RideRecorder.recording)
    SideEffect {
        if (keep) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
