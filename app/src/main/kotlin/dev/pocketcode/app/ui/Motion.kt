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

/** Frosted glass: blurs whatever scrolls underneath, then lays a translucent tonal surface on top. */
@Composable
fun Modifier.glass(alpha: Float = 0.88f): Modifier {
    val tone = MaterialTheme.colorScheme.surfaceContainer
    val haze = LocalHaze.current ?: return background(tone)
    // A heavy blur under a dense tint: what scrolls beneath reads as a soft colour wash, never as text.
    return hazeBlur(HazeInput.Sources(haze), HazeBlurStyle { blurRadius(48.dp); noiseFactor(0.05f) }).background(tone.copy(alpha = alpha))
}

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }
val LocalNavScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Morphs an element between screens (for example a session title into the chat's top bar). */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.shared(key: String): Modifier {
    val shared = LocalShared.current ?: return this
    val nav = LocalNavScope.current ?: return this
    return with(shared) { this@shared.sharedBounds(rememberSharedContentState(key), nav) }
}
