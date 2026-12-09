package app.remuxa.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit
import app.remuxa.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(@get:StringRes val titleRes: Int) {
    SYSTEM(R.string.theme_mode_system),
    LIGHT(R.string.theme_mode_light),
    DARK(R.string.theme_mode_dark),
}

enum class AppTheme(@get:StringRes val titleRes: Int) {
    CATPPUCCIN(R.string.theme_catppuccin),
    DYNAMIC(R.string.theme_dynamic),
    MONOCHROME(R.string.theme_monochrome),
    NORD(R.string.theme_nord),
    REMUXA(R.string.theme_remuxa),
    TOKYO_NIGHT(R.string.theme_tokyo_night),
}

enum class TabletUiMode(@get:StringRes val titleRes: Int) {
    AUTOMATIC(R.string.tablet_mode_auto),
    ALWAYS(R.string.tablet_mode_always),
    LANDSCAPE(R.string.tablet_mode_landscape),
    NEVER(R.string.tablet_mode_never),
}

/** Lightweight reactive preference wrapper backed by [SharedPreferences]. */
class Preference<T>(
    private val key: String,
    private val defaultValue: T,
    private val read: (SharedPreferences, String, T) -> T,
    private val write: (SharedPreferences.Editor, String, T) -> Unit,
    private val prefs: SharedPreferences,
) {
    private val _state = MutableStateFlow(read(prefs, key, defaultValue))
    val state: StateFlow<T> = _state.asStateFlow()

    var value: T
        get() = _state.value
        set(newValue) {
            if (_state.value == newValue) return
            prefs.edit { write(this, key, newValue) }
            _state.value = newValue
        }

    fun reset() {
        value = defaultValue
    }
}

class AppPreferences private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val themeMode: Preference<ThemeMode> = enumPreference(
        key = "theme_mode",
        defaultValue = ThemeMode.SYSTEM,
        entries = ThemeMode.entries,
    )

    val appTheme: Preference<AppTheme> = enumPreference(
        key = "app_theme",
        defaultValue = AppTheme.TOKYO_NIGHT,
        entries = AppTheme.entries,
    )

    val isAmoled: Preference<Boolean> = booleanPreference(
        key = "theme_dark_amoled",
        defaultValue = false,
    )

    val appLanguage: Preference<String> = stringPreference(
        key = "app_language",
        defaultValue = "",
    )

    val tabletUiMode: Preference<TabletUiMode> = enumPreference(
        key = "tablet_ui_mode",
        defaultValue = TabletUiMode.AUTOMATIC,
        entries = TabletUiMode.entries,
    )

    val defaultWrapDetails: Preference<Boolean> = booleanPreference(
        key = "default_wrap_details",
        defaultValue = false,
    )

    val confirmDiscardChanges: Preference<Boolean> = booleanPreference(
        key = "confirm_discard_changes",
        defaultValue = true,
    )

    val outputFileSuffix: Preference<String> = stringPreference(
        key = "output_file_suffix",
        defaultValue = "",
    )

    val defaultChapterDurationSec: Preference<Int> = intPreference(
        key = "default_chapter_duration_sec",
        defaultValue = DEFAULT_CHAPTER_DURATION_SEC,
    )

    val useFilenameAsTrackName: Preference<Boolean> = booleanPreference(
        key = "use_filename_as_track_name",
        defaultValue = true,
    )

    val hapticFeedback: Preference<Boolean> = booleanPreference(
        key = "haptic_feedback",
        defaultValue = true,
    )

    private fun booleanPreference(key: String, defaultValue: Boolean): Preference<Boolean> =
        Preference(
            key = key,
            defaultValue = defaultValue,
            read = { sp, k, def -> sp.getBoolean(k, def) },
            write = { editor, k, v -> editor.putBoolean(k, v) },
            prefs = prefs,
        )

    private fun intPreference(key: String, defaultValue: Int): Preference<Int> =
        Preference(
            key = key,
            defaultValue = defaultValue,
            read = { sp, k, def -> sp.getInt(k, def) },
            write = { editor, k, v -> editor.putInt(k, v) },
            prefs = prefs,
        )

    private fun stringPreference(key: String, defaultValue: String): Preference<String> =
        Preference(
            key = key,
            defaultValue = defaultValue,
            read = { sp, k, def -> sp.getString(k, def) ?: def },
            write = { editor, k, v -> editor.putString(k, v) },
            prefs = prefs,
        )

    private fun <E : Enum<E>> enumPreference(
        key: String,
        defaultValue: E,
        entries: List<E>,
    ): Preference<E> = Preference(
        key = key,
        defaultValue = defaultValue,
        read = { sp, k, def ->
            val stored = sp.getString(k, null) ?: return@Preference def
            entries.firstOrNull { it.name == stored } ?: def
        },
        write = { editor, k, v -> editor.putString(k, v.name) },
        prefs = prefs,
    )

    companion object {
        private const val PREFS_NAME = "remuxa_preferences"
        const val DEFAULT_CHAPTER_DURATION_SEC = 60

        @Volatile
        private var instance: AppPreferences? = null

        fun getInstance(context: Context): AppPreferences =
            instance ?: synchronized(this) {
                instance ?: AppPreferences(context.applicationContext ?: context).also {
                    instance = it
                }
            }
    }
}

val LocalAppPreferences = staticCompositionLocalOf<AppPreferences> {
    error("LocalAppPreferences not initialized!")
}
