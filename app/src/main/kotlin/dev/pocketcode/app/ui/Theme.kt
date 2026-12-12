package dev.pocketcode.app.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import dev.pocketcode.app.Palette
import dev.pocketcode.app.R
import dev.pocketcode.app.ThemeMode
import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

// Generated with material-color-utilities (SchemeTonalSpot) from seed #2F6B5B: a calm terminal green, not a stock purple.
private val PocketLight = lightColorScheme(
    primary = Color(0xFF0F6B57), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFA2F2D9), onPrimaryContainer = Color(0xFF005141),
    secondary = Color(0xFF4B635B), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFCDE9DE), onSecondaryContainer = Color(0xFF344C44),
    tertiary = Color(0xFF416277), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFC5E7FF), onTertiaryContainer = Color(0xFF294B5E),
    error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF5FBF7), onBackground = Color(0xFF171D1B), surface = Color(0xFFF5FBF7), onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFDBE5DF), onSurfaceVariant = Color(0xFF3F4945), outline = Color(0xFF6F7975), outlineVariant = Color(0xFFBFC9C4),
    inverseSurface = Color(0xFF2B322F), inverseOnSurface = Color(0xFFECF2EE), inversePrimary = Color(0xFF86D6BE),
    surfaceDim = Color(0xFFD5DBD7), surfaceBright = Color(0xFFF5FBF7), surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF5F1), surfaceContainer = Color(0xFFE9EFEB), surfaceContainerHigh = Color(0xFFE3EAE5),
    surfaceContainerHighest = Color(0xFFDEE4E0),
)

private val PocketDark = darkColorScheme(
    primary = Color(0xFF86D6BE), onPrimary = Color(0xFF00382C), primaryContainer = Color(0xFF005141), onPrimaryContainer = Color(0xFFA2F2D9),
    secondary = Color(0xFFB2CCC2), onSecondary = Color(0xFF1D352E), secondaryContainer = Color(0xFF344C44), onSecondaryContainer = Color(0xFFCDE9DE),
    tertiary = Color(0xFFA9CBE3), onTertiary = Color(0xFF0E3446), tertiaryContainer = Color(0xFF294B5E), onTertiaryContainer = Color(0xFFC5E7FF),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1512), onBackground = Color(0xFFDEE4E0), surface = Color(0xFF0F1512), onSurface = Color(0xFFDEE4E0),
    surfaceVariant = Color(0xFF3F4945), onSurfaceVariant = Color(0xFFBFC9C4), outline = Color(0xFF89938E), outlineVariant = Color(0xFF3F4945),
    inverseSurface = Color(0xFFDEE4E0), inverseOnSurface = Color(0xFF2B322F), inversePrimary = Color(0xFF0F6B57),
    surfaceDim = Color(0xFF0F1512), surfaceBright = Color(0xFF343B38), surfaceContainerLowest = Color(0xFF090F0D),
    surfaceContainerLow = Color(0xFF171D1B), surfaceContainer = Color(0xFF1B211F), surfaceContainerHigh = Color(0xFF252B29),
    surfaceContainerHighest = Color(0xFF303634),
)

// Catppuccin, Rosé Pine and Nord: accents and surfaces are the palettes' official hex values,
// the in-between container roles come from material-color-utilities.
private val CatppuccinLight = lightColorScheme(
    primary = Color(0xFF8839EF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEDDCFF),
    onPrimaryContainer = Color(0xFF6100BE),
    secondary = Color(0xFF1E66F5),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBE1FF),
    onSecondaryContainer = Color(0xFF003EA6),
    tertiary = Color(0xFFFE640B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDBCD),
    onTertiaryContainer = Color(0xFF7E2C00),
    error = Color(0xFFD20F39),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFEFF1F5),
    onBackground = Color(0xFF4C4F69),
    surface = Color(0xFFEFF1F5),
    onSurface = Color(0xFF4C4F69),
    surfaceVariant = Color(0xFFCCD0DA),
    onSurfaceVariant = Color(0xFF6C6F85),
    outline = Color(0xFF9CA0B0),
    outlineVariant = Color(0xFFBCC0CC),
    inverseSurface = Color(0xFF2D3134),
    inverseOnSurface = Color(0xFFEFF1F5),
    inversePrimary = Color(0xFFD7BAFF),
    surfaceDim = Color(0xFFE6E9EF),
    surfaceBright = Color(0xFFEFF1F5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFE6E9EF),
    surfaceContainer = Color(0xFFE6E9EF),
    surfaceContainerHigh = Color(0xFFDCE0E8),
    surfaceContainerHighest = Color(0xFFCCD0DA),
)

