package com.leantrack.ui

import com.leantrack.Options
import com.leantrack.Cue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.BuildConfig
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.ambientGlow
import com.leantrack.ui.theme.glass

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    showLean: Boolean,
    onShowLean: (Boolean) -> Unit,
    showSpeed: Boolean,
    onShowSpeed: (Boolean) -> Unit,
    heatMap: Boolean,
    onHeatMap: (Boolean) -> Unit,
    glassUi: Boolean,
    onGlassUi: (Boolean) -> Unit,
    onOpenLogs: () -> Unit = {},
    onExportDiagnostics: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().edgeFade().background(LeanTrackColors.ScreenBackground).ambientGlow()
            .verticalScroll(rememberScrollState()).safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).glass(CircleShape).clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) { Text("‹", color = LeanTrackColors.CrispWhite, fontSize = 30.sp) }
            Spacer(Modifier.width(16.dp))
            Text("Settings", color = LeanTrackColors.CrispWhite, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        Section("RIDER PROFILE") { RiderProfileEditor() }
        Section("LIVE HUD") {
            SettingRow(Glyph.LEAN, "Lean angle meter", "Live lean gauge and readout", showLean, onShowLean)
            Line()
            SettingRow(Glyph.SPEED, "Speedometer", "Live GPS speed", showSpeed, onShowSpeed)
        }
        Section("MAP & HISTORY") {
            SettingRow(Glyph.HEAT, "Heat map", "Color recorded routes by lean or speed", heatMap, onHeatMap)
            Line()
            SettingRow(Glyph.EXPORT, "High frame rate video", "Export ride replays at 60 fps instead of 30, takes longer", Options.highFpsVideo) {
                Options.saveHighFpsVideo(it)
            }
            if (useStadia) {
                Line()
                var offline by remember { mutableStateOf(false) }
                LinkRow(Glyph.EXPORT, "Offline maps", "Save map areas to your phone") { offline = true }
                if (offline) OfflineMapsDialog { offline = false }
            }
        }
        Section("MAP AND PINS") {
            SettingRow(Glyph.LINK, "Gas stations", "Fuel pumps on the live map, needs signal to load", Options.gasStations) {
                Options.saveGasStations(it)
            }
            Line()
            Text("Hide a crew pin when I'm within", Modifier.padding(start = 16.dp, top = 12.dp), color = LeanTrackColors.CrispWhite, fontSize = 16.sp)
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 50, 100, 200).forEach { m ->
                    val fill by animateColorAsState(if (Options.arriveMeters == m) LeanTrackColors.ApexOrangeRed else Color(0xFF3A3A3F), label = "arrive")
                    Text("$m m", Modifier.clip(CircleShape).background(fill).clickable { Options.saveArriveMeters(m) }
                        .padding(horizontal = 16.dp, vertical = 9.dp), color = Color.White, fontSize = 14.sp)
                }
            }
        }
        var saverNote by remember { mutableStateOf(false) }
        Section("BATTERY") {
            SettingRow(Glyph.GLASS, "Battery saver", "Screen can sleep, slower crew updates, no blur", Options.batterySaver) {
                Options.saveBatterySaver(it)
                saverNote = it
            }
        }
        if (saverNote) AlertDialog(
            onDismissRequest = { saverNote = false },
            confirmButton = { TextButton(onClick = { saverNote = false }) { Text("Got it") } },
            title = { Text("Battery saver is on") },
            text = { Text("The screen follows your phone's timeout, except in a crew without a ride recording, so you stay connected.\n\nYour location reaches the crew every 5 seconds, routes refresh less often and blur effects are off.\n\nRide recording keeps running with the screen off.") }
        )
        Section("VOICE CUES") {
            Cue.entries.forEach { cue ->
                SettingRow(Glyph.LOGS, cue.title, cue.detail, Options.cueOn(cue)) { Options.saveCue(cue, it) }
                Line()
            }
            Text(
                "Cues play through your phone or helmet intercom and lower your music while speaking. Turn and arrival cues need the live map open.",
                Modifier.padding(12.dp), color = LeanTrackColors.UnitLabel, fontSize = 12.sp
            )
        }
        Section("APPEARANCE") {
            SettingRow(Glyph.GLASS, "Advanced textures", "Backdrop blur and glass surfaces (Android 12+ blur)", glassUi, onGlassUi)
            Line()
            SettingRow(Glyph.GLASS, "Reduced motions", "Simple fades, with no morphing or motion blur", Options.reducedMotion) {
                Options.saveReducedMotion(it)
            }
        }
        Section("DIAGNOSTICS") {
            LinkRow(Glyph.EXPORT, "Export sensor diagnostics", "Raw motion samples and lean estimate (CSV)", onExportDiagnostics)
            Line()
            Box(Modifier.morph("logs", 14.dp)) { LinkRow(Glyph.LOGS, "App logs", "Crew Up, GPS and error logs", onOpenLogs) }
        }
        Section("ABOUT") {
            LinkRow(Glyph.LINK, "GitHub repository", "RideMetric v${BuildConfig.VERSION_NAME}") {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Sw1ft17/LeanTrack")))
            }
        }
        Text(
            "Built with Kotlin, Jetpack Compose, Supabase Realtime, Android GPS/sensor APIs, and Stadia Maps, CARTO or OpenStreetMap map tiles. Preferences are saved on this device.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = LeanTrackColors.UnitLabel, fontSize = 12.sp
        )
    }
}

