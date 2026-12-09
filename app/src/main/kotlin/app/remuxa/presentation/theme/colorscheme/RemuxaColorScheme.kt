package app.remuxa.presentation.theme.colorscheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Signature palette inspired by the Remuxa app icon:
 * Teal (#2EC4B6), deep indigo (#1B1436), and warm amber-cream (#FFF1DC).
 */
internal object RemuxaColorScheme : BaseColorScheme() {
    override val darkScheme = darkColorScheme(
        primary = Color(0xFF4FD6C9),
        onPrimary = Color(0xFF003732),
        primaryContainer = Color(0xFF0F4F49),
        onPrimaryContainer = Color(0xFF9DF2E9),
        secondary = Color(0xFFF3C98B),
        onSecondary = Color(0xFF3E2908),
        secondaryContainer = Color(0xFF563E18),
        onSecondaryContainer = Color(0xFFFFE4BC),
        tertiary = Color(0xFFB5A9FF),
        onTertiary = Color(0xFF231A52),
        tertiaryContainer = Color(0xFF3A3070),
        onTertiaryContainer = Color(0xFFE0DAFF),
        error = Color(0xFFFF7A85),
        onError = Color(0xFF4A0A13),
        errorContainer = Color(0xFF6B1824),
        onErrorContainer = Color(0xFFFFB3BA),
        background = Color(0xFF141122),
        onBackground = Color(0xFFEDEAF6),
        surface = Color(0xFF141122),
        onSurface = Color(0xFFEDEAF6),
        surfaceVariant = Color(0xFF2C2644),
        onSurfaceVariant = Color(0xFFB9B2CF),
        outline = Color(0xFF7D7696),
        outlineVariant = Color(0xFF393252),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFEDEAF6),
        inverseOnSurface = Color(0xFF201B33),
        inversePrimary = Color(0xFF007A70),
        surfaceDim = Color(0xFF141122),
        surfaceBright = Color(0xFF352E52),
        surfaceContainerLowest = Color(0xFF0F0D1B),
        surfaceContainerLow = Color(0xFF1B172C),
        surfaceContainer = Color(0xFF211C36),
        surfaceContainerHigh = Color(0xFF2B2544),
        surfaceContainerHighest = Color(0xFF362F54),
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFF007A70),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFB6F0EA),
        onPrimaryContainer = Color(0xFF003833),
        secondary = Color(0xFF7D5822),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFE7C4),
        onSecondaryContainer = Color(0xFF3A2404),
        tertiary = Color(0xFF4B3D8F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE4DEFF),
        onTertiaryContainer = Color(0xFF1B1436),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFF6F6FA),
        onBackground = Color(0xFF1B1436),
        surface = Color(0xFFF6F6FA),
        onSurface = Color(0xFF1B1436),
        surfaceVariant = Color(0xFFE1E2EC),
        onSurfaceVariant = Color(0xFF4C4960),
        outline = Color(0xFF76738A),
        outlineVariant = Color(0xFFC7C5D6),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF2B2540),
        inverseOnSurface = Color(0xFFF2F0FA),
        inversePrimary = Color(0xFF4FD6C9),
        surfaceDim = Color(0xFFDADAE5),
        surfaceBright = Color(0xFFFAFAFD),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF0EFF7),
        surfaceContainer = Color(0xFFE9E8F2),
        surfaceContainerHigh = Color(0xFFE2E0EC),
        surfaceContainerHighest = Color(0xFFDAD8E6),
    )
}
