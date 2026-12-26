package com.leantrack.crew

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import com.leantrack.Cue
import com.leantrack.MainActivity
import com.leantrack.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Local notifications for crew events, sent while the app is alive and connected. */
object CrewAlerts {
    private const val STOPPED_MS = 120_000L
    private const val STOPPED_AWAY_M = 500f
    private const val BEHIND_M = 2000f
    private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        val ctx = context.applicationContext
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("crew_alerts", "Crew pins and riders", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel("crew_quiet", "Crew joins and leaves", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        fun post(channel: String, tag: String, title: String, text: String, cue: Cue) {
            Voice.say(cue, title)
            manager.notify(tag, 2, Notification.Builder(ctx, channel)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true).build())
        }

        val known = HashMap<String, String>()
        val stoppedSince = HashMap<String, Long>()
        val flagged = HashSet<String>()
        var connectedAt = 0L
        var lastPinAt = 0L

        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            CrewManager.state.collect { s ->
                if (s.status != CrewConnectionStatus.CONNECTED) {
                    if (s.status != CrewConnectionStatus.RECONNECTING) {
                        known.clear(); stoppedSince.clear(); flagged.clear(); connectedAt = 0L
                    }
                    return@collect
                }
                val now = System.currentTimeMillis()
                if (connectedAt == 0L) connectedAt = now
                // Riders already in the room show up in the first seconds; don't announce them.
                val settled = now - connectedAt > 5000L
                val me = s.riders.firstOrNull { it.isSelf }
                val others = s.riders.filter { !it.isSelf }

                for (r in others) {
                    if (known.put(r.riderId, r.name) == null && settled) post("crew_quiet", r.riderId, "${r.name} joined", "Now riding with your crew", Cue.JOINS)

                    val pinLat = r.pinLat
                    if (pinLat != null && r.pinAtMs > lastPinAt) {
                        lastPinAt = r.pinAtMs
                        post("crew_alerts", "pin", "${r.name} shared a spot", "Tap to see it on the map", Cue.PIN)
                    }

                    val aLat = me?.lat ?: continue
                    val aLon = me?.lon ?: continue
                    val bLat = r.lat ?: continue
                    val bLon = r.lon ?: continue
                    val out = FloatArray(1)
                    Location.distanceBetween(aLat, aLon, bLat, bLon, out)
                    val away = out[0]
                    if (r.speedKmh < 3) stoppedSince.getOrPut(r.riderId) { now } else stoppedSince.remove(r.riderId)
                    val stopped = away > STOPPED_AWAY_M && now - (stoppedSince[r.riderId] ?: now) > STOPPED_MS
                    val behind = away > BEHIND_M
                    if ((stopped || behind) && flagged.add(r.riderId)) {
                        post("crew_alerts", r.riderId, if (stopped) "${r.name} has stopped" else "${r.name} is far from you", "%.1f km away".format(away / 1000), Cue.RIDER)
                    } else if (away < STOPPED_AWAY_M) flagged.remove(r.riderId)
                }

                val gone = known.keys - others.map { it.riderId }.toSet()
                for (id in gone.toList()) {
                    post("crew_quiet", id, "${known.remove(id)} left", "Their last known spot stays on the map", Cue.JOINS)
                    stoppedSince.remove(id); flagged.remove(id)
                }
            }
        }
    }
}
