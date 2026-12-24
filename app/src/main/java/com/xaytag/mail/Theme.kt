package com.xaytag.mail

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.unit.dp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * Gestaltung aller NFD-Apps. Diese Datei und die Schrift lassen sich unverändert in die anderen Apps übernehmen.
 *
 * Flächen sind grau und weiß. Blau heißt immer "aktiv". Farben vergibt nur der Nutzer, und sie erscheinen
 * klein oder als Textmarker, nie als ganze Karte. Keine Schatten, keine Verläufe, keine Dauerbewegung: Das hält alles schnell.
 */

private val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal), Font(R.font.figtree_italic, FontWeight.Normal, FontStyle.Italic),
    Font(R.font.figtree_medium, FontWeight.Medium), Font(R.font.figtree_semibold, FontWeight.SemiBold), Font(R.font.figtree_bold, FontWeight.Bold),
)

private val Blue = Color(0xFF3D679F)

private val Light = lightColorScheme(
    primary = Blue, onPrimary = Color.White, primaryContainer = Blue, onPrimaryContainer = Color.White, inversePrimary = Color(0xFFA3BFE3),
    secondary = Color(0xFF46484D), onSecondary = Color.White, secondaryContainer = Color(0xFFE6E6E8), onSecondaryContainer = Color(0xFF202124),
    tertiary = Color(0xFF46484D), onTertiary = Color.White, tertiaryContainer = Color(0xFFE6E6E8), onTertiaryContainer = Color(0xFF202124),
    background = Color(0xFFF0F0F1), onBackground = Color(0xFF202124), surface = Color(0xFFF0F0F1), onSurface = Color(0xFF202124),
    surfaceVariant = Color(0xFFE6E6E8), onSurfaceVariant = Color(0xFF5C5E63), surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF2E2F33), inverseOnSurface = Color(0xFFF0F0F1), outline = Color(0xFF6B6D72), outlineVariant = Color(0xFFDADADD),
    error = Color(0xFFC4483D), onError = Color.White, errorContainer = Color(0xFFF4D7D4), onErrorContainer = Color(0xFF5B1A14),
    surfaceBright = Color.White, surfaceDim = Color(0xFFE0E0E3), surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF0F0F1), surfaceContainerHighest = Color(0xFFE6E6E8),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA3BFE3), onPrimary = Color(0xFF14253B), primaryContainer = Blue, onPrimaryContainer = Color.White, inversePrimary = Blue,
    secondary = Color(0xFFC9CACD), onSecondary = Color(0xFF202124), secondaryContainer = Color(0xFF303135), onSecondaryContainer = Color(0xFFE8E8EA),
    tertiary = Color(0xFFC9CACD), onTertiary = Color(0xFF202124), tertiaryContainer = Color(0xFF303135), onTertiaryContainer = Color(0xFFE8E8EA),
    background = Color(0xFF141415), onBackground = Color(0xFFE8E8EA), surface = Color(0xFF141415), onSurface = Color(0xFFE8E8EA),
    surfaceVariant = Color(0xFF303135), onSurfaceVariant = Color(0xFFA8A9AD), surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFFE8E8EA), inverseOnSurface = Color(0xFF202124), outline = Color(0xFF94959A), outlineVariant = Color(0xFF303135),
    error = Color(0xFFE58A80), onError = Color(0xFF3B0F0B), errorContainer = Color(0xFF452B2A), onErrorContainer = Color(0xFFF4D7D4),
    surfaceBright = Color(0xFF303135), surfaceDim = Color(0xFF101011), surfaceContainerLowest = Color(0xFF141415), surfaceContainerLow = Color(0xFF1F2022),
    surfaceContainer = Color(0xFF1F2022), surfaceContainerHigh = Color(0xFF26272A), surfaceContainerHighest = Color(0xFF303135),
)

/** Farben für Einträge und Textmarker, Namen wie in core/Marks.kt. */
class Accents(dark: Boolean) {
    private val fills = if (dark) mapOf(
        "yellow" to Color(0xFF40371A), "orange" to Color(0xFF45301F), "red" to Color(0xFF452B2A), "green" to Color(0xFF293B27), "teal" to Color(0xFF1F3A39), "violet" to Color(0xFF342E48),
    ) else mapOf(
        "yellow" to Color(0xFFF7E9B5), "orange" to Color(0xFFF8DDC4), "red" to Color(0xFFF4D7D4), "green" to Color(0xFFDAE9D1), "teal" to Color(0xFFCFE7E4), "violet" to Color(0xFFE3DCF1),
    )
    private val lines = mapOf(
        "yellow" to Color(0xFFC2921A), "orange" to Color(0xFFCC7533), "red" to Color(0xFFC05C55), "green" to Color(0xFF5B8C4C), "teal" to Color(0xFF3A8E8A), "violet" to Color(0xFF7C63B2),
    )
    /** Hinter Text und in kleinen Quadraten. */
    fun fill(name: String): Color? = fills[name]
    /** Für Striche und Ränder. */
    fun line(name: String): Color? = lines[name]
}

private val LightAccents = Accents(false)
private val DarkAccents = Accents(true)
val LocalAccents = staticCompositionLocalOf { LightAccents }

private val Rounded = Shapes(RoundedCornerShape(14.dp), RoundedCornerShape(14.dp), RoundedCornerShape(18.dp), RoundedCornerShape(22.dp), RoundedCornerShape(28.dp))

private val Type = Typography().run {
    fun TextStyle.nfd(weight: FontWeight? = null) = copy(fontFamily = Figtree, fontWeight = weight ?: fontWeight, letterSpacing = 0.sp)
    Typography(
        displayLarge.nfd(), displayMedium.nfd(), displaySmall.nfd(),
        headlineLarge.nfd(FontWeight.Bold).copy(fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp),
        headlineMedium.nfd(FontWeight.Bold).copy(fontSize = 28.sp, lineHeight = 33.sp, letterSpacing = (-0.5).sp),
        headlineSmall.nfd(FontWeight.Bold), titleLarge.nfd(FontWeight.SemiBold), titleMedium.nfd(FontWeight.SemiBold).copy(fontSize = 17.sp), titleSmall.nfd(FontWeight.SemiBold).copy(fontSize = 15.sp),
        bodyLarge.nfd(), bodyMedium.nfd().copy(fontSize = 15.sp, lineHeight = 21.sp), bodySmall.nfd().copy(fontSize = 14.sp, lineHeight = 19.sp),
        labelLarge.nfd(FontWeight.SemiBold).copy(fontSize = 15.sp), labelMedium.nfd().copy(fontSize = 13.sp), labelSmall.nfd(FontWeight.Medium).copy(fontSize = 13.sp, lineHeight = 17.sp),
    )
}

@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), black: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAccents provides if (dark) DarkAccents else LightAccents) {
        val colors = when {
            !dark -> Light
            black -> Dark.copy(background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF151517), surfaceContainer = Color(0xFF151517))
            else -> Dark
        }
        MaterialTheme(colors, shapes = Rounded, typography = Type, content = content)
    }
}
