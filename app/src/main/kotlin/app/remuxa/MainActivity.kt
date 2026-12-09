package app.remuxa

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.lifecycleScope
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.result.LocalResultEventBus
import androidx.navigation3.runtime.result.ResultEventBus
import app.remuxa.data.preferences.AppPreferences
import app.remuxa.presentation.about.AboutScreen
import app.remuxa.presentation.about.OpenSourceLicensesScreen
import app.remuxa.presentation.navigation.LocalNavigator
import app.remuxa.presentation.navigation.NavigatorDisplay
import app.remuxa.presentation.navigation.predictiveBackPop
import app.remuxa.presentation.navigation.rememberNavigator
import app.remuxa.presentation.navigation.rememberPredictiveBackNavEntryDecorator
import app.remuxa.presentation.settings.LanguageScreen
import app.remuxa.presentation.settings.SettingsScreen
import app.remuxa.presentation.theme.LocalIsDarkTheme
import app.remuxa.presentation.theme.setComposeContent
import app.remuxa.ui.home.HomeScreen
import app.remuxa.ui.navigation.AboutRoute
import app.remuxa.ui.navigation.HomeRoute
import app.remuxa.ui.navigation.LanguageRoute
import app.remuxa.ui.navigation.OpenSourceLicensesRoute
import app.remuxa.ui.navigation.SettingsRoute
import app.remuxa.util.prepareLocaleContext
import app.remuxa.util.prepareTabletUiContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        val preferences = AppPreferences.getInstance(newBase)
        val localizedContext = newBase.prepareLocaleContext(preferences)
        super.attachBaseContext(localizedContext.prepareTabletUiContext(preferences.tabletUiMode.value))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Do not let the launcher create a new activity http://stackoverflow.com/questions/16283079
        if (!isTaskRoot) {
            finish()
            return
        }

        val preferences = AppPreferences.getInstance(this)
        preferences.tabletUiMode.state
            .drop(1)
            .onEach { recreate() }
            .launchIn(lifecycleScope)

        setComposeContent(preferences) {
            val isDarkTheme = LocalIsDarkTheme.current
            val statusBarBackgroundColor = MaterialTheme.colorScheme.surfaceContainer
            LaunchedEffect(isDarkTheme, statusBarBackgroundColor) {
                // Draw edge-to-edge and set system bars color to transparent
                val lightStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK)
                val darkStyle = SystemBarStyle.dark(Color.TRANSPARENT)
                enableEdgeToEdge(
                    statusBarStyle = if (statusBarBackgroundColor.luminance() > 0.5) {
                        lightStyle
                    } else {
                        darkStyle
                    },
                    navigationBarStyle = if (isDarkTheme) darkStyle else lightStyle,
                )
            }

            val navigator = rememberNavigator(HomeRoute)
            val resultEventBus = remember { ResultEventBus() }
            CompositionLocalProvider(
                LocalNavigator provides navigator,
                LocalResultEventBus provides resultEventBus,
            ) {
                NavigatorDisplay(
                    navigator = navigator,
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberPredictiveBackNavEntryDecorator(navigator),
                    ),
                    predictivePopTransitionSpec = { predictiveBackPop() },
                    entryProvider = entryProvider {
                        entry<HomeRoute> {
                            HomeScreen()
                        }
                        entry<SettingsRoute> {
                            SettingsScreen(
                                onNavigateUp = { navigator.pop() },
                                onOpenLanguage = { navigator.push(LanguageRoute) },
                                onOpenAbout = { navigator.push(AboutRoute) },
                            )
                        }
                        entry<LanguageRoute> {
                            LanguageScreen(
                                onNavigateUp = { navigator.pop() },
                            )
                        }
                        entry<AboutRoute> {
                            AboutScreen(
                                onNavigateUp = { navigator.pop() },
                                onOpenLicenses = { navigator.push(OpenSourceLicensesRoute) },
                            )
                        }
                        entry<OpenSourceLicensesRoute> {
                            OpenSourceLicensesScreen(
                                onNavigateUp = { navigator.pop() },
                            )
                        }
                    },
                )
            }
        }
    }
}
