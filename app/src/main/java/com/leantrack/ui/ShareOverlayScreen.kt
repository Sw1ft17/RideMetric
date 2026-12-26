package com.leantrack.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.ride.Ride
import com.leantrack.ui.theme.LeanTrackColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

private val layouts = listOf(StoryLayout.ROUTE, StoryLayout.MAP, StoryLayout.HERO_LEAN, StoryLayout.TOP_SPEED)

@Composable
fun ShareOverlayScreen(ride: Ride, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { layouts.size })

    var colorMode by remember { mutableStateOf(RouteColorMode.ORANGE) }
    var transparent by remember { mutableStateOf(true) }
    var shadow by remember { mutableStateOf(false) }
    var showMaxLean by remember { mutableStateOf(true) }
    var showRider by remember { mutableStateOf(true) }
    val rider = RiderProfile.current.takeIf { showRider && it.isSet }
    var busy by remember { mutableStateOf(false) }

    // Live preview bitmaps (generated off main thread)
    var previews by remember { mutableStateOf<Map<StoryLayout, Bitmap?>>(emptyMap()) }

    LaunchedEffect(ride.summary.id, colorMode, transparent, shadow, showMaxLean, rider) {
        val rendered = withContext(Dispatchers.Default) {
            layouts.associateWith { layout ->
                createRideActivityStory(
                    ride,
                    StoryOptions(layout, colorMode, transparent, shadow, showMaxLean = showMaxLean, rider = rider)
                )
            }
        }
        previews = rendered
    }

    fun currentOptions() = StoryOptions(
        layout = layouts[pagerState.currentPage],
        colorMode = colorMode,
        transparent = transparent,
        shadow = shadow,
        showMaxLean = showMaxLean,
        rider = rider
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0C))
            .safeDrawingPadding()
    ) {
        // Top bar
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Text("✕", color = Color.White, fontSize = 18.sp)
            }
            Spacer(Modifier.weight(1f))
            Text("Share Overlay", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(40.dp))
        }

        // Carousel
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 48.dp),
            pageSpacing = 16.dp,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { page ->
            val layout = layouts[page]
            val bmp = previews[layout]
            Box(
                Modifier
                    .fillMaxHeight()
                    .aspectRatio(9f / 16f)
                    .clip(RoundedCornerShape(20.dp))
                    .then(if (transparent) Modifier.background(checkerBrush()) else Modifier.background(Color(0xFF121214)))
                    .border(1.dp, Color.White.copy(0.08f), RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (bmp != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    // Lightweight Compose preview while generating
                    LiveRoutePreview(ride, layout, colorMode)
                }
            }
        }

        // Page dots
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            layouts.indices.forEach { i ->
                Box(
                    Modifier
                        .padding(horizontal = 3.dp)
                        .size(if (i == pagerState.currentPage) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (i == pagerState.currentPage) Color.White
                            else Color.White.copy(0.3f)
                        )
                )
            }
        }

        // Transparent / Photo toggle
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            SegmentedTwo(
                left = "Transparent",
                right = "Photo",
                leftSelected = transparent,
                onLeft = { transparent = true },
                onRight = { transparent = false }
            )
        }

        Spacer(Modifier.height(14.dp))

        // Color + shadow controls
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ColorChip(
                selected = colorMode == RouteColorMode.ORANGE,
                color = Color(0xFFFF5514),
                onClick = { colorMode = RouteColorMode.ORANGE },
                label = "Orange"
            )
            ColorChip(
                selected = colorMode == RouteColorMode.GRADIENT,
                gradient = true,
                onClick = { colorMode = RouteColorMode.GRADIENT },
                label = "Speed"
            )
            ColorChip(
                selected = colorMode == RouteColorMode.WHITE,
                color = Color.White,
                onClick = { colorMode = RouteColorMode.WHITE },
                label = "White"
            )
            ColorChip(
                selected = colorMode == RouteColorMode.BLACK,
                color = Color(0xFF2A2A2E),
                onClick = { colorMode = RouteColorMode.BLACK },
                label = "Black"
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
            ChipButton("Max lean", selected = showMaxLean) { showMaxLean = !showMaxLean }
            ChipButton("Shadow", selected = shadow) { shadow = !shadow }
            if (RiderProfile.current.isSet) ChipButton("Profile", selected = showRider) { showRider = !showRider }
        }

        Spacer(Modifier.height(18.dp))

        // Use the icon of the Instagram app on this phone; the camera emoji is the fallback.
        val instagramIcon = remember {
            runCatching {
                val d = ctx.packageManager.getApplicationIcon("com.instagram.android")
                val b = android.graphics.Bitmap.createBitmap(144, 144, android.graphics.Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, 144, 144)
                d.draw(android.graphics.Canvas(b))
                b.asImageBitmap()
            }.getOrNull()
        }

        // Bottom actions
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            ActionBtn("Instagram", "📸", image = instagramIcon) {
                if (busy) return@ActionBtn
                busy = true
                scope.launch {
                    val uri = withContext(Dispatchers.Default) {
                        saveRideActivityStory(ctx, ride, currentOptions())
                    }
                    busy = false
                    if (uri != null) {
                        shareToInstagram(ctx, uri)
                    } else {
                        Toast.makeText(ctx, "Couldn't create image", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            ActionBtn("Copy PNG", "⧉") {
                if (busy) return@ActionBtn
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.Default) {
                        copyRideActivityToClipboard(ctx, ride, currentOptions())
                    }
                    busy = false
                    Toast.makeText(
                        ctx,
                        if (ok) "Copied to clipboard" else "Copy failed",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            ActionBtn("Save PNG", "↓") {
                if (busy) return@ActionBtn
                busy = true
                scope.launch {
                    val uri = withContext(Dispatchers.Default) {
                        saveRideActivityStory(ctx, ride, currentOptions())
                    }
                    busy = false
                    Toast.makeText(
                        ctx,
                        if (uri != null) "Saved to Pictures/RideMetric" else "Save failed",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            ActionBtn("More", "↗") {
                if (busy) return@ActionBtn
                busy = true
                scope.launch {
                    val uri = withContext(Dispatchers.Default) {
                        saveRideActivityStory(ctx, ride, currentOptions())
                    }
                    busy = false
                    if (uri != null) shareRideActivityStory(ctx, uri)
                    else Toast.makeText(ctx, "Couldn't create image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

// ── Lightweight live preview while bitmap generates ──────────────────────────

@Composable
private fun LiveRoutePreview(ride: Ride, layout: StoryLayout, mode: RouteColorMode) {
    val pts = ride.points
    Canvas(Modifier.fillMaxSize().padding(24.dp)) {
        if (pts.isEmpty()) return@Canvas
        val lat0 = pts.map { it.lat }.average()
        val kx = cos(Math.toRadians(lat0)) * 111320.0
        val xs = pts.map { (it.lon - pts.first().lon) * kx }
        val ys = pts.map { -(it.lat - pts.first().lat) * 110540.0 }
        val minX = xs.minOrNull() ?: 0.0
        val maxX = xs.maxOrNull() ?: 1.0
        val minY = ys.minOrNull() ?: 0.0
        val maxY = ys.maxOrNull() ?: 1.0
        val sx = max(maxX - minX, 15.0)
        val sy = max(maxY - minY, 15.0)
        val pad = 40.0
        val scale = min((size.width - pad) / sx, (size.height * 0.65 - pad) / sy)
        val ox = (size.width - sx * scale) / 2.0 - minX * scale
        val oy = size.height * 0.12 - minY * scale

        val path = Path()
        pts.indices.forEach { i ->
            val x = (xs[i] * scale + ox).toFloat()
            val y = (ys[i] * scale + oy).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val strokeColor = when (mode) {
            RouteColorMode.WHITE -> Color.White
            RouteColorMode.BLACK -> Color(0xFF3A3A40)
            RouteColorMode.ORANGE -> Color(0xFFFF5514)
            RouteColorMode.GRADIENT -> Color(0xFF22D3EE)
        }
        drawPath(
            path,
            color = strokeColor,
            style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

// ── UI atoms ─────────────────────────────────────────────────────────────────

private fun checkerBrush() = Brush.linearGradient(
    // Approximate checker via diagonal stripes is fine for preview; real PNG is transparent
    colors = listOf(Color(0xFF1A1A1E), Color(0xFF121214))
)

@Composable
private fun SegmentedTwo(
    left: String,
    right: String,
    leftSelected: Boolean,
    onLeft: () -> Unit,
    onRight: () -> Unit
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF1C1C20))
            .padding(3.dp)
    ) {
        SegBtn(left, leftSelected, onLeft)
        SegBtn(right, !leftSelected, onRight)
    }
}

@Composable
private fun SegBtn(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 10.dp)
    ) {
        Text(
            text,
            color = if (selected) Color.Black else Color.White.copy(0.7f),
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        )
    }
}

@Composable
private fun ColorChip(
    selected: Boolean,
    color: Color = Color.Transparent,
    gradient: Boolean = false,
    label: String? = null,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .then(
                    if (gradient) Modifier.background(
                        Brush.sweepGradient(
                            listOf(
                                Color(0xFF38BDF8), Color(0xFF22D3EE),
                                Color(0xFFFACC15), Color(0xFFFB923C),
                                Color(0xFFEF4444), Color(0xFF38BDF8)
                            )
                        )
                    ) else Modifier.background(color)
                )
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) Color.White else Color.White.copy(0.25f),
                    shape = CircleShape
                )
                .clickable(onClick = onClick)
        )
        if (label != null) {
            Text(label, color = Color.White.copy(0.5f), fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun ChipButton(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Color(0xFFFF5514).copy(0.25f) else Color(0xFF1C1C20))
            .border(
                1.dp,
                if (selected) Color(0xFFFF5514) else Color.White.copy(0.12f),
                RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            text,
            color = if (selected) Color(0xFFFF5514) else Color.White.copy(0.75f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ActionBtn(label: String, icon: String, image: ImageBitmap? = null, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0xFF1C1C20)),
            contentAlignment = Alignment.Center
        ) {
            if (image != null) Image(image, contentDescription = null, modifier = Modifier.size(30.dp).clip(CircleShape))
            else Text(icon, fontSize = 20.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White.copy(0.75f), fontSize = 12.sp)
    }
}
