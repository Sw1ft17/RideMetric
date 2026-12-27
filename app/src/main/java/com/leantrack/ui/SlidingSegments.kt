package com.leantrack.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.leantrack.Options
import kotlinx.coroutines.launch

/** A row of choices with one highlight that slides, and resizes, onto the selected one. */
@Composable
internal fun SlidingSegments(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    track: Color,
    thumb: Color,
    selectedText: Color,
    idleText: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight,
    segmentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    // Where each choice sits, as (left, width) in pixels.
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val left = remember { Animatable(0f) }
    val width = remember { Animatable(0f) }
    val target = bounds[selected]
    LaunchedEffect(target) {
        val (x, w) = target ?: return@LaunchedEffect
        // Appear in place the first time, slide after that.
        if (width.value == 0f || Options.reducedMotion) {
            left.snapTo(x)
            width.snapTo(w)
        } else {
            launch { left.animateTo(x, spring(dampingRatio = 0.78f, stiffness = 450f)) }
            width.animateTo(w, spring(dampingRatio = 0.9f, stiffness = 450f))
        }
    }
    Row(
        modifier
            .clip(CircleShape)
            .background(track)
            .padding(3.dp)
            .drawBehind {
                drawRoundRect(thumb, Offset(left.value, 0f), Size(width.value, size.height), CornerRadius(size.height / 2f))
            },
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val color by animateColorAsState(if (i == selected) selectedText else idleText, tween(220), label = "segment")
            Box(
                Modifier
                    .onPlaced { bounds[i] = it.positionInParent().x to it.size.width.toFloat() }
                    .clip(CircleShape)
                    .clickable { onSelect(i) }
                    .padding(segmentPadding)
            ) { Text(label, color = color, fontSize = fontSize, fontWeight = fontWeight) }
        }
    }
}
