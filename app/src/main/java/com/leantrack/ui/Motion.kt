@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.leantrack.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import android.os.Build
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.animateDp
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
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

/** True while a screen is mid-transition. Read it while drawing, to pause costly effects underneath. */
val LocalMoving = compositionLocalOf<() -> Boolean> { { false } }

/** [LocalMoving] for the content of this transition, including any transition it sits inside. */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun AnimatedVisibilityScope.movingState(): () -> Boolean {
    val outer = LocalMoving.current
    val own = transition
    return remember(outer, own) { { outer() || own.currentState != own.targetState } }
}

/**
 * Soft focus while something arrives or leaves: sharp when settled, blurred at either end.
 * The blur runs on a shrunken copy, so it costs a fraction of blurring the full-size content.
 * [incomingOnly] skips the outgoing side, for full screens where two blurs at once is too much.
 * Android 12+ only; off with Reduced motions or Battery saver.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun AnimatedVisibilityScope.motionBlur(max: Dp = 12.dp, incomingOnly: Boolean = false): Modifier {
    if (Build.VERSION.SDK_INT < 31 || Options.reducedMotion || Options.batterySaver) return Modifier
    val radius by transition.animateDp({ tween(280) }, label = "motionBlur") {
        when {
            it == EnterExitState.Visible -> 0.dp
            it == EnterExitState.PostExit && incomingOnly -> 0.dp
            else -> max
        }
    }
    val layer = rememberGraphicsLayer()
    return Modifier.drawWithContent {
        val px = radius.toPx()
        // Two fixed sizes only: a new size every frame would reallocate the buffer every frame.
        val shrink = if (px > 16f) 0.25f else 0.5f
        if (px < 4f || size.width < 1f || size.height < 1f) {
            drawContent()
        } else {
            layer.renderEffect = BlurEffect(px * shrink, px * shrink, TileMode.Clamp)
            layer.record(size = IntSize(ceil(size.width * shrink).toInt(), ceil(size.height * shrink).toInt())) {
                scale(shrink, shrink, pivot = Offset.Zero) { this@drawWithContent.drawContent() }
            }
            scale(1f / shrink, 1f / shrink, pivot = Offset.Zero) { drawLayer(layer) }
        }
    }
}