private enum class Glyph { LEAN, SPEED, HEAT, GLASS, EXPORT, LOGS, LINK }

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 16.dp, top = 12.dp), color = LeanTrackColors.UnitLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF1C1C1F)), content = content)
}

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().padding(start = 54.dp).height(1.dp).background(Color.White.copy(alpha = 0.08f)))

@Composable
private fun RowBase(glyph: Glyph, title: String, subtitle: String, modifier: Modifier, trailing: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(glyph)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = LeanTrackColors.CrispWhite, fontSize = 16.sp)
            Text(subtitle, color = LeanTrackColors.UnitLabel, fontSize = 12.sp, lineHeight = 16.sp)
        }
        trailing()
    }
}

@Composable
private fun SettingRow(glyph: Glyph, title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    RowBase(glyph, title, subtitle, Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChecked)) {
        val x by animateDpAsState(if (checked) 22.dp else 2.dp, label = "thumb")
        val track by animateColorAsState(if (checked) LeanTrackColors.ApexOrangeRed else Color(0xFF3A3A3F), label = "track")
        Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(track), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.offset(x = x).size(28.dp).clip(CircleShape).background(Color.White))
        }
    }
}

@Composable
private fun LinkRow(glyph: Glyph, title: String, subtitle: String, onClick: () -> Unit) {
    RowBase(glyph, title, subtitle, Modifier.clickable(onClick = onClick)) {
        Text("›", color = LeanTrackColors.UnitLabel, fontSize = 24.sp)
    }
}

/** Small white line icons drawn in code, so no icon library is needed. */
@Composable
private fun Icon(glyph: Glyph) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 22f
        val c = Color.White
        val st = Stroke(1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), 1.8f * u, StrokeCap.Round)
        fun ring(x: Float, y: Float, r: Float) = drawCircle(c, r * u, Offset(x * u, y * u), style = st)
        when (glyph) {
            Glyph.LEAN -> { line(3f, 19f, 19f, 19f); line(11f, 19f, 17f, 5f); ring(17f, 4f, 2f) }
            Glyph.SPEED -> {
                drawArc(c, 140f, 260f, false, Offset(2f * u, 3f * u), Size(18f * u, 18f * u), style = st)
                line(11f, 12f, 15f, 8f)
            }
            Glyph.HEAT -> { ring(11f, 11f, 9f); ring(11f, 11f, 5f); ring(11f, 11f, 1f) }
            Glyph.GLASS -> {
                drawRoundRect(c, Offset(3f * u, 3f * u), Size(12f * u, 12f * u), CornerRadius(3f * u), style = st)
                drawRoundRect(c, Offset(8f * u, 8f * u), Size(12f * u, 12f * u), CornerRadius(3f * u), style = st)
            }
            Glyph.EXPORT -> { line(11f, 3f, 11f, 14f); line(6f, 8f, 11f, 3f); line(16f, 8f, 11f, 3f); line(4f, 19f, 18f, 19f) }
            Glyph.LOGS -> { line(4f, 5f, 18f, 5f); line(4f, 11f, 18f, 11f); line(4f, 17f, 13f, 17f) }
            Glyph.LINK -> { line(6f, 16f, 16f, 6f); line(8f, 6f, 16f, 6f); line(16f, 6f, 16f, 14f) }
        }
    }
}