private val CatppuccinDark = darkColorScheme(
    primary = Color(0xFFCBA6F7),
    onPrimary = Color(0xFF11111B),
    primaryContainer = Color(0xFF57377F),
    onPrimaryContainer = Color(0xFFEEDBFF),
    secondary = Color(0xFF89B4FA),
    onSecondary = Color(0xFF11111B),
    secondaryContainer = Color(0xFF0E4685),
    onSecondaryContainer = Color(0xFFD5E3FF),
    tertiary = Color(0xFFFAB387),
    onTertiary = Color(0xFF11111B),
    tertiaryContainer = Color(0xFF6B3A18),
    onTertiaryContainer = Color(0xFFFFDBC8),
    error = Color(0xFFF38BA8),
    onError = Color(0xFF11111B),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1E1E2E),
    onBackground = Color(0xFFCDD6F4),
    surface = Color(0xFF1E1E2E),
    onSurface = Color(0xFFCDD6F4),
    surfaceVariant = Color(0xFF45475A),
    onSurfaceVariant = Color(0xFFA6ADC8),
    outline = Color(0xFF6C7086),
    outlineVariant = Color(0xFF45475A),
    inverseSurface = Color(0xFFE3E0F7),
    inverseOnSurface = Color(0xFF2F2F40),
    inversePrimary = Color(0xFF704F98),
    surfaceDim = Color(0xFF181825),
    surfaceBright = Color(0xFF1E1E2E),
    surfaceContainerLowest = Color(0xFF11111B),
    surfaceContainerLow = Color(0xFF181825),
    surfaceContainer = Color(0xFF181825),
    surfaceContainerHigh = Color(0xFF313244),
    surfaceContainerHighest = Color(0xFF45475A),
)

private val RosePineLight = lightColorScheme(
    primary = Color(0xFFD7827E),
    onPrimary = Color(0xFF464261),
    primaryContainer = Color(0xFFFFDAD7),
    onPrimaryContainer = Color(0xFF743231),
    secondary = Color(0xFF907AA9),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEEDBFF),
    onSecondaryContainer = Color(0xFF513E69),
    tertiary = Color(0xFF286983),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBEE9FF),
    onTertiaryContainer = Color(0xFF004D65),
    error = Color(0xFFB4637A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFFAF4ED),
    onBackground = Color(0xFF464261),
    surface = Color(0xFFFAF4ED),
    onSurface = Color(0xFF464261),
    surfaceVariant = Color(0xFFDFDAD9),
    onSurfaceVariant = Color(0xFF797593),
    outline = Color(0xFF9893A5),
    outlineVariant = Color(0xFFDFDAD9),
    inverseSurface = Color(0xFF32302C),
    inverseOnSurface = Color(0xFFF6F0E9),
    inversePrimary = Color(0xFFFFB3AF),
    surfaceDim = Color(0xFFFFFAF3),
    surfaceBright = Color(0xFFFAF4ED),
    surfaceContainerLowest = Color(0xFFFFFAF3),
    surfaceContainerLow = Color(0xFFFFFAF3),
    surfaceContainer = Color(0xFFF2E9E1),
    surfaceContainerHigh = Color(0xFFF4EDE8),
    surfaceContainerHighest = Color(0xFFDFDAD9),
)

