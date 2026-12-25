package app.remuxa.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.result.ResultEffect
import app.remuxa.Constants
import app.remuxa.R
import app.remuxa.attachments.AttachmentsTab
import app.remuxa.chapters.ChaptersTab
import app.remuxa.data.preferences.LocalAppPreferences
import app.remuxa.overview.OverviewTab
import app.remuxa.tracks.TracksTab
import app.remuxa.ui.components.BottomNavVisibilityEvent
import app.remuxa.ui.components.ProgressDialog
import app.remuxa.ui.navigation.LocalNavigator
import app.remuxa.ui.navigation.Navigator
import app.remuxa.ui.navigation.NavigatorDisplay
import app.remuxa.ui.navigation.SettingsRoute
import app.remuxa.ui.navigation.predictiveBackPop
import app.remuxa.ui.navigation.rememberNavigator
import app.remuxa.ui.navigation.rememberPredictiveBackNavEntryDecorator
import app.remuxa.ui.util.isTabletUi
import soup.compose.material.motion.animation.materialFadeThroughIn
import soup.compose.material.motion.animation.materialFadeThroughOut

@Composable
fun HomeScreen() {
    val viewModel = viewModel<HomeViewModel>()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val media by viewModel.media.collectAsStateWithLifecycle()
    val hasOpenFile = media != null && !uiState.isLoading
    val tabNavigator = rememberNavigator(HomeTab.Overview)
    val navigator = LocalNavigator.current
    val preferences = LocalAppPreferences.current

    var showDiscardChangesDialog by rememberSaveable { mutableStateOf(false) }

    val openFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::openFile)
    }
    val saveCopyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(Constants.MKV_MIME_TYPE),
    ) { uri ->
        uri?.let(viewModel::saveCopy)
    }

    val onOpenFile: () -> Unit = {
        if (media?.isModified?.value == true && preferences.confirmDiscardChanges.value) {
            showDiscardChangesDialog = true
        } else {
            openFileLauncher.launch(Constants.ANY_FILE_MIME_TYPES)
        }
    }
    val onSaveCopy: () -> Unit = { saveCopyLauncher.launch(viewModel.defaultOutputFileName()) }

    val isTablet = isTabletUi()
    val navigationSuiteType = when {
        !hasOpenFile -> NavigationSuiteType.None
        isTablet -> NavigationSuiteType.NavigationRail
        else -> NavigationSuiteType.NavigationBar
    }
    val navigationSuiteState = rememberNavigationSuiteScaffoldState()
    LaunchedEffect(navigationSuiteState, isTablet, hasOpenFile) {
        if (isTablet && hasOpenFile) navigationSuiteState.show()
    }

    ResultEffect<BottomNavVisibilityEvent> { event ->
        if (isTablet || event.isVisible) {
            navigationSuiteState.show()
        } else {
            navigationSuiteState.hide()
        }
    }

    NavigationSuiteScaffold(
        navigationSuiteType = navigationSuiteType,
        state = navigationSuiteState,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationRailContainerColor = MaterialTheme.colorScheme
                .surfaceColorAtElevation(3.dp),
        ),
        navigationItemVerticalArrangement = Arrangement.Center,
        navigationItems = {
            HOME_TABS.fastForEach { tab ->
                HomeTabNavItem(tab, tabNavigator, navigationSuiteType)
            }
        },
    ) {
        // TODO: the loading indicator freezes while the Overview is composed for the first time
        if (uiState.isLoading || media == null) {
            StartScreen(
                isLoading = uiState.isLoading,
                snackbarHostState = viewModel.snackbarHostState,
                onOpenFile = onOpenFile,
                onOpenSettings = { navigator.push(SettingsRoute) },
            )
        } else {
            val tabStateHolder = rememberSaveableStateHolder()
            NavigatorDisplay(
                navigator = tabNavigator,
                entryDecorators = listOf(
                    remember(tabStateHolder) {
                        NavEntryDecorator { entry ->
                            tabStateHolder.SaveableStateProvider(entry.contentKey) { entry.Content() }
                        }
                    },
                    rememberPredictiveBackNavEntryDecorator(tabNavigator),
                ),
                transitionSpec = { TAB_TRANSITION_SPEC },
                popTransitionSpec = { TAB_TRANSITION_SPEC },
                predictivePopTransitionSpec = { predictiveBackPop() },
                entryProvider = entryProvider {
                    entry<HomeTab.Overview> {
                        OverviewTab(
                            onOpenFile = onOpenFile,
                            onSaveCopy = onSaveCopy,
                        )
                    }

                    entry<HomeTab.Tracks> {
                        TracksTab()
                    }

                    entry<HomeTab.Attachments> {
                        AttachmentsTab()
                    }

                    entry<HomeTab.Chapters> {
                        ChaptersTab()
                    }
                },
            )
        }
    }

    uiState.writeProgress?.let { progress ->
        ProgressDialog(
            title = stringResource(uiState.progressTitleRes),
            progress = progress,
            onCancel = viewModel::cancelWrite,
        )
    }

    if (showDiscardChangesDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardChangesDialog = false },
            title = { Text(stringResource(R.string.discard_title)) },
            text = { Text(stringResource(R.string.discard_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardChangesDialog = false
                        openFileLauncher.launch(Constants.ANY_FILE_MIME_TYPES)
                    },
                ) { Text(stringResource(R.string.action_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardChangesDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun HomeTabNavItem(
    tab: HomeTab,
    tabNavigator: Navigator,
    navigationSuiteType: NavigationSuiteType,
) {
    val isSelected = tabNavigator.current == tab
    val options = tab.options()

    NavigationSuiteItem(
        navigationSuiteType = navigationSuiteType,
        selected = isSelected,
        onClick = { if (!isSelected) tabNavigator.replaceAll(tab) },
        icon = {
            Icon(
                painter = options.icon,
                contentDescription = options.title,
            )
        },
        label = {
            Text(
                text = options.title,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

private const val TAB_FADE_DURATION_MS = 200

private val TAB_TRANSITION_SPEC = materialFadeThroughIn(
    initialScale = 1f,
    durationMillis = TAB_FADE_DURATION_MS,
) togetherWith materialFadeThroughOut(durationMillis = TAB_FADE_DURATION_MS)

private val HOME_TABS: List<HomeTab> = listOf(
    HomeTab.Overview,
    HomeTab.Tracks,
    HomeTab.Attachments,
    HomeTab.Chapters,
)
