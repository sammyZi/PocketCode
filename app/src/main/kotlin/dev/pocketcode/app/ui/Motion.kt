package dev.pocketcode.app.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur

/** Springs, not durations: motion that settles naturally and can be interrupted mid-flight (M3 Expressive). */
val SpatialSpring = spring<Float>(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)

/** Squashes a control slightly while pressed, then springs back. Works with any clickable sharing [source]. */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.92f): Modifier {
    val isPressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (isPressed) pressed else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pressScale",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Haze state for the content that glass surfaces blur. Null = blur off (previews, tests). */
val LocalHaze = compositionLocalOf<HazeState?> { null }

/**
 * Frosted glass: whatever scrolls underneath, blurred well past reading, under a thin tonal film so its colours
 * still come through. A thin film over a real blur is what reads as frost; a thick one just looks like a solid bar.
 */
@Composable
fun Modifier.glass(film: Float = 0.3f, tint: Color = MaterialTheme.colorScheme.surfaceContainer): Modifier {
    val cs = MaterialTheme.colorScheme
    val haze = LocalHaze.current ?: return background(tint)
    // All, not the default Behind: the chat's source sits inside the app-wide source at the same level, and Behind
    // skipped it, so nothing was blurred.
    return hazeBlur(
        HazeInput.Sources(haze, selection = dev.chrisbanes.haze.HazeSourceSelection.All),
        HazeBlurStyle {
            blurRadius(20.dp)
            noiseFactor(0f)
            backgroundColor(cs.background)
            colorEffects(listOf(dev.chrisbanes.haze.blur.HazeColorEffect.tint(tint.copy(alpha = film))))
        },
    )
}

