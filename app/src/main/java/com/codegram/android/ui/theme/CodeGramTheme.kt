package com.codegram.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

@Immutable
data class CodeGramPalette(
    val isDark: Boolean,
    val canvasTop: Color,
    val glowMid: Color,
    val glowBottom: Color,
    val card: Color,
    val cardAlt: Color,
    val drawerBg: Color,
    val composer: Color,
    val chip: Color,
    val userBubble: Color,
    val border: Color,
    val borderStrong: Color,
    val accent: Color,
    val ctaFill: Color,
    val ctaFillHighlight: Color,
    val ctaDisabled: Color,
    val terminalBg: Color,
    val diffBg: Color,
    val diffAddedBg: Color,
    val diffAddedText: Color,
    val diffRemovedBg: Color,
    val diffRemovedText: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val success: Color,
    val danger: Color,
    val tealBadgeBg: Color,
    val tealBadgeText: Color
)

val DarkCodeGramPalette = CodeGramPalette(
    isDark = true,
    canvasTop = Color(0xFF000000),
    glowMid = Color(0xFF0A163D),
    glowBottom = Color(0xFF0D1D52),
    card = Color(0xFF161820),
    cardAlt = Color(0xFF14161D),
    drawerBg = Color(0xFF0E1016),
    composer = Color(0xFF18191D),
    chip = Color(0xFF1B1D26),
    userBubble = Color(0xFF242733),
    border = Color(0xFF2A2D3A),
    borderStrong = Color(0xFF3A4156),
    accent = Color(0xFF4285F4),
    ctaFill = Color(0xFF1E3A8A),
    ctaFillHighlight = Color(0xFF284AA8),
    ctaDisabled = Color(0xFF1C2336),
    terminalBg = Color(0xFF06070A),
    diffBg = Color(0xFF0D0F14),
    diffAddedBg = Color(0xFF12291A),
    diffAddedText = Color(0xFF81C995),
    diffRemovedBg = Color(0xFF2E1517),
    diffRemovedText = Color(0xFFF28B82),
    textPrimary = Color(0xFFF1F3F4),
    textMuted = Color(0xFF9AA0A6),
    success = Color(0xFF34A853),
    danger = Color(0xFFE5534B),
    tealBadgeBg = Color(0xFF0F3B36),
    tealBadgeText = Color(0xFF5EEAD4)
)

val LightCodeGramPalette = CodeGramPalette(
    isDark = false,
    canvasTop = Color(0xFFF8F9FA),
    glowMid = Color(0xFFEDF3FE),
    glowBottom = Color(0xFFE8F0FE),
    card = Color(0xFFFFFFFF),
    cardAlt = Color(0xFFF4F6FA),
    drawerBg = Color(0xFFFFFFFF),
    composer = Color(0xFFFFFFFF),
    chip = Color(0xFFEEF1F6),
    userBubble = Color(0xFFE6ECF7),
    border = Color(0xFFDADCE0),
    borderStrong = Color(0xFFC0C6D0),
    accent = Color(0xFF1A73E8),
    ctaFill = Color(0xFF1A73E8),
    ctaFillHighlight = Color(0xFF2B7DE9),
    ctaDisabled = Color(0xFFD2D8E2),
    terminalBg = Color(0xFFF1F3F4),
    diffBg = Color(0xFFF6F8FA),
    diffAddedBg = Color(0xFFE6F4EA),
    diffAddedText = Color(0xFF137333),
    diffRemovedBg = Color(0xFFFCE8E6),
    diffRemovedText = Color(0xFFC5221F),
    textPrimary = Color(0xFF1F1F1F),
    textMuted = Color(0xFF5F6368),
    success = Color(0xFF1E8E3E),
    danger = Color(0xFFD93025),
    tealBadgeBg = Color(0xFFD2F0EC),
    tealBadgeText = Color(0xFF005B52)
)

val LocalCodeGramColors = staticCompositionLocalOf { DarkCodeGramPalette }

object CodeGramThemeTokens {
    val colors: CodeGramPalette
        @Composable get() = LocalCodeGramColors.current
}

@Composable
fun CodeGramTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkCodeGramPalette else LightCodeGramPalette
    val materialScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.canvasTop,
            onBackground = palette.textPrimary,
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.textMuted,
            outline = palette.border,
            error = palette.danger,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.canvasTop,
            onBackground = palette.textPrimary,
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.textMuted,
            outline = palette.border,
            error = palette.danger,
            onError = Color.White
        )
    }

    val selectionColors = TextSelectionColors(
        handleColor = Color(0xFF4C8BF5),
        backgroundColor = Color(0xFF4C8BF5).copy(alpha = 0.30f)
    )

    CompositionLocalProvider(
        LocalCodeGramColors provides palette,
        LocalContentColor provides palette.textPrimary,
        LocalTextSelectionColors provides selectionColors
    ) {
        CodeGramShimmerHost {
            MaterialTheme(colorScheme = materialScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = palette.canvasTop,
                    contentColor = palette.textPrimary
                ) {
                    CompositionLocalProvider(
                        LocalContentColor provides palette.textPrimary,
                        LocalTextSelectionColors provides selectionColors
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/**
 * Exact OLED-Black (#000000) to midnight sapphire-blue bottom radial ambient glow
 * (#0A163D -> #0D1D52) matching all 10 CodeGram UI reference screenshots.
 */
@Composable
fun AmbientGlowBackground(
    modifier: Modifier = Modifier,
    terminalSurface: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val top = if (terminalSurface) c.terminalBg else c.canvasTop
    val glowBrush = Brush.verticalGradient(
        0.0f to top,
        0.48f to top,
        0.78f to c.glowMid.copy(alpha = if (terminalSurface) 0.55f else 0.92f),
        1.0f to c.glowBottom.copy(alpha = if (terminalSurface) 0.65f else 1.0f)
    )
    val radialBrush = Brush.radialGradient(
        colors = listOf(
            c.glowBottom.copy(alpha = if (c.isDark) (if (terminalSurface) 0.35f else 0.68f) else 0.55f),
            Color.Transparent
        ),
        center = Offset(x = 540f, y = 2100f),
        radius = 1200f
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(glowBrush)
            .background(radialBrush)
    ) {
        CompositionLocalProvider(LocalContentColor provides c.textPrimary) {
            content()
        }
    }
}
