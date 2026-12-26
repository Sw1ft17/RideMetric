package com.leantrack.ui

import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.leantrack.ui.theme.LeanTrackColors
import com.leantrack.ui.theme.LocalGlassEnabled

/**
 * Lets scrolling content run under the status and navigation bars, softening it there
 * with a fade, plus a blur when Advanced Textures is on (Android 12+).
 */
@Composable
fun Modifier.edgeFade(): Modifier {
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.getTop(density)
    val bottom = WindowInsets.navigationBars.getBottom(density)
    val blur = LocalGlassEnabled.current && Build.VERSION.SDK_INT >= 31
    val content = rememberGraphicsLayer()
    val soft = rememberGraphicsLayer()
    val extra = with(density) { 14.dp.toPx() }
    return drawWithContent {
        content.record { this@drawWithContent.drawContent() }
        drawLayer(content)
        val topEnd = top + extra
        val bottomStart = size.height - bottom - extra
        if (blur) {
            soft.renderEffect = BlurEffect(28f, 28f)
            soft.record { drawLayer(content) }
            clipRect(bottom = top.toFloat()) { drawLayer(soft) }
            clipRect(top = size.height - bottom) { drawLayer(soft) }
        }
        val solid = LeanTrackColors.ScreenBackground.copy(alpha = if (blur) 0.7f else 0.95f)
        drawRect(Brush.verticalGradient(listOf(solid, Color.Transparent), 0f, topEnd), size = size.copy(height = topEnd))
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, solid), bottomStart, size.height),
            topLeft = androidx.compose.ui.geometry.Offset(0f, bottomStart),
            size = size.copy(height = size.height - bottomStart)
        )
    }
}
