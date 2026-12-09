package app.remuxa.ui.overview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.result.LocalResultEventBus
import app.remuxa.presentation.navigation.LocalNavigator
import app.remuxa.presentation.overview.OverviewScreen
import app.remuxa.ui.home.HomeViewModel
import app.remuxa.ui.home.OpenFileEvent
import app.remuxa.ui.home.SaveCopyEvent
import app.remuxa.ui.navigation.SettingsRoute

@Composable
fun OverviewTab() {
    val viewModel = viewModel<HomeViewModel>()
    val resultEventBus = LocalResultEventBus.current
    val navigator = LocalNavigator.current
    val media = viewModel.media.collectAsStateWithLifecycle().value ?: return
    val info by media.info.collectAsStateWithLifecycle()
    val tracks by media.tracks.collectAsStateWithLifecycle()
    val chapters by media.chapters.collectAsStateWithLifecycle()
    val attachments by media.attachments.collectAsStateWithLifecycle()
    val isModified by media.isModified.collectAsStateWithLifecycle()
    val dumpText by media.dump.collectAsStateWithLifecycle()

    OverviewScreen(
        info = info,
        trackCount = tracks.size,
        chapterCount = chapters.size,
        attachmentCount = attachments.size,
        dumpText = dumpText,
        isModified = isModified,
        snackbarHostState = viewModel.snackbarHostState,
        onUpdateTitle = viewModel::updateTitle,
        onOpenFile = { resultEventBus.sendResult(OpenFileEvent) },
        onSaveCopy = { resultEventBus.sendResult(SaveCopyEvent) },
        onOpenSettings = { navigator.push(SettingsRoute) },
        onCopied = viewModel::notifyCopied,
    )
}
