package com.velox.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.velox.studio.data.ThemeId

data class VeloxPalette(
    val isDark: Boolean,
    val bgCanvas: Color,
    val bgHeader: Color,
    val bgSurface: Color,
    val bgSurfaceElevated: Color,
    val bgInput: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentBg: Color,
    val accentFg: Color,
    val badgeBg: Color,
    val badgeFg: Color,
    val danger: Color
)

fun paletteFor(theme: ThemeId): VeloxPalette = when (theme) {
    ThemeId.CRIMSON -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF0A0607),
        bgHeader = Color(0xFF11090B),
        bgSurface = Color(0xFF180D0F),
        bgSurfaceElevated = Color(0xFF241216),
        bgInput = Color(0xFF0F080A),
        border = Color(0xFF371B20),
        textPrimary = Color(0xFFFCF7F8),
        textSecondary = Color(0xFFB79DA2),
        textMuted = Color(0xFF7A6065),
        accentBg = Color(0xFFDC2626),
        accentFg = Color(0xFFFDFBFB),
        badgeBg = Color(0xFF3D151A),
        badgeFg = Color(0xFFFCC7CC),
        danger = Color(0xFFF87171)
    )

    ThemeId.ALABASTER -> VeloxPalette(
        isDark = false,
        bgCanvas = Color(0xFFF6F6F7),
        bgHeader = Color(0xFFFFFFFF),
        bgSurface = Color(0xFFFFFFFF),
        bgSurfaceElevated = Color(0xFFEFEFF1),
        bgInput = Color(0xFFF1F1F4),
        border = Color(0xFFE2E2E6),
        textPrimary = Color(0xFF09090B),
        textSecondary = Color(0xFF52525B),
        textMuted = Color(0xFF8E8E98),
        accentBg = Color(0xFF09090B),
        accentFg = Color(0xFFFAFAFA),
        badgeBg = Color(0xFFEAEAEF),
        badgeFg = Color(0xFF27272A),
        danger = Color(0xFFB91C1C)
    )

    ThemeId.GRAPHITE -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF121213),
        bgHeader = Color(0xFF171719),
        bgSurface = Color(0xFF1D1D1F),
        bgSurfaceElevated = Color(0xFF27272A),
        bgInput = Color(0xFF151517),
        border = Color(0xFF2E2E32),
        textPrimary = Color(0xFFF4F3EE),
        textSecondary = Color(0xFFACA9A4),
        textMuted = Color(0xFF74726E),
        accentBg = Color(0xFFF4F3EE),
        accentFg = Color(0xFF121213),
        badgeBg = Color(0xFF2C2C30),
        badgeFg = Color(0xFFE0DFDA),
        danger = Color(0xFFE05C5C)
    )

    ThemeId.OBSIDIAN -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF09090B),
        bgHeader = Color(0xFF0D0D10),
        bgSurface = Color(0xFF141418),
        bgSurfaceElevated = Color(0xFF1D1D23),
        bgInput = Color(0xFF0F0F13),
        border = Color(0xFF25252B),
        textPrimary = Color(0xFFFAFAFB),
        textSecondary = Color(0xFFA1A1AA),
        textMuted = Color(0xFF666670),
        accentBg = Color(0xFFFAFAFB),
        accentFg = Color(0xFF09090B),
        badgeBg = Color(0xFF23232A),
        badgeFg = Color(0xFFE4E4E7),
        danger = Color(0xFFEF4444)
    )
}

val LocalVeloxPalette = staticCompositionLocalOf { paletteFor(ThemeId.OBSIDIAN) }

@Composable
fun VeloxTheme(
    themeId: ThemeId,
    content: @Composable () -> Unit
) {
    val palette = paletteFor(themeId)
    val scheme = if (palette.isDark) {
        darkColorScheme(
            primary = palette.accentBg,
            onPrimary = palette.accentFg,
            background = palette.bgCanvas,
            onBackground = palette.textPrimary,
            surface = palette.bgSurface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.bgSurfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accentBg,
            onPrimary = palette.accentFg,
            background = palette.bgCanvas,
            onBackground = palette.textPrimary,
            surface = palette.bgSurface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.bgSurfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalVeloxPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            content = content
        )
    }
}
