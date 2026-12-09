package app.remuxa.presentation.tracks

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.remuxa.R
import app.remuxa.mkmedia.MediaLanguage
import app.remuxa.mkmedia.MediaTrack
import app.remuxa.mkmedia.TrackFlag
import app.remuxa.presentation.components.AccentBadge
import app.remuxa.presentation.components.BadgeFlowRow
import app.remuxa.presentation.components.ExcludedBadge
import app.remuxa.presentation.components.FormDialog
import app.remuxa.presentation.components.FormField
import app.remuxa.presentation.components.InfoBadge
import app.remuxa.presentation.components.MediaCollectionScaffold
import app.remuxa.presentation.components.MediaList
import app.remuxa.presentation.components.SelectionState
import app.remuxa.presentation.components.SwipeableMediaCard
import app.remuxa.presentation.components.editBottomAction
import app.remuxa.presentation.components.editSwipeAction
import app.remuxa.presentation.components.excludeSwipeAction
import app.remuxa.presentation.components.extractBottomAction
import app.remuxa.presentation.components.formatSpecs
import app.remuxa.presentation.components.iconRes
import app.remuxa.presentation.components.invertExcludeBottomAction
import app.remuxa.presentation.components.labelRes
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private val TRACK_FLAGS_SAVER =
    Saver<Set<TrackFlag>, List<String>>(
        save = { flags -> flags.map { it.name } },
        restore = { names -> names.map(TrackFlag::valueOf).toSet() },
    )

@Composable
fun TracksScreen(
    tracks: List<MediaTrack>,
    isModified: Boolean,
    snackbarHostState: SnackbarHostState,
    onImportTracks: () -> Unit,
    onExtractTrack: (index: Int) -> Unit,
    onUpdateTrack: (index: Int, name: String, language: String, flags: Set<TrackFlag>) -> Unit,
    onSetTrackExcluded: (index: Int, isExcluded: Boolean) -> Unit,
    onInvertTracksExcluded: (trackIds: Set<Long>) -> Unit,
    onMoveTrack: (fromIndex: Int, toIndex: Int) -> Unit,
) {
    var editingTrackIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()

    MediaCollectionScaffold(
        title = stringResource(R.string.tab_tracks),
        isModified = isModified,
        addActionTitle = stringResource(R.string.import_tracks),
        onAdd = onImportTracks,
        items = tracks,
        key = { it.id },
        snackbarHostState = snackbarHostState,
        bottomActions = { selectedItems, clearSelection ->
            buildList {
                if (selectedItems.size == 1) {
                    val targetIndex = selectedItems.single().index
                    add(
                        extractBottomAction {
                            clearSelection()
                            onExtractTrack(targetIndex)
                        },
                    )
                }
                add(
                    invertExcludeBottomAction(allExcluded = selectedItems.all { it.isExcluded }) {
                        onInvertTracksExcluded(selectedItems.mapTo(HashSet()) { it.id })
                        clearSelection()
                    },
                )
                if (selectedItems.size == 1) {
                    val targetIndex = selectedItems.single().index
                    add(
                        editBottomAction {
                            clearSelection()
                            editingTrackIndex = targetIndex
                        },
                    )
                }
            }
        },
    ) { contentPadding, selection ->
        TracksContent(
            tracks = tracks,
            selection = selection,
            contentPadding = contentPadding,
            listState = listState,
            onSetTrackExcluded = onSetTrackExcluded,
            onMoveTrack = onMoveTrack,
            onClickEdit = { editingTrackIndex = it },
        )
    }

    tracks.getOrNull(editingTrackIndex ?: -1)?.let { track ->
        EditTrackDialog(
            track = track,
            onDismiss = { editingTrackIndex = null },
            onConfirm = { name, language, flags ->
                onUpdateTrack(track.index, name, language, flags)
                editingTrackIndex = null
            },
        )
    }
}

