package app.remuxa.ui.tracks

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.remuxa.Constants
import app.remuxa.mkmedia.MediaTrack
import app.remuxa.presentation.tracks.TracksScreen
import app.remuxa.ui.home.HomeViewModel
import app.remuxa.util.sanitizeFileName

private const val NO_TRACK_ID = -1L

@Composable
fun TracksTab() {
    val viewModel = viewModel<HomeViewModel>()
    val media = viewModel.media.collectAsStateWithLifecycle().value ?: return
    val tracks by media.tracks.collectAsStateWithLifecycle()
    val isModified by media.isModified.collectAsStateWithLifecycle()

    var pendingExtractTrackId by rememberSaveable { mutableLongStateOf(NO_TRACK_ID) }

    val importTracksLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(viewModel::importTracks)
    }
    val extractTrackLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(Constants.ANY_MIME_TYPE),
    ) { uri ->
        if (uri != null && pendingExtractTrackId != NO_TRACK_ID) {
            val trackIndex = tracks.indexOfFirst { it.id == pendingExtractTrackId }
            if (trackIndex >= 0) {
                viewModel.extractTrack(trackIndex, uri)
            }
        }
        pendingExtractTrackId = NO_TRACK_ID
    }

    TracksScreen(
        tracks = tracks,
        isModified = isModified,
        snackbarHostState = viewModel.snackbarHostState,
        onImportTracks = { importTracksLauncher.launch(Constants.ANY_FILE_MIME_TYPES) },
        onExtractTrack = { index ->
            val track = tracks.getOrNull(index) ?: return@TracksScreen
            pendingExtractTrackId = track.id
            extractTrackLauncher.launch(suggestedTrackFileName(track))
        },
        onUpdateTrack = viewModel::updateTrack,
        onSetTrackExcluded = viewModel::setTrackExcluded,
        onInvertTracksExcluded = viewModel::invertTracksExcluded,
        onMoveTrack = viewModel::moveTrack,
    )
}

private fun suggestedTrackFileName(track: MediaTrack): String {
    val rawName = track.name.sanitizeFileName()
    val baseName = rawName.ifBlank { "track_${track.index + 1}" }
    val extension = track.extractExtension
    if (extension.isBlank()) return baseName
    return if (baseName.endsWith(".$extension", ignoreCase = true)) baseName else "$baseName.$extension"
}
