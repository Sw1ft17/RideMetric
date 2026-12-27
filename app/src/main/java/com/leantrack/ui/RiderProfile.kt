package com.leantrack.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.ImageBitmap
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leantrack.crew.CrewManager
import com.leantrack.ui.theme.LeanTrackColors
import java.io.File
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.leantrack.ui.theme.LeanPrimaryButton
import com.leantrack.ui.theme.LeanSecondaryButton
import kotlin.math.roundToInt

data class Rider(
    val name: String = "",
    val accent: Int = 0xFF62B8F0.toInt(),
    val photo: Bitmap? = null
) {
    val isSet get() = name.isNotBlank() || photo != null
}

/** Rider profile. Stored on this device; a small copy of the photo and the colour are shared with a joined crew. */
object RiderProfile {
    var current by mutableStateOf(Rider())
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("rider_profile", Context.MODE_PRIVATE)
    private fun photoFile(ctx: Context) = File(ctx.filesDir, "rider_photo.jpg")

    fun load(ctx: Context) {
        CrewManager.init(ctx)
        val crewName = CrewManager.state.value.riderName.takeIf { it != "Rider" }.orEmpty()
        val p = prefs(ctx)
        current = Rider(
            name = p.getString("name", null) ?: crewName,
            accent = p.getInt("accent", Rider().accent),
            photo = photoFile(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        )
    }

    fun save(ctx: Context, rider: Rider) {
        val nameChanged = rider.name != current.name
        current = rider
        prefs(ctx).edit().putString("name", rider.name).remove("bike")
            .putInt("accent", rider.accent).apply()
        // Crew Up shows the same name.
        if (nameChanged) CrewManager.updateProfile(ctx, rider.name, CrewManager.state.value.roomCode)
    }

    /** Decodes the picked picture upright, at most about 2048 px, ready for cropping. */
    fun readPhoto(ctx: Context, uri: Uri): Bitmap? = runCatching {
        fun open() = ctx.contentResolver.openInputStream(uri)!!
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        val raw = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })!! }
        val turn = when (open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }) {
            3 -> 180f
            6 -> 90f
            8 -> 270f
            else -> 0f
        }
        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(turn) }, true)
    }.getOrNull()

    /** Saves the chosen square as a 512 px profile photo. */
    fun savePhoto(ctx: Context, source: Bitmap, left: Int, top: Int, side: Int): Boolean = runCatching {
        val s = side.coerceIn(1, minOf(source.width, source.height))
        val square = Bitmap.createBitmap(source, left.coerceIn(0, source.width - s), top.coerceIn(0, source.height - s), s, s)
        val small = Bitmap.createScaledBitmap(square, 512, 512, true)
        photoFile(ctx).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        current = current.copy(photo = small)
    }.isSuccess
}

