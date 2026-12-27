package com.leantrack.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

/**
 * The one set of map gestures: one finger drags; two fingers zoom and twist about the map's centre,
 * wherever they land. [hold] returns a way to put the view back if a "drag" turns into a pinch.
 */
internal fun Modifier.mapGestures(
    key: Any?,
    rotation: () -> Float,
    onRotate: (Float) -> Unit,
    onZoom: (Float) -> Unit,
    onDrag: (Offset) -> Unit,
    hold: () -> (() -> Unit),
    onTouch: (Boolean) -> Unit
): Modifier = pointerInput(key) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        val restore = hold()
        var pinched = false
        var dragging = false
        var dragged = Offset.Zero
        var dragStartedAt = 0L
        // Twisting only counts once it's clearly on purpose.
        var twist = 0f
        var rawRot: Float? = null
        try {
            while (true) {
                val event = awaitPointerEvent()
                val down = event.changes.count { it.pressed }
                if (down == 0) break
                if (down >= 2) {
                    if (!pinched && dragging && event.changes.first().uptimeMillis - dragStartedAt < 250L) restore()
                    pinched = true
                    onTouch(true)
                    onZoom(event.calculateZoom())
                    val step = event.calculateRotation()
                    twist += step
                    if (rawRot == null && abs(twist) > 10f) rawRot = rotation()
                    rawRot?.let {
                        val raw = normalizeHeadingDeg(it + step)
                        rawRot = raw
                        // Gentle magnetic snap within 2° of North-up.
                        onRotate(if (abs(raw) < 2f) 0f else raw)
                    }
                    event.changes.forEach { it.consume() }
                } else if (!pinched) {
                    // After a pinch, lift both fingers before dragging.
                    val move = event.calculatePan()
                    dragged += move
                    if (!dragging && dragged.getDistance() > viewConfiguration.touchSlop) {
                        dragging = true
                        dragStartedAt = event.changes.first().uptimeMillis
                    }
                    if (dragging) {
                        onTouch(true)
                        onDrag(move)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        } finally {
            onTouch(false)
        }
    }
}
