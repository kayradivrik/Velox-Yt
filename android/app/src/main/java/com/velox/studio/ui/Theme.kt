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

    ThemeId.MIDNIGHT -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF070A14),
        bgHeader = Color(0xFF0B1020),
        bgSurface = Color(0xFF11182B),
        bgSurfaceElevated = Color(0xFF19233D),
        bgInput = Color(0xFF0C1222),
        border = Color(0xFF223052),
        textPrimary = Color(0xFFF3F6FC),
        textSecondary = Color(0xFF98A7C7),
        textMuted = Color(0xFF5F6E91),
        accentBg = Color(0xFF60A5FA),
        accentFg = Color(0xFF061224),
        badgeBg = Color(0xFF1B2B4B),
        badgeFg = Color(0xFFBFDBFE),
        danger = Color(0xFFF87171)
    )

    ThemeId.EMERALD -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF060D0A),
        bgHeader = Color(0xFF0A1410),
        bgSurface = Color(0xFF101F18),
        bgSurfaceElevated = Color(0xFF182E24),
        bgInput = Color(0xFF0B1611),
        border = Color(0xFF1E3A2D),
        textPrimary = Color(0xFFF2FAF6),
        textSecondary = Color(0xFF94B5A5),
        textMuted = Color(0xFF5A7A6B),
        accentBg = Color(0xFF34D399),
        accentFg = Color(0xFF052016),
        badgeBg = Color(0xFF143528),
        badgeFg = Color(0xFFA7F3D0),
        danger = Color(0xFFF87171)
    )

    ThemeId.AMETHYST -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF0B0812),
        bgHeader = Color(0xFF110D1C),
        bgSurface = Color(0xFF181226),
        bgSurfaceElevated = Color(0xFF241B38),
        bgInput = Color(0xFF120E1E),
        border = Color(0xFF31244D),
        textPrimary = Color(0xFFF7F4FC),
        textSecondary = Color(0xFFAD9EC7),
        textMuted = Color(0xFF70618A),
        accentBg = Color(0xFFA78BFA),
        accentFg = Color(0xFF140B29),
        badgeBg = Color(0xFF2B1F47),
        badgeFg = Color(0xFFDDD6FE),
        danger = Color(0xFFF87171)
    )

    ThemeId.AMBER -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF0D0A07),
        bgHeader = Color(0xFF140F0A),
        bgSurface = Color(0xFF1C1610),
        bgSurfaceElevated = Color(0xFF292017),
        bgInput = Color(0xFF15100B),
        border = Color(0xFF3A2D20),
        textPrimary = Color(0xFFFAF6F0),
        textSecondary = Color(0xFFBAA995),
        textMuted = Color(0xFF7D6E5D),
        accentBg = Color(0xFFF59E0B),
        accentFg = Color(0xFF1C1202),
        badgeBg = Color(0xFF3B280D),
        badgeFg = Color(0xFFFDE68A),
        danger = Color(0xFFF87171)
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
