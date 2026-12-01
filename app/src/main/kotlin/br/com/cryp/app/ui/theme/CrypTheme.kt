package br.com.cryp.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Tokens oficiais do Design System "Obsidian & Brushed Chrome" (Geometria A — Precisao Cirurgica).
 * Elevacao exclusivamente por luminancia tonal sobre preto AMOLED + filetes 1dp em cromo escovado.
 */
object CrypTokens {
    // Superficies Obsidian (AMOLED)
    val ObsidianVoid = Color(0xFF050608)
    val CarbonSurface = Color(0xFF0C0E12)
    val GunmetalSurface = Color(0xFF131720)
    val SlateElevated = Color(0xFF1B212E)

    // Bordas estruturais 1dp
    val HairlineMuted = Color(0xFF222834)
    val HairlineStrong = Color(0xFF343D4F)

    // Cromo escovado / Titanio
    val ChromeSpecular = Color(0xFFF4F7FB)
    val ChromeBright = Color(0xFFD5DCE6)
    val ChromeMid = Color(0xFFA2AEBF)
    val ChromeShadow = Color(0xFF5D687A)

    // Tipografia alto contraste (AAA)
    val TextPlatinum = Color(0xFFF1F5F9)
    val TextTitanium = Color(0xFF8B97AB)
    val TextMuted = Color(0xFF596477)

    // Semantica cirurgica
    val CrimsonDanger = Color(0xFFEF4444)
    val CrimsonContainer = Color(0xFF281014)
    val EmeraldSeal = Color(0xFF34D399)
    val AmberWarn = Color(0xFFF59E0B)

    // Geometria A: micro-chanfro arquitetural estrito (2dp / 4dp)
    val SharpShape = RoundedCornerShape(2.dp)
    val PanelShape = RoundedCornerShape(4.dp)

    // Gradientes metalicos cromados (frio/escovado, zero neon)
    val ChromeBorderBrush: Brush = Brush.linearGradient(
        colors = listOf(
            ChromeSpecular,
            ChromeMid,
            ChromeBright,
            ChromeShadow,
        ),
    )

    val ChromeButtonBrush: Brush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFEAF0F7),
            Color(0xFFBFC9D8),
            Color(0xFFDDE4EE),
            Color(0xFF8E9AAF),
        ),
    )

    val ChromeSubtleSurfaceBrush: Brush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF171C26),
            Color(0xFF0E1117),
        ),
    )

    val ChromePinAccentBrush: Brush = Brush.verticalGradient(
        colors = listOf(
            ChromeSpecular,
            ChromeMid,
            ChromeShadow,
        ),
    )
}

private val CrypObsidianScheme = darkColorScheme(
    primary = CrypTokens.ChromeBright,
    onPrimary = CrypTokens.ObsidianVoid,
    primaryContainer = CrypTokens.SlateElevated,
    onPrimaryContainer = CrypTokens.ChromeSpecular,
    secondary = CrypTokens.TextTitanium,
    onSecondary = CrypTokens.ObsidianVoid,
    secondaryContainer = CrypTokens.GunmetalSurface,
    onSecondaryContainer = CrypTokens.TextPlatinum,
    background = CrypTokens.ObsidianVoid,
    onBackground = CrypTokens.TextPlatinum,
    surface = CrypTokens.CarbonSurface,
    onSurface = CrypTokens.TextPlatinum,
    surfaceVariant = CrypTokens.GunmetalSurface,
    onSurfaceVariant = CrypTokens.TextTitanium,
    outline = CrypTokens.HairlineStrong,
    outlineVariant = CrypTokens.HairlineMuted,
    error = CrypTokens.CrimsonDanger,
    onError = CrypTokens.TextPlatinum,
    errorContainer = CrypTokens.CrimsonContainer,
    onErrorContainer = CrypTokens.CrimsonDanger,
)

private val CrypShapes = Shapes(
    extraSmall = CrypTokens.SharpShape,
    small = CrypTokens.SharpShape,
    medium = CrypTokens.PanelShape,
    large = CrypTokens.PanelShape,
    extraLarge = CrypTokens.PanelShape,
)

private val CrypTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        letterSpacing = 0.8.sp,
        color = CrypTokens.TextPlatinum,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        letterSpacing = 0.4.sp,
        color = CrypTokens.TextPlatinum,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = CrypTokens.TextPlatinum,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 1.0.sp,
        fontFeatureSettings = "tnum",
        color = CrypTokens.TextTitanium,
    ),
)

@Composable
fun CrypTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CrypObsidianScheme,
        shapes = CrypShapes,
        typography = CrypTypography,
        content = content,
    )
}
