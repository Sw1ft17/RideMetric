package com.leantrack.ui

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.animateDpAsState
import com.leantrack.Options
import com.leantrack.crew.CrewLooks
import android.content.Intent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Image
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.AppLog
import com.leantrack.crew.CrewConnectionStatus
import com.leantrack.crew.CrewManager
import com.leantrack.crew.CrewRider
import com.leantrack.ui.theme.LeanPrimaryButton
import com.leantrack.ui.theme.LeanSecondaryButton
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.ambientGlow
import com.leantrack.ui.theme.glass
import com.leantrack.ui.theme.leanColorFor
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

private fun generateRoomCode(): String {
    val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    return (1..6).map { chars[Random.nextInt(chars.length)] }.joinToString("")
}

@Composable
fun CrewScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val ui by CrewManager.state.collectAsState()
    val logLines by AppLog.lines.collectAsState()
    var name by remember(ui.riderName) { mutableStateOf(ui.riderName) }
    var room by remember { mutableStateOf("") }
    var showLog by remember { mutableStateOf(false) }

    val connected = ui.status == CrewConnectionStatus.CONNECTED || ui.status == CrewConnectionStatus.RECONNECTING
    val busy = ui.status == CrewConnectionStatus.CONNECTING

    val statusColor = when (ui.status) {
        CrewConnectionStatus.CONNECTED -> LeanTrackColors.HeatGreen
        CrewConnectionStatus.CONNECTING, CrewConnectionStatus.RECONNECTING -> LeanTrackColors.SignalAmber
        CrewConnectionStatus.ERROR -> LeanTrackColors.HeatRed
        CrewConnectionStatus.NOT_CONFIGURED -> LeanTrackColors.MutedSteel
        CrewConnectionStatus.IDLE -> LeanTrackColors.TelemetryCyan
    }

    val messageColor = when (ui.status) {
        CrewConnectionStatus.ERROR -> LeanTrackColors.HeatRed
        CrewConnectionStatus.CONNECTING, CrewConnectionStatus.RECONNECTING -> LeanTrackColors.SignalAmber
        else -> LeanTrackColors.UnitLabel
    }
    val animatedStatus by animateColorAsState(statusColor, tween(300), label = "crewStatus")

    Column(
        Modifier
            .fillMaxSize()
            .background(LeanTrackColors.ScreenBackground)
            .ambientGlow()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).glass(CircleShape).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                Text("‹", color = LeanTrackColors.CrispWhite, fontSize = 30.sp)
            }
            Spacer(Modifier.width(16.dp))
            Text("Ride together", color = LeanTrackColors.CrispWhite, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.glass(CircleShape, 1.0f).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(Modifier.size(8.dp).background(animatedStatus, CircleShape))
                Text(
                    when (ui.status) {
                        CrewConnectionStatus.CONNECTED -> "LIVE"
                        CrewConnectionStatus.CONNECTING -> "JOINING"
                        CrewConnectionStatus.RECONNECTING -> "RETRY"
                        CrewConnectionStatus.ERROR -> "ERROR"
                        CrewConnectionStatus.NOT_CONFIGURED -> "SOLO"
                        CrewConnectionStatus.IDLE -> "OFFLINE"
                    },
                    color = LeanTrackColors.CrispWhite,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        AnimatedContent(connected, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { crewSwap() }, label = "crew") { connected ->
            Box(motionBlur(10.dp)) {
        if (!connected) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                var joining by remember { mutableStateOf(false) }
                val rider = RiderProfile.current
                Spacer(Modifier.height(36.dp))
                Box(
                    Modifier.size(220.dp).background(
                        Brush.radialGradient(listOf(Color(rider.accent).copy(alpha = 0.35f), Color.Transparent))
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    RiderAvatar(rider.photo?.asImageBitmap(), name, Color(rider.accent), 128.dp)
                }
                Text(
                    "Share a code and see your crew live on the map, wherever they are.",
                    color = LeanTrackColors.UnitLabel, fontSize = 14.sp, textAlign = TextAlign.Center
                )
                if (ui.status != CrewConnectionStatus.IDLE) {
                    Text(ui.statusMessage, color = messageColor, fontSize = 13.sp, textAlign = TextAlign.Center)
                }
                if (rider.name.isBlank()) {
                    OutlinedTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("Rider name") }, singleLine = true)
                }
                AnimatedContent(busy, Modifier.fillMaxWidth(), transitionSpec = { crewSwap() }, label = "lobby") { busy ->
            Box(motionBlur(10.dp)) {
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                if (busy) {
                    LeanSecondaryButton(onClick = { CrewManager.leaveRoom("Join cancelled") }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Cancel") }
                } else {
                    LeanPrimaryButton(
                        onClick = {
                            val code = generateRoomCode()
                            room = code
                            CrewManager.joinRoom(ctx, name, code, isHost = true)
                        },
                        enabled = ui.configured,
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) { Text("Create a crew") }
                    AnimatedContent(joining, Modifier.fillMaxWidth(), transitionSpec = { crewSwap() }, label = "join") { open ->
            Box(motionBlur(10.dp)) {
                        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                            if (!open) Text("Join existing", Modifier.clickable { joining = true }.padding(12.dp), color = LeanTrackColors.UnitLabel, fontSize = 16.sp)
                            else {
                        OutlinedTextField(room, { room = it.uppercase().take(6) }, Modifier.fillMaxWidth(), label = { Text("6-character code") }, singleLine = true)
                        LeanSecondaryButton(
                            onClick = { CrewManager.joinRoom(ctx, name, room, isHost = false) },
                            enabled = ui.configured && room.length == 6,
                            modifier = Modifier.fillMaxWidth().height(52.dp)
                        ) { Text("Join crew") }
                            }
                        }
            }
        }
                }
                }
            }
        }
                GpsStatusLine()
                Spacer(Modifier.height(16.dp))
            }
        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel("Crew code")
        Column(Modifier.fillMaxWidth().groupCard()) {
            Text(
                ui.roomCode, Modifier.fillMaxWidth().padding(vertical = 22.dp),
                color = LeanTrackColors.CrispWhite, fontSize = 40.sp, letterSpacing = 10.sp, textAlign = TextAlign.Center
            )
            RowLine()
            ActionRow("Copy code") {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Crew room code", ui.roomCode))
                Toast.makeText(ctx, "Copied ${ui.roomCode}", Toast.LENGTH_SHORT).show()
            }
            RowLine()
            ActionRow("Share") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Join my RideMetric crew with code ${ui.roomCode}")
                ctx.startActivity(Intent.createChooser(send, "Share crew code"))
            }
            if (ui.riders.any { it.isSelf && it.riderId == ui.hostId }) {
                RowLine()
                SwitchRow("Crew can drop pins", "Let members pin spots on the map", CrewManager.EVERYONE !in ui.blocked) {
                    CrewManager.setPinAllowed(CrewManager.EVERYONE, it)
                }
            }
        }
        Text("Read it out or send it. Anyone who joins appears live on the map.", Modifier.padding(horizontal = 12.dp), color = LeanTrackColors.UnitLabel, fontSize = 13.sp)
        if (ui.status == CrewConnectionStatus.RECONNECTING) Text(ui.statusMessage, Modifier.padding(horizontal = 12.dp), color = messageColor, fontSize = 13.sp)
        Box(Modifier.padding(horizontal = 12.dp)) { GpsStatusLine() }
        val lostIds = ui.lost.map { it.rider.riderId }.toSet()
        val riding = ui.riders.filter { it.riderId !in lostIds }
        SectionLabel("Riding · ${riding.size}")
        if (riding.isEmpty() && ui.lost.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    if (ui.configured) "Tap Host new to create a room code, or enter a buddy's code and tap Join room."
                    else "Add SUPABASE_URL and SUPABASE_KEY GitHub Actions secrets to enable Crew Up.",
                    color = LeanTrackColors.UnitLabel,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(riding, key = { it.riderId }) { rider ->
                    Box(Modifier.animateItem()) { CrewRiderRow(rider, rider.riderId == ui.hostId,
                        allowed = rider.riderId !in ui.blocked,
                        manage = !rider.isSelf && CrewManager.EVERYONE !in ui.blocked && ui.riders.any { it.isSelf && it.riderId == ui.hostId }) }
                }
                if (ui.lost.isNotEmpty()) item(key = "lost-label") {
                    Box(Modifier.animateItem()) { SectionLabel("Last seen") }
                }
                items(ui.lost, key = { it.rider.riderId }) { l ->
                    Row(Modifier.animateItem().fillMaxWidth().groupCard().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(l.rider.name, Modifier.weight(1f), color = LeanTrackColors.UnitLabel, fontSize = 17.sp, maxLines = 1)
                        Text(if (l.minutes < 1) "just now" else "${l.minutes} min ago", color = LeanTrackColors.UnitLabel, fontSize = 13.sp)
                    }
                }
            }
        }

        if (connected) Column(Modifier.fillMaxWidth().groupCard()) {
            ActionRow("Leave the crew", "The others carry on riding", LeanTrackColors.HeatRed) { CrewManager.leaveRoom() }
        }

        // Collapsible on-device diagnostics panel for handshake/timeout inspection.
        Column(
            Modifier
                .fillMaxWidth()
                .glass(RoundedCornerShape(14.dp), 0.9f)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { showLog = !showLog },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (showLog) "DIAGNOSTICS (${logLines.size}) ▾" else "DIAGNOSTICS (${logLines.size}) ▸",
                    color = LeanTrackColors.MutedSteel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                if (showLog) {
                    Text(
                        "Copy",
                        Modifier
                            .clickable {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("RideMetric Crew Log", AppLog.dump(headerExtra = CrewManager.configSummary())))
                                Toast.makeText(ctx, "Diagnostics copied", Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 8.dp),
                        color = LeanTrackColors.TelemetryCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Clear",
                        Modifier
                            .clickable { AppLog.clear() }
                            .padding(start = 4.dp),
                        color = LeanTrackColors.MutedSteel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text("Tap to inspect", color = LeanTrackColors.UnitLabel, fontSize = 11.sp)
                }
            }
            if (showLog) {
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp, max = 160.dp)
                        .background(LeanTrackColors.ScreenBackground.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(8.dp)
                        .verticalScroll(vScroll)
                        .horizontalScroll(hScroll)
                ) {
                    Text(
                        if (logLines.isEmpty()) "No events logged yet." else logLines.joinToString("\n"),
                        color = LeanTrackColors.CrispWhite,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 14.sp
                    )
                }
            }
        }
        }
            }
        }
    }
}

