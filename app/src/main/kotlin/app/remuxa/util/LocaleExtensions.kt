package app.remuxa.util

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import app.remuxa.R
import app.remuxa.data.preferences.AppPreferences
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

private fun Locale.capitalizedDisplayName(inLocale: Locale): String =
    getDisplayName(inLocale).replaceFirstChar {
        if (it.isLowerCase()) it.titlecase(inLocale) else it.toString()
    }

data class AppLocale(
    val tag: String,
    val displayName: String,
    val nativeDisplayName: String?,
)

/**
 * Reads supported locales declared in `res/xml/locales_config.xml`.
 */
fun Context.getSupportedLocales(): List<AppLocale> {
    val locales = buildList {
        resources.getXml(R.xml.locales_config).use { parser ->
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "locale") {
                    for (i in 0 until parser.attributeCount) {
                        if (parser.getAttributeName(i) == "name") {
                            val tag = parser.getAttributeValue(i)
                            val locale = Locale.forLanguageTag(tag)
                            val nativeName = locale.capitalizedDisplayName(locale)
                            val currentLocale = resources.configuration.locales[0] ?: Locale.getDefault()
                            val localizedName = locale.capitalizedDisplayName(currentLocale)
                            add(
                                AppLocale(
                                    tag = tag,
                                    displayName = nativeName,
                                    nativeDisplayName = localizedName.takeIf { it != nativeName },
                                ),
                            )
                        }
                    }
                }
                eventType = parser.next()
            }
        }
    }.sortedBy { it.displayName }

    return listOf(
        AppLocale(tag = "", displayName = getString(R.string.label_system_default), nativeDisplayName = null),
    ) +
        locales
}

/**
 * Gets the currently active per-app language tag (`""` for system default).
 */
fun Context.getCurrentAppLocaleTag(preferences: AppPreferences): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val localeManager = getSystemService(LocaleManager::class.java)
        return localeManager?.applicationLocales?.get(0)?.toLanguageTag().orEmpty()
    }
    return preferences.appLanguage.value
}

/**
 * Updates the active per-app language tag (`""` resets to system default).
 * Returns true if the caller should recreate the Activity (pre-Android 13).
 */
fun Context.setAppLocaleTag(tag: String, preferences: AppPreferences): Boolean {
    preferences.appLanguage.value = tag
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val localeManager = getSystemService(LocaleManager::class.java)
        val localeList = if (tag.isEmpty()) {
            LocaleList.getEmptyLocaleList()
        } else {
            LocaleList.forLanguageTags(
                tag,
            )
        }
        localeManager?.applicationLocales = localeList
        // Android 13+ recreates the activity automatically when application locales change
        return false
    }
    return true
}

/**
 * Applies the saved per-app locale on Android 8–12 (API 26–32).
 * On Android 13+, the system [LocaleManager] already handles per-app locales natively.
 */
fun Context.prepareLocaleContext(preferences: AppPreferences): Context {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return this
    val tag = preferences.appLanguage.value
    if (tag.isEmpty()) return this

    val locale = Locale.forLanguageTag(tag)
    Locale.setDefault(locale)
    val overrideConf = Configuration(resources.configuration).apply {
        setLocale(locale)
        setLayoutDirection(locale)
    }
    return createConfigurationContext(overrideConf)
}
