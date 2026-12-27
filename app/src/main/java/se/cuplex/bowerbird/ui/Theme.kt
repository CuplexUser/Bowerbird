package se.cuplex.bowerbird.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import se.cuplex.bowerbird.Look
import se.cuplex.bowerbird.R
import se.cuplex.bowerbird.Shade

// The colors of a satin bowerbird and its bower: blue-black plumage, the blue things it
// collects, olive feathers, and straw.
private val Light = lightColorScheme(
    primary = Color(0xFF3149D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDEE1FF),
    onPrimaryContainer = Color(0xFF0B1C77),
    secondary = Color(0xFF5A6237),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E6B8),
    onSecondaryContainer = Color(0xFF1A1E03),
    tertiary = Color(0xFF7A5900),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE09B),
    onTertiaryContainer = Color(0xFF261A00),
    background = Color(0xFFF8F9FF),
    onBackground = Color(0xFF171B2E),
    surface = Color(0xFFF8F9FF),
    onSurface = Color(0xFF171B2E),
    surfaceVariant = Color(0xFFE0E3F4),
    onSurfaceVariant = Color(0xFF474C63),
    outline = Color(0xFF777C95),
    outlineVariant = Color(0xFFC7CBE0),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F3FE),
    surfaceContainer = Color(0xFFEAEDFB),
    surfaceContainerHigh = Color(0xFFE4E7F7),
    surfaceContainerHighest = Color(0xFFDDE1F3),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB9C4FF),
    onPrimary = Color(0xFF13257F),
    primaryContainer = Color(0xFF3147C4),
    onPrimaryContainer = Color(0xFFE2E5FF),
    secondary = Color(0xFFC6CC9A),
    onSecondary = Color(0xFF2E330F),
    secondaryContainer = Color(0xFF454B23),
    onSecondaryContainer = Color(0xFFE2E8B4),
    tertiary = Color(0xFFFFD057),
    onTertiary = Color(0xFF402D00),
    tertiaryContainer = Color(0xFF5C4300),
    onTertiaryContainer = Color(0xFFFFE09B),
    background = Color(0xFF10142B),
    onBackground = Color(0xFFE3E6F8),
    surface = Color(0xFF10142B),
    onSurface = Color(0xFFE3E6F8),
    surfaceVariant = Color(0xFF3A4060),
    onSurfaceVariant = Color(0xFFB4BAD6),
    outline = Color(0xFF8086A4),
    outlineVariant = Color(0xFF3A4060),
    surfaceContainerLowest = Color(0xFF0B0E22),
    surfaceContainerLow = Color(0xFF161B36),
    surfaceContainer = Color(0xFF1A2040),
    surfaceContainerHigh = Color(0xFF242A4C),
    surfaceContainerHighest = Color(0xFF2E3559),
)

/** Neutral and nearly black, with a clear blue. */
private val Darker = darkColorScheme(
    primary = Color(0xFF6BA8F0),
    onPrimary = Color(0xFF06182E),
    primaryContainer = Color(0xFF1C4A80),
    onPrimaryContainer = Color(0xFFDCEAFC),
    secondary = Color(0xFFC3C2B7),
    onSecondary = Color(0xFF1A1A19),
    secondaryContainer = Color(0xFF16304F),
    onSecondaryContainer = Color(0xFFD3E4FA),
    tertiary = Color(0xFFE0A526),
    onTertiary = Color(0xFF2B1D00),
    tertiaryContainer = Color(0xFF4A3500),
    onTertiaryContainer = Color(0xFFFFE09B),
    background = Color(0xFF0D0D0D),
    onBackground = Color(0xFFF0EFEC),
    surface = Color(0xFF0D0D0D),
    onSurface = Color(0xFFF0EFEC),
    surfaceVariant = Color(0xFF2C2C2A),
    onSurfaceVariant = Color(0xFFC3C2B7),
    outline = Color(0xFF898781),
    outlineVariant = Color(0xFF383835),
    surfaceContainerLowest = Color(0xFF070707),
    surfaceContainerLow = Color(0xFF141413),
    surfaceContainer = Color(0xFF1A1A19),
    surfaceContainerHigh = Color(0xFF232322),
    surfaceContainerHighest = Color(0xFF2C2C2A),
)

/** Leaves a trace of the wallpaper's color in the background. */
private fun ColorScheme.darker(): ColorScheme {
    fun Color.darker() = lerp(this, Color.Black, 0.5f)
    return copy(
        background = background.darker(),
        surface = surface.darker(),
        surfaceVariant = surfaceVariant.darker(),
        surfaceContainerLowest = surfaceContainerLowest.darker(),
        surfaceContainerLow = surfaceContainerLow.darker(),
        surfaceContainer = surfaceContainer.darker(),
        surfaceContainerHigh = surfaceContainerHigh.darker(),
        surfaceContainerHighest = surfaceContainerHighest.darker(),
    )
}

internal val hasWallpaperColors = Build.VERSION.SDK_INT >= 31

@Composable
internal fun Look.isDark() = when (shade) {
    Shade.AUTO -> isSystemInDarkTheme()
    Shade.LIGHT -> false
    Shade.DARK -> true
}

@Composable
private fun colorsFor(look: Look): ColorScheme {
    val dark = look.isDark()
    if (Build.VERSION.SDK_INT >= 31 && look.wallpaper) {
        val context = LocalContext.current
        return when {
            !dark -> dynamicLightColorScheme(context)
            look.darker -> dynamicDarkColorScheme(context).darker()
            else -> dynamicDarkColorScheme(context)
        }
    }
    return if (!dark) Light else if (look.darker) Darker else Dark
}

@OptIn(ExperimentalTextApi::class)
private fun bricolage(weight: Int) = Font(
    R.font.bricolage_grotesque, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

private val Bricolage = FontFamily(bricolage(500), bricolage(600), bricolage(700))

/** Titles use Bricolage Grotesque. Small text keeps the system font, which reads best there. */
private val Type = Typography().run {
    fun TextStyle.titled(weight: Int) = copy(fontFamily = Bricolage, fontWeight = FontWeight(weight))
    copy(
        displaySmall = displaySmall.titled(700),
        headlineLarge = headlineLarge.titled(700),
        headlineMedium = headlineMedium.titled(700),
        headlineSmall = headlineSmall.titled(700),
        titleLarge = titleLarge.titled(600),
        titleMedium = titleMedium.titled(600),
        titleSmall = titleSmall.titled(600),
    )
}

@Composable
fun BowerbirdTheme(look: Look = Look(), content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = colorsFor(look),
    typography = Type,
    content = content,
)
