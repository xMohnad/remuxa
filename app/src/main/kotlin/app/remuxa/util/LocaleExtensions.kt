package app.remuxa.util

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import app.remuxa.R
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

private fun Locale.capitalizedDisplayName(inLocale: Locale): String =
    getDisplayName(inLocale).replaceFirstChar {
        if (it.isLowerCase()) it.titlecase(inLocale) else it.toString()
    }

data class AppLocale(
    val tag: String,
    val displayName: String,
    val localizedName: String?,
)

/**
 * Reads supported locales declared in `res/xml/locales_config.xml`.
 */
fun Context.getSupportedLocales(): List<AppLocale> {
    val currentLocale = resources.configuration.locales[0] ?: Locale.getDefault()
    return buildList {
        resources.getXml(R.xml.locales_config).use { parser ->
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "locale") {
                    for (i in 0 until parser.attributeCount) {
                        if (parser.getAttributeName(i) == "name") {
                            val tag = parser.getAttributeValue(i)
                            val locale = Locale.forLanguageTag(tag)
                            val displayName = locale.capitalizedDisplayName(locale)
                            val localizedName = locale.capitalizedDisplayName(currentLocale)
                            add(AppLocale(tag, displayName, localizedName.takeIf { it != displayName }))
                        }
                    }
                }
                eventType = parser.next()
            }
        }

        sortBy { it.displayName }
        add(0, AppLocale("", getString(R.string.label_system_default), null))
    }
}

/**
 * Gets the currently active per-app language tag (`""` for system default).
 */
fun getCurrentAppLocaleTag(): String =
    AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag().orEmpty()

/**
 * Gets the display name of the active per-app locale, or null when using the system default.
 */
fun getCurrentAppLocaleDisplayName(): String? =
    AppCompatDelegate.getApplicationLocales().get(0)?.let { it.capitalizedDisplayName(it) }

/**
 * Updates the active per-app language tag (`""` resets to system default).
 */
fun setAppLocaleTag(tag: String) {
    val locales = if (tag.isEmpty()) {
        LocaleListCompat.getEmptyLocaleList()
    } else {
        LocaleListCompat.forLanguageTags(tag)
    }
    AppCompatDelegate.setApplicationLocales(locales)
}
