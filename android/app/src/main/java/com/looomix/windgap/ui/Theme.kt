package com.looomix.windgap.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.looomix.windgap.R

/**
 * The desktop palette, carried over value for value: paper and pine for the
 * light theme, basalt and mint for the dark one. Keeping the same hex codes is
 * what makes the phone app look like the same product rather than a sibling.
 */
data class Palette(
    val bg: Color,
    val card: Color,
    val ink: Color,
    val dim: Color,
    val faint: Color,
    val line: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val chip: Color,
    val chipText: Color,
    val warn: Color,
)

val PaperPalette = Palette(
    bg = Color(0xFFF1EDE4),
    card = Color(0xFFFFFCF6),
    ink = Color(0xFF1D1F1C),
    dim = Color(0xFF5C5F58),
    faint = Color(0xFF8A8D85),
    line = Color(0xFFDDD8CB),
    accent = Color(0xFF1F5C4A),
    accentSoft = Color(0xFFE4EDE7),
    onAccent = Color(0xFFFFFCF6),
    chip = Color(0xFFF5F1E7),
    chipText = Color(0xFF4A4D46),
    warn = Color(0xFFB4744A),
)

val BasaltPalette = Palette(
    bg = Color(0xFF111312),
    card = Color(0xFF1A1D1B),
    ink = Color(0xFFEDEFE9),
    dim = Color(0xFFA9AEA6),
    faint = Color(0xFF767C74),
    line = Color(0xFF2C302D),
    accent = Color(0xFF79C7A6),
    accentSoft = Color(0xFF22352C),
    onAccent = Color(0xFF0C1512),
    chip = Color(0xFF212522),
    chipText = Color(0xFFC3C8C1),
    warn = Color(0xFFD79B6E),
)

val LocalPalette = staticCompositionLocalOf { PaperPalette }

val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

private val WindgapTypography = Typography(
    displayLarge = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 46.sp),
    displayMedium = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 34.sp),
    headlineMedium = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 24.sp),
    titleLarge = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 19.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontSize = 11.sp, letterSpacing = 0.6.sp),
)

@Composable
fun WindgapTheme(dark: Boolean, content: @Composable () -> Unit) {
    val palette = if (dark) BasaltPalette else PaperPalette
    val scheme = if (dark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.warn,
            background = palette.bg,
            onBackground = palette.ink,
            surface = palette.card,
            onSurface = palette.ink,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.chipText,
            outline = palette.line,
            error = palette.warn,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.warn,
            background = palette.bg,
            onBackground = palette.ink,
            surface = palette.card,
            onSurface = palette.ink,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.chipText,
            outline = palette.line,
            error = palette.warn,
        )
    }
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = WindgapTypography, content = content)
    }
}
