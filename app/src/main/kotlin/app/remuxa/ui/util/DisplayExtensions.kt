package app.remuxa.ui.util

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.remuxa.data.preferences.LocalAppPreferences
import app.remuxa.data.preferences.TabletUiMode

// Some tablets report slightly under 720dp (e.g., 711dp = 1600px / 2.25)
private const val TABLET_UI_MIN_SCREEN_WIDTH_PORTRAIT_DP = 700

// Ensures navigation rail items fit comfortably in landscape on larger screens/foldables
private const val TABLET_UI_MIN_SCREEN_WIDTH_LANDSCAPE_DP = 600

/**
 * Checks whether tablet UI should be active for the current display configuration and user's [TabletUiMode].
 */
@Composable
fun isTabletUi(): Boolean {
    val mode by LocalAppPreferences.current.tabletUiMode.state.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current

    return when (mode) {
        TabletUiMode.AUTOMATIC ->
            configuration.smallestScreenWidthDp >= when (configuration.orientation) {
                Configuration.ORIENTATION_PORTRAIT -> TABLET_UI_MIN_SCREEN_WIDTH_PORTRAIT_DP
                else -> TABLET_UI_MIN_SCREEN_WIDTH_LANDSCAPE_DP
            }
        TabletUiMode.ALWAYS -> true
        TabletUiMode.LANDSCAPE -> configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        TabletUiMode.NEVER -> false
    }
}
