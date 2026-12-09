package app.remuxa.util

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import app.remuxa.data.preferences.TabletUiMode

private const val TABLET_UI_REQUIRED_SCREEN_WIDTH_DP = 720

// Some tablets report slightly under 720dp (e.g., 711dp = 1600px / 2.25)
private const val TABLET_UI_MIN_SCREEN_WIDTH_PORTRAIT_DP = 700

// Ensures navigation rail items fit comfortably in landscape on larger screens/foldables
private const val TABLET_UI_MIN_SCREEN_WIDTH_LANDSCAPE_DP = 600

/**
 * Checks whether [this] configuration represents a tablet-class UI layout.
 * Uses [Configuration.smallestScreenWidthDp] to avoid switching phones to rail mode
 * purely because they were rotated into landscape.
 */
fun Configuration.isTabletUi(): Boolean = smallestScreenWidthDp >= TABLET_UI_REQUIRED_SCREEN_WIDTH_DP

@Composable
@ReadOnlyComposable
fun isTabletUi(): Boolean = LocalConfiguration.current.isTabletUi()

/**
 * Computes whether tablet UI should be active for the given [mode] and current display configuration.
 */
fun Configuration.shouldUseTabletUi(mode: TabletUiMode): Boolean = when (mode) {
    TabletUiMode.AUTOMATIC ->
        smallestScreenWidthDp >= when (orientation) {
            Configuration.ORIENTATION_PORTRAIT -> TABLET_UI_MIN_SCREEN_WIDTH_PORTRAIT_DP
            else -> TABLET_UI_MIN_SCREEN_WIDTH_LANDSCAPE_DP
        }
    TabletUiMode.ALWAYS -> true
    TabletUiMode.LANDSCAPE -> orientation == Configuration.ORIENTATION_LANDSCAPE
    TabletUiMode.NEVER -> false
}

/**
 * Returns a configuration-adjusted [Context] whose [Configuration.smallestScreenWidthDp]
 * matches the user's selected [TabletUiMode], following Mihon's tablet UI methodology.
 */
fun Context.prepareTabletUiContext(mode: TabletUiMode): Context {
    val configuration = resources.configuration
    val expected = configuration.shouldUseTabletUi(mode)
    if (configuration.isTabletUi() == expected) return this

    val overrideConf = Configuration(configuration).apply {
        smallestScreenWidthDp = if (expected) {
            smallestScreenWidthDp.coerceAtLeast(TABLET_UI_REQUIRED_SCREEN_WIDTH_DP)
        } else {
            smallestScreenWidthDp.coerceAtMost(TABLET_UI_REQUIRED_SCREEN_WIDTH_DP - 1)
        }
    }
    return createConfigurationContext(overrideConf)
}