@Composable
private fun TracksContent(
    tracks: List<MediaTrack>,
    selection: SelectionState<Long>,
    contentPadding: PaddingValues,
    listState: LazyListState,
    onSetTrackExcluded: (index: Int, isExcluded: Boolean) -> Unit,
    onMoveTrack: (fromIndex: Int, toIndex: Int) -> Unit,
    onClickEdit: (index: Int) -> Unit,
) {
    val reorderableTracks = remember { tracks.toMutableStateList() }
    var dragFromIndex by remember { mutableStateOf<Int?>(null) }
    val reorderableState = rememberReorderableLazyListState(listState, contentPadding) { from, to ->
        reorderableTracks.add(to.index, reorderableTracks.removeAt(from.index))
    }

    LaunchedEffect(tracks) {
        if (!reorderableState.isAnyItemDragging) {
            reorderableTracks.clear()
            reorderableTracks.addAll(tracks)
        }
    }

    MediaList(
        items = reorderableTracks,
        key = { it.id },
        emptyIcon = R.drawable.ic_tracks,
        emptyTitle = stringResource(R.string.no_tracks),
        contentPadding = contentPadding,
        listState = listState,
    ) { track ->
        ReorderableItem(reorderableState, track.id) { isDragging ->
            val typeLabel = stringResource(track.type.labelRes)
            SwipeableMediaCard(
                icon = track.type.iconRes,
                title = track.name.ifBlank {
                    stringResource(
                        R.string.track_fallback_name,
                        typeLabel,
                        track.index + 1,
                    )
                },
                itemKey = track.id,
                selection = selection,
                modifier = Modifier.animateItem(),
                subtitle = track.formatSpecs().joinToString(" • "),
                isExcluded = track.isExcluded,
                elevation = trackCardElevation(isDragging),
                isSwipeEnabled = !selection.isActive && !isDragging,
                startAction = excludeSwipeAction(track.isExcluded) {
                    onSetTrackExcluded(track.index, !track.isExcluded)
                },
                endAction = editSwipeAction { onClickEdit(track.index) },
                trailing = {
                    if (!selection.isActive) {
                        Icon(
                            painter = painterResource(R.drawable.ic_drag_handle),
                            contentDescription = stringResource(R.string.action_reorder),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(36.dp)
                                .padding(8.dp)
                                .draggableHandle(
                                    onDragStarted = {
                                        dragFromIndex = reorderableTracks
                                            .indexOfFirst { it.id == track.id }
                                            .takeIf { it >= 0 }
                                    },
                                    onDragStopped = {
                                        val fromIndex = dragFromIndex ?: return@draggableHandle
                                        dragFromIndex = null
                                        val toIndex = reorderableTracks.indexOfFirst { it.id == track.id }
                                        if (toIndex >= 0 && fromIndex != toIndex) {
                                            onMoveTrack(fromIndex, toIndex)
                                        }
                                    },
                                ),
                        )
                    }
                },
                badges = {
                    if (track.isExcluded) ExcludedBadge()
                    AccentBadge(
                        track.language.ifBlank {
                            MediaLanguage.UNDETERMINED_LANGUAGE
                        },
                    )
                    track.flags.forEach { flag ->
                        InfoBadge(stringResource(flag.labelRes))
                    }
                },
            )
        }
    }
}

@Composable
private fun trackCardElevation(isDragging: Boolean): Dp {
    val elevation = ListItemDefaults.elevation()
    return if (isDragging) elevation.draggedElevation else elevation.elevation
}

@Composable
private fun EditTrackDialog(
    track: MediaTrack,
    onDismiss: () -> Unit,
    onConfirm: (name: String, language: String, flags: Set<TrackFlag>) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(track.name) }
    var language by rememberSaveable { mutableStateOf(track.language) }
    var flags by rememberSaveable(stateSaver = TRACK_FLAGS_SAVER) { mutableStateOf(track.flags) }
    var hasLanguageError by rememberSaveable { mutableStateOf(false) }
    val normalizedLanguage = remember(language) { MediaLanguage.normalize(language) }
    val languageHint = when {
        hasLanguageError -> null
        normalizedLanguage != null &&
            normalizedLanguage.isNotEmpty() &&
            normalizedLanguage != language.trim() ->
            stringResource(R.string.language_resolved_hint, normalizedLanguage)
        else -> stringResource(R.string.language_hint)
    }

    FormDialog(
        title = stringResource(R.string.edit_track, track.index + 1),
        onDismiss = onDismiss,
        onConfirm = {
            if (normalizedLanguage == null) {
                hasLanguageError = true
            } else {
                onConfirm(name.trim(), normalizedLanguage, flags)
            }
        },
    ) {
        FormField(name, { name = it }, stringResource(R.string.track_name_label))
        FormField(
            value = language,
            onValueChange = {
                language = it
                hasLanguageError = false
            },
            label = stringResource(R.string.track_lang_label),
            isError = hasLanguageError,
            hint = languageHint,
        )
        if (hasLanguageError) {
            Text(
                text = stringResource(R.string.invalid_language),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        BadgeFlowRow {
            TrackFlag.entries.forEach { flag ->
                FilterChip(
                    selected = flag in flags,
                    onClick = {
                        flags = if (flag in flags) flags - flag else flags + flag
                    },
                    label = { Text(stringResource(flag.labelRes)) },
                )
            }
        }
    }
}
