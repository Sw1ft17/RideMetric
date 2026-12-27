package com.leantrack.ui

import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.LocalGlassEnabled

/** Blur strength in dp, and how far into the band it reaches: stronger blurs stay nearer the screen edge. */
private val LEVELS = listOf(3.dp to 1f, 8.dp to 0.72f, 18.dp to 0.46f)

/**
 * Lets scrolling content run under the status and navigation bars, softening it there
 * with a fade, plus a blur when Advanced Textures is on (Android 12+). The blur builds up
 * gradually towards the screen edge, so there is no line where it starts.
 */
@Composable
fun Modifier.edgeFade(): Modifier {
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.getTop(density)
    val bottom = WindowInsets.navigationBars.getBottom(density)
    val blur = LocalGlassEnabled.current && Build.VERSION.SDK_INT >= 31
    val content = rememberGraphicsLayer()
    // A blurred copy and its faded version, for each level at each edge.
    val blurred = List(LEVELS.size * 2) { rememberGraphicsLayer() }
    val faded = List(LEVELS.size * 2) { rememberGraphicsLayer() }
    val reach = with(density) { 36.dp.toPx() }
    val moving = LocalMoving.current
    return drawWithContent {
        // Six blur passes are too much to repeat mid-transition; the plain fade stands in.
        val soften = blur && !moving()
        if (soften) {
            content.record { this@drawWithContent.drawContent() }
            drawLayer(content)
        } else {
            drawContent()
        }
        for (edge in 0..1) {
            val atTop = edge == 0
            val band = (if (atTop) top else bottom) + reach
            if (soften) LEVELS.forEachIndexed { level, (radius, share) ->
                val height = (band * share).toInt()
                if (height <= 0) return@forEachIndexed
                val from = if (atTop) 0f else size.height - height
                val area = IntSize(size.width.toInt(), height)
                val soft = blurred[edge * LEVELS.size + level]
                val masked = faded[edge * LEVELS.size + level]
                soft.renderEffect = BlurEffect(radius.toPx(), radius.toPx())
                soft.record(size = area) { translate(top = -from) { drawLayer(content) } }
                masked.compositingStrategy = CompositingStrategy.Offscreen
                masked.record(size = area) {
                    drawLayer(soft)
                    // Solid at the screen edge, easing to nothing at the inner end.
                    val stops = arrayOf(0f to Color.Black, 0.4f to Color.Black.copy(alpha = 0.85f),
                        0.75f to Color.Black.copy(alpha = 0.3f), 1f to Color.Transparent)
                    drawRect(
                        if (atTop) Brush.verticalGradient(*stops)
                        else Brush.verticalGradient(*stops, startY = this.size.height, endY = 0f),
                        blendMode = BlendMode.DstIn
                    )
                }
                translate(top = from) { drawLayer(masked) }
            }
            val tint = LeanTrackColors.ScreenBackground
            val strength = if (blur) 0.75f else 0.95f
            val shade = arrayOf(0f to tint.copy(alpha = strength), 0.35f to tint.copy(alpha = strength * 0.7f),
                0.7f to tint.copy(alpha = strength * 0.22f), 1f to tint.copy(alpha = 0f))
            val start = if (atTop) 0f else size.height
            val end = if (atTop) band else size.height - band
            drawRect(
                Brush.verticalGradient(*shade, startY = start, endY = end),
                topLeft = Offset(0f, if (atTop) 0f else size.height - band),
                size = size.copy(height = band)
            )
        }
    }
}
