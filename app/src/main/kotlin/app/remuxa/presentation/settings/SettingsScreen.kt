package app.remuxa.presentation.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.remuxa.BuildConfig
import app.remuxa.R
import app.remuxa.data.preferences.LocalAppPreferences
import app.remuxa.data.preferences.TabletUiMode
import app.remuxa.data.preferences.ThemeMode
import app.remuxa.presentation.components.AppBar
import app.remuxa.presentation.components.Scaffold
import app.remuxa.presentation.settings.components.SettingsDivider
import app.remuxa.presentation.settings.components.SettingsIconBadge
import app.remuxa.presentation.settings.components.SettingsNavigationRow
import app.remuxa.presentation.settings.components.SettingsRadioDialog
import app.remuxa.presentation.settings.components.SettingsSection
import app.remuxa.presentation.settings.components.SettingsSwitchRow
import app.remuxa.presentation.settings.components.SettingsTextDialog
import app.remuxa.presentation.settings.components.SettingsValueRow
import app.remuxa.presentation.settings.components.ThemeSelectorSection
import app.remuxa.presentation.theme.LocalIsDarkTheme
import app.remuxa.presentation.util.plus
import app.remuxa.util.getCurrentAppLocaleTag
import app.remuxa.util.getSupportedLocales
import app.remuxa.util.isTabletUi

private enum class SettingsCategory(
    @get:StringRes val titleRes: Int,
    @get:DrawableRes val iconRes: Int,
) {
    APPEARANCE(
        titleRes = R.string.settings_category_appearance,
        iconRes = R.drawable.ic_palette,
    ),
    DISPLAY(
        titleRes = R.string.settings_category_display,
        iconRes = R.drawable.ic_language,
    ),
    EDITOR(
        titleRes = R.string.settings_category_editor,
        iconRes = R.drawable.ic_tune,
    ),
    INTERACTION(
        titleRes = R.string.settings_category_interaction,
        iconRes = R.drawable.ic_vibration,
    ),
}

private val CHAPTER_DURATION_OPTIONS_SEC = listOf(30, 60, 120, 300)

