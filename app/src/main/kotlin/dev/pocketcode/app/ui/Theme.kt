package dev.pocketcode.app.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.pocketcode.app.R
import dev.pocketcode.app.ThemeMode

// Parchment and ink: a warm off-white page, near-black text, one lake-blue accent and soft pastels, flat cards with a
// hairline ash border. Container roles step a few shades off the page so cards still show without shadows.
private val PaperLight = lightColorScheme(
    primary = Color(0xFF2B59D1),
    onPrimary = Color(0xFFF6F3F1),
    primaryContainer = Color(0xFFCFDAF5),
    onPrimaryContainer = Color(0xFF173B95),
    secondary = Color(0xFF4E4D4D),
    onSecondary = Color(0xFFF6F3F1),
    secondaryContainer = Color(0xFFE6E1DE),
    onSecondaryContainer = Color(0xFF242424),
    tertiary = Color(0xFFB0501F),
    onTertiary = Color(0xFFF6F3F1),
    tertiaryContainer = Color(0xFFFFDCCF),
    onTertiaryContainer = Color(0xFF5C2410),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFADAD5),
    onErrorContainer = Color(0xFF7A140D),
    background = Color(0xFFF6F3F1),
    onBackground = Color(0xFF242424),
    surface = Color(0xFFF6F3F1),
    onSurface = Color(0xFF242424),
    surfaceVariant = Color(0xFFE6E1DE),
    onSurfaceVariant = Color(0xFF4E4D4D),
    outline = Color(0xFF797776),
    outlineVariant = Color(0xFFCECAC8),
    inverseSurface = Color(0xFF242424),
    inverseOnSurface = Color(0xFFF6F3F1),
    inversePrimary = Color(0xFFA0B5EB),
    surfaceTint = Color(0xFFF6F3F1),
    surfaceDim = Color(0xFFE3DEDB),
    surfaceBright = Color(0xFFF6F3F1),
    surfaceContainerLowest = Color(0xFFFCFBFA),
    surfaceContainerLow = Color(0xFFF0ECE9),
    surfaceContainer = Color(0xFFEBE7E4),
    surfaceContainerHigh = Color(0xFFE6E1DE),
    surfaceContainerHighest = Color(0xFFDEDAD7),
)

// Dark: warm near-black, parchment text, the pastel sky blue as the accent so it keeps its contrast.
private val PaperDark = darkColorScheme(
    primary = Color(0xFFA0B5EB),
    onPrimary = Color(0xFF0F2257),
    primaryContainer = Color(0xFF2B59D1),
    onPrimaryContainer = Color(0xFFF6F3F1),
    secondary = Color(0xFFCECAC8),
    onSecondary = Color(0xFF242424),
    secondaryContainer = Color(0xFF343130),
    onSecondaryContainer = Color(0xFFF6F3F1),
    tertiary = Color(0xFFFF9473),
    onTertiary = Color(0xFF3A1206),
    tertiaryContainer = Color(0xFF5C2A18),
    onTertiaryContainer = Color(0xFFFFDCCF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5E1A14),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF161514),
    onBackground = Color(0xFFF6F3F1),
    surface = Color(0xFF161514),
    onSurface = Color(0xFFF6F3F1),
    surfaceVariant = Color(0xFF2A2827),
    onSurfaceVariant = Color(0xFFA7A4A3),
    outline = Color(0xFF797776),
    outlineVariant = Color(0xFF3A3836),
    inverseSurface = Color(0xFFF6F3F1),
    inverseOnSurface = Color(0xFF242424),
    inversePrimary = Color(0xFF2B59D1),
    surfaceTint = Color(0xFF161514),
    surfaceDim = Color(0xFF161514),
    surfaceBright = Color(0xFF343130),
    surfaceContainerLowest = Color(0xFF100F0F),
    surfaceContainerLow = Color(0xFF1C1B1A),
    surfaceContainer = Color(0xFF211F1E),
    surfaceContainerHigh = Color(0xFF2A2827),
    surfaceContainerHighest = Color(0xFF343130),
)

/**
 * The pastels (sky, mint, coral, gold and friends), for colour that means something: each project gets one, and status
 * reads at a glance (mint working, gold waiting on you). Light theme uses deeper shades so they hold up on parchment.
 */
