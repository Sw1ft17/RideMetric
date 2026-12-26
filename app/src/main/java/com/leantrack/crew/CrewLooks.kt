package com.leantrack.crew

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

/** How a crew mate wants to appear on the map. */
data class RiderLook(val accent: Int?, val photo: ImageBitmap?)

object CrewLooks {
    val byRider = mutableStateMapOf<String, RiderLook>()

    /** A small thumbnail (a few KB), so it can travel with the join message. */
    fun encode(photo: Bitmap?): String? = photo?.let {
        val out = ByteArrayOutputStream()
        Bitmap.createScaledBitmap(it, 96, 96, true).compress(Bitmap.CompressFormat.JPEG, 75, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun remember(p: CrewPresenceState) {
        // Ignore anything oversized rather than decode it.
        val photo = p.photo?.takeIf { it.length < 40_000 }?.let {
            runCatching {
                val bytes = Base64.decode(it, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        byRider[p.riderId] = RiderLook(p.accent, photo)
    }
}