@Composable
fun SettingsScreen(
    onNavigateUp: () -> Unit,
    onOpenLanguage: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val isTablet = isTabletUi()
    var showTabletModeDialog by rememberSaveable { mutableStateOf(false) }
    var showOutputSuffixDialog by rememberSaveable { mutableStateOf(false) }
    var showChapterDurationDialog by rememberSaveable { mutableStateOf(false) }
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategory.APPEARANCE) }

    val preferences = LocalAppPreferences.current
    val tabletUiMode by preferences.tabletUiMode.state.collectAsState()
    val outputFileSuffix by preferences.outputFileSuffix.state.collectAsState()
    val chapterDurationSec by preferences.defaultChapterDurationSec.state.collectAsState()

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.settings_title),
                navigateUp = onNavigateUp,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { contentPadding ->
        if (isTablet) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
            ) {
                SettingsSidebar(
                    selectedCategory = selectedCategory,
                    onSelectCategory = { selectedCategory = it },
                    onOpenAbout = onOpenAbout,
                    modifier = Modifier
                        .width(280.dp)
                        .fillMaxHeight(),
                )
                VerticalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                AnimatedContent(
                    targetState = selectedCategory,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    label = "settingsDetailPane",
                ) { category ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(24.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        item {
                            when (category) {
                                SettingsCategory.APPEARANCE -> AppearanceSection()
                                SettingsCategory.DISPLAY -> DisplaySection(
                                    onOpenLanguage = onOpenLanguage,
                                    onClickTabletMode = { showTabletModeDialog = true },
                                )
                                SettingsCategory.EDITOR -> EditorSection(
                                    onClickOutputSuffix = { showOutputSuffixDialog = true },
                                    onClickChapterDuration = { showChapterDurationDialog = true },
                                )
                                SettingsCategory.INTERACTION -> InteractionSection()
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item { AppearanceSection() }
                item {
                    DisplaySection(
                        onOpenLanguage = onOpenLanguage,
                        onClickTabletMode = { showTabletModeDialog = true },
                    )
                }
                item {
                    EditorSection(
                        onClickOutputSuffix = { showOutputSuffixDialog = true },
                        onClickChapterDuration = { showChapterDurationDialog = true },
                    )
                }
                item { InteractionSection() }
                item { AboutSection(onOpenAbout = onOpenAbout) }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }

    if (showTabletModeDialog) {
        SettingsRadioDialog(
            title = stringResource(R.string.pref_tablet_mode),
            options = TabletUiMode.entries,
            selectedOption = tabletUiMode,
            optionLabel = { stringResource(it.titleRes) },
            onSelect = { preferences.tabletUiMode.value = it },
            onDismiss = { showTabletModeDialog = false },
        )
    }

    if (showOutputSuffixDialog) {
        SettingsTextDialog(
            title = stringResource(R.string.pref_output_suffix),
            initialValue = outputFileSuffix,
            hint = stringResource(R.string.pref_output_suffix_example),
            onConfirm = { preferences.outputFileSuffix.value = it },
            onDismiss = { showOutputSuffixDialog = false },
        )
    }

    if (showChapterDurationDialog) {
        SettingsRadioDialog(
            title = stringResource(R.string.pref_default_chapter_duration),
            options = CHAPTER_DURATION_OPTIONS_SEC,
            selectedOption = chapterDurationSec,
            optionLabel = { formatChapterDuration(it) },
            onSelect = { preferences.defaultChapterDurationSec.value = it },
            onDismiss = { showChapterDurationDialog = false },
        )
    }
}

@Composable
private fun SettingsSidebar(
    selectedCategory: SettingsCategory,
    onSelectCategory: (SettingsCategory) -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsCategory.entries.forEach { category ->
            item(key = category.name) {
                val isSelected = category == selectedCategory
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelectCategory(category) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsIconBadge(
                            icon = category.iconRes,
                            isHighlighted = isSelected,
                        )
                        Text(
                            text = stringResource(category.titleRes),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        item(key = "about") {
            Spacer(Modifier.height(8.dp))
            AboutSection(onOpenAbout = onOpenAbout)
        }
    }
}

@Composable
private fun AppearanceSection() {
    val preferences = LocalAppPreferences.current
    val themeMode by preferences.themeMode.state.collectAsState()
    val appTheme by preferences.appTheme.state.collectAsState()
    val isAmoled by preferences.isAmoled.state.collectAsState()
    val isDark = LocalIsDarkTheme.current

    SettingsSection(title = stringResource(R.string.settings_category_appearance)) {
        ThemeSelectorSection(
            selectedMode = themeMode,
            onSelectMode = { preferences.themeMode.value = it },
            selectedTheme = appTheme,
            isDark = isDark,
            isAmoled = isAmoled,
            onSelectTheme = { preferences.appTheme.value = it },
        )
        AnimatedVisibility(visible = themeMode != ThemeMode.LIGHT) {
            Column {
                SettingsDivider()
                SettingsSwitchRow(
                    icon = R.drawable.ic_contrast,
                    title = stringResource(R.string.pref_pure_black),
                    checked = isAmoled,
                    onCheckedChange = { preferences.isAmoled.value = it },
                )
            }
        }
    }
}

@Composable
private fun DisplaySection(
    onOpenLanguage: () -> Unit,
    onClickTabletMode: () -> Unit,
) {
    val context = LocalContext.current
    val preferences = LocalAppPreferences.current
    val tabletUiMode by preferences.tabletUiMode.state.collectAsState()
    val savedLang by preferences.appLanguage.state.collectAsState()

    val currentLanguageLabel = remember(context, savedLang) {
        val activeTag = context.getCurrentAppLocaleTag(preferences)
        context.getSupportedLocales()
            .firstOrNull { it.tag.equals(activeTag, ignoreCase = true) }
            ?.displayName
            ?: context.getString(R.string.label_system_default)
    }

    SettingsSection(title = stringResource(R.string.settings_category_display)) {
        SettingsNavigationRow(
            icon = R.drawable.ic_language,
            title = stringResource(R.string.pref_app_language),
            subtitle = currentLanguageLabel,
            onClick = onOpenLanguage,
        )
        SettingsDivider()
        SettingsValueRow(
            icon = R.drawable.ic_tablet,
            title = stringResource(R.string.pref_tablet_mode),
            subtitle = stringResource(tabletUiMode.titleRes),
            onClick = onClickTabletMode,
        )
    }
}

@Composable
private fun EditorSection(
    onClickOutputSuffix: () -> Unit,
    onClickChapterDuration: () -> Unit,
) {
    val preferences = LocalAppPreferences.current
    val defaultWrapDetails by preferences.defaultWrapDetails.state.collectAsState()
    val confirmDiscard by preferences.confirmDiscardChanges.state.collectAsState()
    val outputSuffix by preferences.outputFileSuffix.state.collectAsState()
    val chapterDurationSec by preferences.defaultChapterDurationSec.state.collectAsState()
    val useFilenameAsTrackName by preferences.useFilenameAsTrackName.state.collectAsState()

    SettingsSection(title = stringResource(R.string.settings_category_editor)) {
        SettingsSwitchRow(
            icon = R.drawable.ic_wrap_text,
            title = stringResource(R.string.pref_default_wrap_details),
            checked = defaultWrapDetails,
            onCheckedChange = { preferences.defaultWrapDetails.value = it },
        )
        SettingsDivider()
        SettingsSwitchRow(
            icon = R.drawable.ic_tracks,
            title = stringResource(R.string.pref_use_filename_as_track_name),
            checked = useFilenameAsTrackName,
            onCheckedChange = { preferences.useFilenameAsTrackName.value = it },
        )
        SettingsDivider()
        SettingsSwitchRow(
            icon = R.drawable.ic_info,
            title = stringResource(R.string.pref_confirm_discard),
            checked = confirmDiscard,
            onCheckedChange = { preferences.confirmDiscardChanges.value = it },
        )
        SettingsDivider()
        SettingsValueRow(
            icon = R.drawable.ic_save,
            title = stringResource(R.string.pref_output_suffix),
            subtitle = outputSuffix.ifBlank { stringResource(R.string.pref_output_suffix_empty) },
            onClick = onClickOutputSuffix,
        )
        SettingsDivider()
        SettingsValueRow(
            icon = R.drawable.ic_timer,
            title = stringResource(R.string.pref_default_chapter_duration),
            subtitle = formatChapterDuration(chapterDurationSec),
            onClick = onClickChapterDuration,
        )
    }
}

@Composable
private fun InteractionSection() {
    val preferences = LocalAppPreferences.current
    val hapticFeedback by preferences.hapticFeedback.state.collectAsState()

    SettingsSection(title = stringResource(R.string.settings_category_interaction)) {
        SettingsSwitchRow(
            icon = R.drawable.ic_vibration,
            title = stringResource(R.string.pref_haptic_feedback),
            checked = hapticFeedback,
            onCheckedChange = { preferences.hapticFeedback.value = it },
        )
    }
}

@Composable
private fun AboutSection(onOpenAbout: () -> Unit) {
    SettingsSection(title = stringResource(R.string.settings_category_about)) {
        SettingsNavigationRow(
            icon = R.drawable.ic_info,
            title = stringResource(R.string.settings_category_about),
            subtitle = BuildConfig.VERSION_NAME,
            onClick = onOpenAbout,
        )
    }
}

@Composable
private fun formatChapterDuration(seconds: Int): String = if (seconds >= 60 && seconds % 60 == 0) {
    stringResource(R.string.chapter_duration_minutes, seconds / 60)
} else {
    stringResource(R.string.chapter_duration_seconds, seconds)
}