private val RosePineDark = darkColorScheme(
    primary = Color(0xFFEBBCBA),
    onPrimary = Color(0xFF13111E),
    primaryContainer = Color(0xFF5F3E3D),
    onPrimaryContainer = Color(0xFFFFDAD8),
    secondary = Color(0xFFC4A7E7),
    onSecondary = Color(0xFF13111E),
    secondaryContainer = Color(0xFF543B73),
    onSecondaryContainer = Color(0xFFEEDCFF),
    tertiary = Color(0xFF9CCFD8),
    onTertiary = Color(0xFF13111E),
    tertiaryContainer = Color(0xFF174E55),
    onTertiaryContainer = Color(0xFFB8EBF5),
    error = Color(0xFFEB6F92),
    onError = Color(0xFF13111E),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF191724),
    onBackground = Color(0xFFE0DEF4),
    surface = Color(0xFF191724),
    onSurface = Color(0xFFE0DEF4),
    surfaceVariant = Color(0xFF403D52),
    onSurfaceVariant = Color(0xFF908CAA),
    outline = Color(0xFF6E6A86),
    outlineVariant = Color(0xFF403D52),
    inverseSurface = Color(0xFFE5E0F3),
    inverseOnSurface = Color(0xFF312F3D),
    inversePrimary = Color(0xFF7A5554),
    surfaceDim = Color(0xFF1F1D2E),
    surfaceBright = Color(0xFF191724),
    surfaceContainerLowest = Color(0xFF13111E),
    surfaceContainerLow = Color(0xFF1F1D2E),
    surfaceContainer = Color(0xFF1F1D2E),
    surfaceContainerHigh = Color(0xFF26233A),
    surfaceContainerHighest = Color(0xFF403D52),
)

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
    surfaceContainerLow = Color(0xFFECEFF4),
    surfaceContainer = Color(0xFFE5E9F0),
    surfaceContainerHigh = Color(0xFFD8DEE9),
    surfaceContainerHighest = Color(0xFFCFD6E3),
)

private val NordDark = darkColorScheme(
    primary = Color(0xFF88C0D0),
    onPrimary = Color(0xFF242933),
    primaryContainer = Color(0xFF094E5C),
    onPrimaryContainer = Color(0xFFB3ECFC),
    secondary = Color(0xFF81A1C1),
    onSecondary = Color(0xFF242933),
    secondaryContainer = Color(0xFF294965),
    onSecondaryContainer = Color(0xFFCEE5FF),
    tertiary = Color(0xFFB48EAD),
    onTertiary = Color(0xFF242933),
    tertiaryContainer = Color(0xFF5B3D57),
    onTertiaryContainer = Color(0xFFFFD7F6),
    error = Color(0xFFBF616A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF2E3440),
    onBackground = Color(0xFFECEFF4),
    surface = Color(0xFF2E3440),
    onSurface = Color(0xFFECEFF4),
    surfaceVariant = Color(0xFF4C566A),
    onSurfaceVariant = Color(0xFFD8DEE9),
    outline = Color(0xFF616E88),
    outlineVariant = Color(0xFF434C5E),
    inverseSurface = Color(0xFFDDE2F2),
    inverseOnSurface = Color(0xFF2B313C),
    inversePrimary = Color(0xFF2B6674),
    surfaceDim = Color(0xFF2E3440),
    surfaceBright = Color(0xFF2E3440),
    surfaceContainerLowest = Color(0xFF242933),
    surfaceContainerLow = Color(0xFF2E3440),
    surfaceContainer = Color(0xFF3B4252),
    surfaceContainerHigh = Color(0xFF434C5E),
    surfaceContainerHighest = Color(0xFF4C566A),
)

private fun Palette.scheme(dark: Boolean) = when (this) {
    Palette.POCKET -> if (dark) PocketDark else PocketLight
    Palette.CATPPUCCIN -> if (dark) CatppuccinDark else CatppuccinLight
    Palette.ROSE_PINE -> if (dark) RosePineDark else RosePineLight
    Palette.NORD -> if (dark) NordDark else NordLight
}

/** The palette's own swatches, for the picker in Settings. */
fun Palette.swatches(dark: Boolean) = scheme(dark).let { listOf(it.primary, it.secondary, it.tertiary, it.surfaceContainerHigh) }

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: FontWeight) = FontFamily(
    weights.map { Font(res, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)

/** Plus Jakarta Sans and JetBrains Mono, both SIL OFL (see /licenses). */
val Sans = variable(R.font.plus_jakarta_sans, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
val Mono = variable(R.font.jetbrains_mono, FontWeight.Normal, FontWeight.Medium, FontWeight.Bold)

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
/** Brand scheme by default; wallpaper-based dynamic color on Android 12+ when the user turns it on. */
@Composable
fun PocketTheme(mode: ThemeMode = ThemeMode.SYSTEM, dynamic: Boolean = false, palette: Palette = Palette.POCKET, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> palette.scheme(dark)
    }
    MaterialTheme(colorScheme = scheme, typography = PocketType, motionScheme = MotionScheme.expressive(), content = content)
}
