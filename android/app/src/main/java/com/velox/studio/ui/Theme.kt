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
        bgCanvas = Color(0xFF121212),
        bgHeader = Color(0xFF121212),
        bgSurface = Color(0xFF1B1B1B),
        bgSurfaceElevated = Color(0xFF282828),
        bgInput = Color(0xFF181818),
        border = Color(0xFF2E2E2E),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xFFB3B3B3),
        textMuted = Color(0xFF7A7A7A),
        accentBg = Color(0xFF1ED760),
        accentFg = Color(0xFF000000),
        badgeBg = Color(0xFF1B3A26),
        badgeFg = Color(0xFF86EFAC),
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

    // Tactical Vibranium Navy + Shield Crimson + Crisp Star Silver
    ThemeId.CAPTAIN -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF081124),
        bgHeader = Color(0xFF0C1832),
        bgSurface = Color(0xFF112142),
        bgSurfaceElevated = Color(0xFF192E59),
        bgInput = Color(0xFF0B162E),
        border = Color(0xFF264073),
        textPrimary = Color(0xFFF8FAFC),
        textSecondary = Color(0xFFA5B8D8),
        textMuted = Color(0xFF6B80A8),
        accentBg = Color(0xFFE11D48),
        accentFg = Color(0xFFFFFFFF),
        badgeBg = Color(0xFF3D1322),
        badgeFg = Color(0xFFFECDD3),
        danger = Color(0xFFFB7185)
    )

    // Deep Armor Burgundy + Brushed Gold Arc Accent
    ThemeId.IRON -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF120608),
        bgHeader = Color(0xFF1B090C),
        bgSurface = Color(0xFF240D11),
        bgSurfaceElevated = Color(0xFF331319),
        bgInput = Color(0xFF18080B),
        border = Color(0xFF4A1D25),
        textPrimary = Color(0xFFFFF8F2),
        textSecondary = Color(0xFFCFA5A0),
        textMuted = Color(0xFF8C6260),
        accentBg = Color(0xFFF59E0B),
        accentFg = Color(0xFF1A0D02),
        badgeBg = Color(0xFF42280B),
        badgeFg = Color(0xFFFDE68A),
        danger = Color(0xFFF87171)
    )

    // Matte Bat-Charcoal + Signal Yellow
    ThemeId.GOTHAM -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF0B0C0E),
        bgHeader = Color(0xFF101216),
        bgSurface = Color(0xFF16191F),
        bgSurfaceElevated = Color(0xFF21252E),
        bgInput = Color(0xFF121419),
        border = Color(0xFF2C313D),
        textPrimary = Color(0xFFF4F5F7),
        textSecondary = Color(0xFF9EA5B4),
        textMuted = Color(0xFF646B7A),
        accentBg = Color(0xFFEAB308),
        accentFg = Color(0xFF141102),
        badgeBg = Color(0xFF332B0A),
        badgeFg = Color(0xFFFEF08A),
        danger = Color(0xFFEF4444)
    )

    // Ink Navy + Vivid Web Crimson
    ThemeId.SPIDER -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF090A14),
        bgHeader = Color(0xFF0E1020),
        bgSurface = Color(0xFF15182D),
        bgSurfaceElevated = Color(0xFF1F2340),
        bgInput = Color(0xFF0D0F1D),
        border = Color(0xFF2E3359),
        textPrimary = Color(0xFFF7F8FC),
        textSecondary = Color(0xFFA6ABD0),
        textMuted = Color(0xFF6B7099),
        accentBg = Color(0xFFEF233C),
        accentFg = Color(0xFFFFFFFF),
        badgeBg = Color(0xFF3E121D),
        badgeFg = Color(0xFFFECACA),
        danger = Color(0xFFF87171)
    )

    // Kyoto Velvet Plum + Blossom Pink
    ThemeId.SAKURA -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF110A0E),
        bgHeader = Color(0xFF190F15),
        bgSurface = Color(0xFF22151D),
        bgSurfaceElevated = Color(0xFF301E29),
        bgInput = Color(0xFF170D13),
        border = Color(0xFF452B3B),
        textPrimary = Color(0xFFFDF5F9),
        textSecondary = Color(0xFFC9A6BA),
        textMuted = Color(0xFF8A677B),
        accentBg = Color(0xFFF472B6),
        accentFg = Color(0xFF260818),
        badgeBg = Color(0xFF421830),
        badgeFg = Color(0xFFFBCFE8),
        danger = Color(0xFFFB7185)
    )

    // Pitch Black + Crisp Matrix Cyan
    ThemeId.CYBER -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF05080A),
        bgHeader = Color(0xFF091014),
        bgSurface = Color(0xFF0E171D),
        bgSurfaceElevated = Color(0xFF16242D),
        bgInput = Color(0xFF0A1116),
        border = Color(0xFF1E3340),
        textPrimary = Color(0xFFF0FAFC),
        textSecondary = Color(0xFF8CB4C2),
        textMuted = Color(0xFF527582),
        accentBg = Color(0xFF06B6D4),
        accentFg = Color(0xFF041A1F),
        badgeBg = Color(0xFF0C323B),
        badgeFg = Color(0xFFA5F3FC),
        danger = Color(0xFFF87171)
    )

    // Deep Nordic Pine + Fresh Sage
    ThemeId.FOREST -> VeloxPalette(
        isDark = true,
        bgCanvas = Color(0xFF070D09),
        bgHeader = Color(0xFF0C1610),
        bgSurface = Color(0xFF122118),
        bgSurfaceElevated = Color(0xFF1B3023),
        bgInput = Color(0xFF0D1711),
        border = Color(0xFF254230),
        textPrimary = Color(0xFFF3FAF5),
        textSecondary = Color(0xFF9BB8A5),
        textMuted = Color(0xFF607D6A),
        accentBg = Color(0xFF4ADE80),
        accentFg = Color(0xFF05200E),
        badgeBg = Color(0xFF143821),
        badgeFg = Color(0xFFBBF7D0),
        danger = Color(0xFFF87171)
    )

    // Clean Glacial Light Mode
    ThemeId.ARCTIC -> VeloxPalette(
        isDark = false,
        bgCanvas = Color(0xFFF1F5F9),
        bgHeader = Color(0xFFFFFFFF),
        bgSurface = Color(0xFFFFFFFF),
        bgSurfaceElevated = Color(0xFFE2E8F0),
        bgInput = Color(0xFFEBF0F5),
        border = Color(0xFFCBD5E1),
        textPrimary = Color(0xFF0F172A),
        textSecondary = Color(0xFF475569),
        textMuted = Color(0xFF64748B),
        accentBg = Color(0xFF0284C7),
        accentFg = Color(0xFFFFFFFF),
        badgeBg = Color(0xFFE0F2FE),
        badgeFg = Color(0xFF0369A1),
        danger = Color(0xFFDC2626)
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
