package app.remuxa.chapters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.remuxa.home.HomeViewModel

@Composable
fun ChaptersTab() {
    val viewModel = viewModel<HomeViewModel>()
    val media = viewModel.media.collectAsStateWithLifecycle().value ?: return
    val chapters by media.chapters.collectAsStateWithLifecycle()
    val isModified by media.isModified.collectAsStateWithLifecycle()

    ChaptersScreen(
        chapters = chapters,
        isModified = isModified,
        snackbarHostState = viewModel.snackbarHostState,
        onAddChapter = viewModel::addChapter,
        onUpdateChapter = viewModel::updateChapter,
        onDeleteChapter = viewModel::deleteChapter,
        onDeleteChapters = viewModel::deleteChapters,
    )
}
