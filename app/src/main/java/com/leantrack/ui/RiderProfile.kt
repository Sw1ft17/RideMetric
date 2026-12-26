package com.leantrack.ui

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

data class Rider(
    val name: String = "",
    val bike: String = "",
    val accent: Int = 0xFF62B8F0.toInt(),
    val photo: Bitmap? = null
) {
    val isSet get() = name.isNotBlank() || bike.isNotBlank() || photo != null
}

/** Rider profile, kept only on this device. */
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
            bike = p.getString("bike", "").orEmpty(),
            accent = p.getInt("accent", Rider().accent),
            photo = photoFile(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        )
    }

    fun save(ctx: Context, rider: Rider) {
        val nameChanged = rider.name != current.name
        current = rider
        prefs(ctx).edit().putString("name", rider.name).putString("bike", rider.bike)
            .putInt("accent", rider.accent).apply()
        // Crew Up shows the same name.
        if (nameChanged) CrewManager.updateProfile(ctx, rider.name, CrewManager.state.value.roomCode)
    }

    /** Stores an upright, square, 512 px copy of the picked picture. */
    fun setPhoto(ctx: Context, uri: Uri): Boolean = runCatching {
        fun open() = ctx.contentResolver.openInputStream(uri)!!
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) sample *= 2
        val raw = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })!! }
        val turn = when (open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }) {
            3 -> 180f
            6 -> 90f
            8 -> 270f
            else -> 0f
        }
        val side = minOf(raw.width, raw.height)
        val square = Bitmap.createBitmap(raw, (raw.width - side) / 2, (raw.height - side) / 2, side, side,
            Matrix().apply { postRotate(turn) }, true)
        val small = Bitmap.createScaledBitmap(square, 512, 512, true)
        photoFile(ctx).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        current = current.copy(photo = small)
    }.isSuccess
}

private val accents = listOf(0xFF62B8F0, 0xFFFF5514, 0xFF5FD08A, 0xFFF8D65C, 0xFFB58CFF, 0xFFF5F6FA).map { it.toInt() }

@Composable
fun RiderProfileEditor() {
    val ctx = LocalContext.current
    val rider = RiderProfile.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !RiderProfile.setPhoto(ctx, uri)) {
            Toast.makeText(ctx, "Couldn't use that photo", Toast.LENGTH_SHORT).show()
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(Color(0xFF2A2A2E))
                    .border(3.dp, Color(rider.accent), CircleShape)
                    .clickable { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                contentAlignment = Alignment.Center
            ) {
                val photo = rider.photo
                if (photo != null) Image(photo.asImageBitmap(), "Rider photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Text("Add photo", color = LeanTrackColors.UnitLabel, fontSize = 11.sp)
            }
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
        OutlinedTextField(rider.bike, { RiderProfile.save(ctx, rider.copy(bike = it.take(28))) },
            Modifier.fillMaxWidth(), label = { Text("Bike") }, singleLine = true)
    }
}
