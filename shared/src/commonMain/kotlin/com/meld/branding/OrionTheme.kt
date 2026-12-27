package com.meld.branding

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

val OrionGold = Color(0xFFD4AF37)

/** Navy, gold and sand. Used while no other theme color is chosen; roles not listed keep the generated value. */
internal fun ColorScheme.orionColorScheme(isDark: Boolean): ColorScheme =
    if (isDark) {
        copy(
            primary = Color(0xFFD4AF37),
            onPrimary = Color(0xFF1B1400),
            primaryContainer = Color(0xFF5C4A12),
            onPrimaryContainer = Color(0xFFFFE9A8),
            inversePrimary = Color(0xFF755B00),
            secondary = Color(0xFFE0CDA0),
            onSecondary = Color(0xFF2B2312),
            secondaryContainer = Color(0xFF24406E),
            onSecondaryContainer = Color(0xFFF3E6C4),
            tertiary = Color(0xFFA9C4F0),
            onTertiary = Color(0xFF0B2347),
            tertiaryContainer = Color(0xFF1F3A66),
            onTertiaryContainer = Color(0xFFD9E6FF),
            background = Color(0xFF0A1628),
            onBackground = Color(0xFFF2ECDD),
            surface = Color(0xFF0A1628),
            onSurface = Color(0xFFF2ECDD),
            surfaceVariant = Color(0xFF243653),
            onSurfaceVariant = Color(0xFFC9C3B2),
            surfaceTint = Color(0xFFD4AF37),
            inverseSurface = Color(0xFFF2ECDD),
            inverseOnSurface = Color(0xFF14233B),
            outline = Color(0xFF8F8A7A),
            outlineVariant = Color(0xFF34486A),
            surfaceBright = Color(0xFF2A3F61),
            surfaceDim = Color(0xFF0A1628),
            surfaceContainerLowest = Color(0xFF06101E),
            surfaceContainerLow = Color(0xFF0F1D33),
            surfaceContainer = Color(0xFF13233C),
            surfaceContainerHigh = Color(0xFF1A2C49),
            surfaceContainerHighest = Color(0xFF223656),
        )
    } else {
        copy(
            primary = Color(0xFF14284B),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF0DB9B),
            onPrimaryContainer = Color(0xFF14284B),
            inversePrimary = Color(0xFFD4AF37),
            secondary = Color(0xFF755B00),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFEFE2C2),
            onSecondaryContainer = Color(0xFF2B2312),
            tertiary = Color(0xFF3A5A8C),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFD9E6FF),
            onTertiaryContainer = Color(0xFF0B2347),
            background = Color(0xFFFBF7EC),
            onBackground = Color(0xFF14233B),
            surface = Color(0xFFFBF7EC),
            onSurface = Color(0xFF14233B),
            surfaceVariant = Color(0xFFE8E0CC),
            onSurfaceVariant = Color(0xFF4C4A42),
            surfaceTint = Color(0xFF14284B),
            inverseSurface = Color(0xFF14233B),
            inverseOnSurface = Color(0xFFF2ECDD),
            outline = Color(0xFF7A7565),
            outlineVariant = Color(0xFFCEC6B1),
            surfaceBright = Color(0xFFFBF7EC),
            surfaceDim = Color(0xFFE0D9C6),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF7F1E2),
            surfaceContainer = Color(0xFFF2EBD9),
            surfaceContainerHigh = Color(0xFFECE4D0),
            surfaceContainerHighest = Color(0xFFE6DDC7),
        )
    }