/** New content fades and rises in while the old fades out, and the size eases between them. */
private fun crewSwap() =
    if (Options.reducedMotion) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
    else (fadeIn(tween(320, delayMillis = 90)) + slideInVertically(tween(380)) { it / 12 } + scaleIn(tween(380), initialScale = 0.96f))
        .togetherWith(fadeOut(tween(150)))

@Composable
private fun CrewRiderRow(rider: CrewRider, host: Boolean, allowed: Boolean, manage: Boolean) {
    val live = rider.lat != null && rider.lon != null
    Row(Modifier.fillMaxWidth().groupCard().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        val look = CrewLooks.byRider[rider.riderId]
        val mine = RiderProfile.current.takeIf { rider.isSelf }
        RiderAvatar(mine?.photo?.asImageBitmap() ?: look?.photo, rider.name,
            Color(mine?.accent ?: look?.accent ?: RiderProfile.current.accent), 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(rider.name, Modifier.weight(1f, fill = false), color = LeanTrackColors.CrispWhite, fontSize = 17.sp, maxLines = 1)
                if (rider.isSelf) Text(
                    "YOU", Modifier.padding(start = 8.dp).background(Color(0xFF3A3A3D), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                    color = LeanTrackColors.CrispWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold
                )
            }
            Text((if (host) "Crew host · " else "") + if (live) "GPS live" else "Waiting for GPS", color = LeanTrackColors.UnitLabel, fontSize = 13.sp)
            if (manage) Text(if (allowed) "Can pin · tap to turn off" else "Pins off · tap to allow",
                Modifier.clickable { CrewManager.setPinAllowed(rider.riderId, !allowed) }.padding(vertical = 4.dp),
                color = if (allowed) LeanTrackColors.TelemetryCyan else LeanTrackColors.HeatRed, fontSize = 13.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${rider.speedKmh} km/h", color = LeanTrackColors.CrispWhite, fontSize = 16.sp)
            val side = if (abs(rider.leanDeg) < 2f) "" else if (rider.leanDeg > 0f) " R" else " L"
            Text("${abs(rider.leanDeg).toInt()}°$side", color = leanColorFor(abs(rider.leanDeg)), fontSize = 13.sp)
        }
    }
}

private fun Modifier.groupCard() = clip(RoundedCornerShape(20.dp)).background(Color(0xFF1C1C1F))

@Composable
private fun SectionLabel(text: String) =
    Text(text, Modifier.padding(start = 12.dp, top = 6.dp), color = LeanTrackColors.UnitLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun RowLine() =
    Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(Color.White.copy(alpha = 0.08f)))

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChecked).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = LeanTrackColors.CrispWhite, fontSize = 17.sp)
            Text(subtitle, color = LeanTrackColors.UnitLabel, fontSize = 13.sp)
        }
        val x by animateDpAsState(if (checked) 22.dp else 2.dp, label = "thumb")
        val track by animateColorAsState(if (checked) LeanTrackColors.ApexOrangeRed else Color(0xFF3A3A3F), label = "track")
        Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(track), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.offset(x = x).size(28.dp).clip(CircleShape).background(Color.White))
        }
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String? = null, color: Color = LeanTrackColors.CrispWhite, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = color, fontSize = 17.sp)
            if (subtitle != null) Text(subtitle, color = LeanTrackColors.UnitLabel, fontSize = 13.sp)
        }
        Text("›", color = LeanTrackColors.UnitLabel, fontSize = 24.sp)
    }
}
