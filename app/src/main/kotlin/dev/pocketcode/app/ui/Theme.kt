package dev.pocketcode.app.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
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
import androidx.core.view.WindowCompat
import dev.pocketcode.app.R
import dev.pocketcode.app.ThemeMode

// Nord (nordtheme.com): accents and light surfaces are the official hex values; the container
// roles in between come from material-color-utilities.
private val NordLight = lightColorScheme(
    primary = Color(0xFF5E81AC),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD2E4FF),
    onPrimaryContainer = Color(0xFF234970),
    secondary = Color(0xFF81A1C1),
    onSecondary = Color(0xFF2E3440),
    secondaryContainer = Color(0xFFCEE5FF),
    onSecondaryContainer = Color(0xFF294965),
    tertiary = Color(0xFFB48EAD),
    onTertiary = Color(0xFF2E3440),
    tertiaryContainer = Color(0xFFFFD7F6),
    onTertiaryContainer = Color(0xFF5B3D57),
    error = Color(0xFFBF616A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFECEFF4),
    onBackground = Color(0xFF2E3440),
    surface = Color(0xFFECEFF4),
    onSurface = Color(0xFF2E3440),
    surfaceVariant = Color(0xFFCFD6E3),
    onSurfaceVariant = Color(0xFF4C566A),
    outline = Color(0xFF7B88A1),
    outlineVariant = Color(0xFFD8DEE9),
    inverseSurface = Color(0xFF2D3135),
    inverseOnSurface = Color(0xFFEEF1F6),
    inversePrimary = Color(0xFFA6C9F8),
    surfaceDim = Color(0xFFECEFF4),
    surfaceBright = Color(0xFFECEFF4),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    // A step off the #ECEFF4 background, so cards and tool rows show on the light theme.
    surfaceContainerLow = Color(0xFFE5E9F0),
    surfaceContainer = Color(0xFFDFE4EC),
    surfaceContainerHigh = Color(0xFFD8DEE9),
    surfaceContainerHighest = Color(0xFFCFD6E3),
)

// Dark: a true black canvas; cards step up through Nord's cool polar-night tones.
private val NordDark = darkColorScheme(
    primary = Color(0xFF88C0D0),
    onPrimary = Color(0xFF242933),
    primaryContainer = Color(0xFF1F3A45),
    onPrimaryContainer = Color(0xFFB3ECFC),
    secondary = Color(0xFF81A1C1),
    onSecondary = Color(0xFF242933),
    secondaryContainer = Color(0xFF263445),
    onSecondaryContainer = Color(0xFFCEE5FF),
    tertiary = Color(0xFFB48EAD),
    onTertiary = Color(0xFF242933),
    tertiaryContainer = Color(0xFF3E2F3C),
    onTertiaryContainer = Color(0xFFFFD7F6),
    error = Color(0xFFBF616A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF4A2226),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFECEFF4),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFECEFF4),
    surfaceVariant = Color(0xFF2E3440),
    onSurfaceVariant = Color(0xFFA9B2C3),
    outline = Color(0xFF4C566A),
    outlineVariant = Color(0xFF262B35),
    inverseSurface = Color(0xFFECEFF4),
    inverseOnSurface = Color(0xFF2E3440),
    inversePrimary = Color(0xFF2B6674),
    surfaceDim = Color(0xFF000000),
    surfaceBright = Color(0xFF2E3440),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0C0E12),
    surfaceContainer = Color(0xFF13161C),
    surfaceContainerHigh = Color(0xFF1B1F27),
    surfaceContainerHighest = Color(0xFF242933),
)

/**
 * Nord's aurora and frost accents, for colour that means something: each project gets one, and status reads at a
 * glance (green working, yellow waiting on you). Light theme uses deeper shades so they hold up on pale grey.
 */
object Aurora {
    private val dark = listOf(0xFF88C0D0, 0xFFA3BE8C, 0xFFD08770, 0xFFB48EAD, 0xFF8FBCBB, 0xFFEBCB8B, 0xFF81A1C1, 0xFFBF616A).map(::Color)
    private val light = listOf(0xFF3F7F94, 0xFF5E7F45, 0xFFB0603F, 0xFF8A5F84, 0xFF3F8A87, 0xFF9A7A22, 0xFF4F6F96, 0xFFA8434E).map(::Color)
    private val isDark @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f

    /** The same colour for a project every time, on every screen. */
    @Composable fun of(key: String): Color = (if (isDark) dark else light)[Math.floorMod(key.lowercase().hashCode(), dark.size)]
    val working @Composable get() = if (isDark) Color(0xFFA3BE8C) else Color(0xFF4F7A3A)
    val waiting @Composable get() = if (isDark) Color(0xFFEBCB8B) else Color(0xFF94701A)
}

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: FontWeight) = FontFamily(
    weights.map { Font(res, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)

/** Plus Jakarta Sans and Geist Mono, both SIL OFL (see /licenses). */
val Sans = variable(R.font.plus_jakarta_sans, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
val Mono = variable(R.font.geist_mono, FontWeight.Normal, FontWeight.Medium, FontWeight.Bold)

private val PocketType = Typography().run {
    fun TextStyle.sans(w: FontWeight? = null) = copy(fontFamily = Sans, fontWeight = w ?: fontWeight)
    copy(
        displayLarge = displayLarge.sans(), displayMedium = displayMedium.sans(), displaySmall = displaySmall.sans(),
        headlineLarge = headlineLarge.sans(FontWeight.SemiBold), headlineMedium = headlineMedium.sans(FontWeight.SemiBold),
        headlineSmall = headlineSmall.sans(FontWeight.SemiBold),
        titleLarge = titleLarge.sans(FontWeight.SemiBold), titleMedium = titleMedium.sans(FontWeight.SemiBold), titleSmall = titleSmall.sans(),
        bodyLarge = bodyLarge.sans(), bodyMedium = bodyMedium.sans(), bodySmall = bodySmall.sans(),
        labelLarge = labelLarge.sans(FontWeight.SemiBold), labelMedium = labelMedium.sans(), labelSmall = labelSmall.sans(),
    )
}

/** 8 dp spacing scale (M3 2026 layout guidance). */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 16.dp
    val l = 24.dp
    val maxContent = 840.dp
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
/** Nord by default; wallpaper-based dynamic color on Android 12+ when the user turns it on. */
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
        dark -> NordDark
        else -> NordLight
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
    MaterialTheme(colorScheme = scheme, typography = PocketType, motionScheme = MotionScheme.expressive()) {
        // Text outside a Surface reads LocalContentColor, which defaults to black; make it the theme's text colour.
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
