package app.remuxa.ui.theme

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.remuxa.data.preferences.AppPreferences
import app.remuxa.data.preferences.AppTheme
import app.remuxa.data.preferences.LocalAppPreferences
import app.remuxa.data.preferences.ThemeMode
import app.remuxa.ui.theme.colorscheme.BaseColorScheme
import app.remuxa.ui.theme.colorscheme.CatppuccinColorScheme
import app.remuxa.ui.theme.colorscheme.DynamicColorScheme
import app.remuxa.ui.theme.colorscheme.MonochromeColorScheme
import app.remuxa.ui.theme.colorscheme.NordColorScheme
import app.remuxa.ui.theme.colorscheme.RemuxaColorScheme
import app.remuxa.ui.theme.colorscheme.TokyoNightColorScheme

val LocalIsDarkTheme = staticCompositionLocalOf { false }

@PublishedApi
internal object NoOpHapticFeedback : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

inline fun ComponentActivity.setComposeContent(
    preferences: AppPreferences,
    parent: CompositionContext? = null,
    crossinline content: @Composable () -> Unit,
) {
    setContent(parent) {
        val themeMode by preferences.themeMode.state.collectAsStateWithLifecycle()
        val appTheme by preferences.appTheme.state.collectAsStateWithLifecycle()
        val isAmoled by preferences.isAmoled.state.collectAsStateWithLifecycle()
        val hapticEnabled by preferences.hapticFeedback.state.collectAsStateWithLifecycle()

        val systemDark = isSystemInDarkTheme()
        val isDark = when (themeMode) {
            ThemeMode.SYSTEM -> systemDark
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }

        val platformHaptics = LocalHapticFeedback.current
        val hapticFeedback = if (hapticEnabled) platformHaptics else NoOpHapticFeedback

        CompositionLocalProvider(
            LocalAppPreferences provides preferences,
            LocalIsDarkTheme provides isDark,
            LocalHapticFeedback provides hapticFeedback,
        ) {
            RemuxaTheme(
                appTheme = appTheme,
                isDark = isDark,
                isAmoled = isAmoled,
            ) {
                CompositionLocalProvider(
                    LocalTextStyle provides MaterialTheme.typography.bodySmall,
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
fun RemuxaTheme(
    appTheme: AppTheme = AppTheme.TOKYO_NIGHT,
    isDark: Boolean = isSystemInDarkTheme(),
    isAmoled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = remember(context, appTheme, isDark, isAmoled) {
        resolveColorScheme(
            context = context,
            appTheme = appTheme,
            isDark = isDark,
            isAmoled = isAmoled,
        )
    }
    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        content = content,
    )
}

internal fun resolveColorScheme(
    context: Context,
    appTheme: AppTheme,
    isDark: Boolean,
    isAmoled: Boolean,
): ColorScheme {
    val scheme: BaseColorScheme = when (appTheme) {
        AppTheme.TOKYO_NIGHT -> TokyoNightColorScheme
        AppTheme.REMUXA -> RemuxaColorScheme
        AppTheme.DYNAMIC -> DynamicColorScheme(context)
        AppTheme.CATPPUCCIN -> CatppuccinColorScheme
        AppTheme.NORD -> NordColorScheme
        AppTheme.MONOCHROME -> MonochromeColorScheme
    }
    return scheme.getColorScheme(
        isDark = isDark,
        isAmoled = isAmoled,
    )
}