object Aurora {
    private val dark = listOf(0xFFA0B5EB, 0xFF8EE3B5, 0xFFFF9473, 0xFFECDA98, 0xFFC4AEF0, 0xFFF5A45B, 0xFF8FD0D8, 0xFFF08DA0).map(::Color)
    private val light = listOf(0xFF2B59D1, 0xFF2E7D55, 0xFFC2502B, 0xFF8A6D12, 0xFF7048B8, 0xFFB35A00, 0xFF237A85, 0xFFB23A57).map(::Color)
    private val isDark @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f

    /** The same colour for a project every time, on every screen. */
    @Composable fun of(key: String): Color = (if (isDark) dark else light)[Math.floorMod(key.lowercase().hashCode(), dark.size)]
    val working @Composable get() = if (isDark) Color(0xFF8EE3B5) else Color(0xFF2E7D55)
    val waiting @Composable get() = if (isDark) Color(0xFFECDA98) else Color(0xFF8A6D12)
}

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, weights: List<FontWeight>) = FontFamily(
    weights.map { Font(res, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)

/** The bottom dock's warm film: a peach glow on parchment, a warm brown on dark, like the light at the page's top. */
val DockWarm @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF3A2A21) else Color(0xFFF8E2CC)

/** JetBrains Mono for all text, titles included (SIL OFL, see /licenses). */
val Mono = variable(R.font.jetbrains_mono, listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold))

private val PocketType = Typography().run {
    fun TextStyle.title() = copy(fontFamily = Mono, fontWeight = FontWeight.Medium, letterSpacing = (-0.03).em)
    fun TextStyle.mono(w: FontWeight = FontWeight.Normal, size: Int? = null, line: Int? = null, track: Double = -0.02) = copy(
        fontFamily = Mono, fontWeight = w, letterSpacing = track.em,
        fontSize = size?.sp ?: fontSize, lineHeight = line?.sp ?: lineHeight,
    )
    copy(
        displayLarge = displayLarge.title(), displayMedium = displayMedium.title(), displaySmall = displaySmall.title(),
        headlineLarge = headlineLarge.title(), headlineMedium = headlineMedium.title(), headlineSmall = headlineSmall.title(),
        titleLarge = titleLarge.title().copy(fontSize = 21.sp, lineHeight = 28.sp),
        titleMedium = titleMedium.title().copy(fontSize = 16.sp, lineHeight = 22.sp),
        titleSmall = titleSmall.mono(FontWeight.Medium),
        // Monospace runs wide, so body text sits a step under Material's sizes.
        bodyLarge = bodyLarge.mono(size = 15, line = 22, track = -0.025), bodyMedium = bodyMedium.mono(size = 14, line = 20),
        bodySmall = bodySmall.mono(size = 12, line = 17),
        labelLarge = labelLarge.mono(FontWeight.Medium), labelMedium = labelMedium.mono(), labelSmall = labelSmall.mono(track = -0.01),
    )
}

/** Soft and round: pill buttons (Material's default), big friendly cards and sheets. */
private val PocketShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(40.dp),
)

/** 8 dp spacing scale (M3 2026 layout guidance). */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 16.dp
    val l = 24.dp
    val maxContent = 840.dp
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
/** Parchment by default; wallpaper-based dynamic color on Android 12+ when the user turns it on. */
@Composable
fun PocketTheme(mode: ThemeMode = ThemeMode.SYSTEM, dynamic: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> PaperDark
        else -> PaperLight
    }
    // Status and nav bar icons follow the app's theme, not the phone's: dark icons on a light app and vice versa.
    // A nested theme (the always-dark onboarding) puts back what it found when it leaves.
    val view = LocalView.current
    DisposableEffect(view, dark) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val bars = WindowCompat.getInsetsController(window, view)
        val status = bars.isAppearanceLightStatusBars
        val nav = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
        onDispose {
            bars.isAppearanceLightStatusBars = status
            bars.isAppearanceLightNavigationBars = nav
        }
    }
    MaterialTheme(colorScheme = scheme, typography = PocketType, shapes = PocketShapes, motionScheme = MotionScheme.expressive()) {
        // Text outside a Surface reads LocalContentColor, which defaults to black; make it the theme's text colour.
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
