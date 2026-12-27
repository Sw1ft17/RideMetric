@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.leantrack.ui

import android.os.Build
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.animateDp
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.leantrack.Options
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp

val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalScreenScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

private val morphSpring = BoundsTransform { _, _ ->
    spring(dampingRatio = 0.86f, stiffness = 380f, visibilityThreshold = Rect.VisibilityThreshold)
}

/**
 * Container transform: give a button and the screen it opens the same [key], and the button
 * grows into the screen (and the screen shrinks back into it). Put it first in the chain.
 */
@Composable
fun Modifier.morph(key: String, corner: Dp): Modifier {
    if (Options.reducedMotion) return this
    val shared = LocalSharedScope.current ?: return this
    val screen = LocalScreenScope.current ?: return this
    return with(shared) {
        this@morph.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = screen,
            enter = fadeIn(tween(240, delayMillis = 60)),
            exit = fadeOut(tween(140)),
            boundsTransform = morphSpring,
            resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(corner))
        )
    }
}

/**
 * Soft focus while something arrives or leaves: sharp when settled, blurred at either end.
 * Android 12+ only; off with Reduced motions or Battery saver.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun AnimatedVisibilityScope.motionBlur(max: Dp = 16.dp): Modifier {
    if (Build.VERSION.SDK_INT < 31 || Options.reducedMotion || Options.batterySaver) return Modifier
    val radius by transition.animateDp({ tween(300) }, label = "motionBlur") {
        if (it == EnterExitState.Visible) 0.dp else max
    }
    return Modifier.graphicsLayer {
        val px = radius.toPx()
        renderEffect = if (px > 0.5f) BlurEffect(px, px, TileMode.Clamp) else null
    }
}
