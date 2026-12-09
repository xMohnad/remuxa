package app.remuxa.ui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute : NavKey

@Serializable
data object SettingsRoute : NavKey

@Serializable
data object LanguageRoute : NavKey

@Serializable
data object AboutRoute : NavKey

@Serializable
data object OpenSourceLicensesRoute : NavKey