/** Full-screen cropper: drag to move, pinch to zoom; the circle is what gets kept. */
@Composable
private fun CropDialog(source: Bitmap, onCancel: () -> Unit, onDone: (Int, Int, Int) -> Unit) {
    var view by remember { mutableFloatStateOf(0f) }
    var zoom by remember(source) { mutableFloatStateOf(1f) }
    var pan by remember(source) { mutableStateOf(Offset.Zero) }
    val image = remember(source) { source.asImageBitmap() }
    fun scale() = view / minOf(source.width, source.height) * zoom

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(LeanTrackColors.ScreenBackground).safeDrawingPadding().padding(20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Drag and pinch to crop", color = LeanTrackColors.CrispWhite, fontSize = 16.sp)
            Spacer(Modifier.height(20.dp))
            Canvas(
                Modifier.fillMaxWidth().aspectRatio(1f).clipToBounds()
                    .onSizeChanged { view = it.width.toFloat() }
                    .pointerInput(source) {
                        detectTransformGestures { _, move, pinch, _ ->
                            val next = (zoom * pinch).coerceIn(1f, 5f)
                            val grown = pan * (next / zoom) + move
                            zoom = next
                            val maxX = ((source.width * scale() - view) / 2f).coerceAtLeast(0f)
                            val maxY = ((source.height * scale() - view) / 2f).coerceAtLeast(0f)
                            pan = Offset(grown.x.coerceIn(-maxX, maxX), grown.y.coerceIn(-maxY, maxY))
                        }
                    }
            ) {
                val k = scale()
                val w = source.width * k
                val h = source.height * k
                drawImage(
                    image,
                    dstOffset = IntOffset(((size.width - w) / 2f + pan.x).roundToInt(), ((size.height - h) / 2f + pan.y).roundToInt()),
                    dstSize = IntSize(w.roundToInt(), h.roundToInt())
                )
                // Dim everything outside the circle.
                val outside = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addOval(Rect(Offset.Zero, size))
                }
                drawPath(outside, Color.Black.copy(alpha = 0.65f))
                drawCircle(Color.White, size.minDimension / 2f, style = Stroke(2.dp.toPx()))
            }
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LeanSecondaryButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
                LeanPrimaryButton(onClick = {
                    val k = scale()
                    if (k > 0f) {
                        val side = view / k
                        onDone(
                            ((source.width - side) / 2f - pan.x / k).roundToInt(),
                            ((source.height - side) / 2f - pan.y / k).roundToInt(),
                            side.roundToInt()
                        )
                    }
                }, modifier = Modifier.weight(1f)) { Text("Use photo") }
            }
        }
    }
}

private val accents = listOf(0xFF62B8F0, 0xFFFF5514, 0xFF5FD08A, 0xFFF8D65C, 0xFFB58CFF, 0xFFF5F6FA).map { it.toInt() }

/** The one round profile picture, used in Settings and Crew Up: photo or initial inside a ring of the rider's colour. */
@Composable
internal fun RiderAvatar(photo: ImageBitmap?, name: String, accent: Color, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(accent).border(maxOf(2.dp, size * 0.04f), accent, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (photo != null) Image(photo, "Rider photo", Modifier.fillMaxSize().padding(maxOf(2.dp, size * 0.04f)).clip(CircleShape), contentScale = ContentScale.Crop)
        else Text(name.trim().take(1).uppercase().ifBlank { "R" }, color = LeanTrackColors.ScreenBackground,
            fontSize = (size.value * 0.38f).sp, fontWeight = FontWeight.Black)
    }
}

@Composable
fun RiderProfileEditor() {
    val ctx = LocalContext.current
    val rider = RiderProfile.current
    var cropping by remember { mutableStateOf<Bitmap?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            cropping = RiderProfile.readPhoto(ctx, uri)
            if (cropping == null) Toast.makeText(ctx, "Couldn't use that photo", Toast.LENGTH_SHORT).show()
        }
    }
    cropping?.let { source ->
        CropDialog(source, onCancel = { cropping = null }) { left, top, side ->
            if (!RiderProfile.savePhoto(ctx, source, left, top, side)) {
                Toast.makeText(ctx, "Couldn't save that photo", Toast.LENGTH_SHORT).show()
            }
            cropping = null
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RiderAvatar(rider.photo?.asImageBitmap(), rider.name, Color(rider.accent), 72.dp,
                Modifier.clickable { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
            Spacer(Modifier.width(16.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                accents.forEach { a ->
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Color(a))
                            .border(if (a == rider.accent) 3.dp else 0.dp, if (a == rider.accent) Color.White else Color.Transparent, CircleShape)
                            .clickable { RiderProfile.save(ctx, rider.copy(accent = a)) }
                    )
                }
            }
        }
        OutlinedTextField(rider.name, { RiderProfile.save(ctx, rider.copy(name = it.take(24))) },
            Modifier.fillMaxWidth(), label = { Text("Rider name") }, singleLine = true)
    }
}
