package app.remuxa.presentation.chapters

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.remuxa.R
import app.remuxa.data.preferences.LocalAppPreferences
import app.remuxa.mkmedia.MediaChapter
import app.remuxa.presentation.components.AccentBadge
import app.remuxa.presentation.components.BottomAction
import app.remuxa.presentation.components.FormDialog
import app.remuxa.presentation.components.FormField
import app.remuxa.presentation.components.MediaListScaffold
import app.remuxa.presentation.components.SwipeableMediaCard
import app.remuxa.presentation.components.cardSwipeAction
import app.remuxa.presentation.components.editBottomAction
import app.remuxa.presentation.components.editSwipeAction
import app.remuxa.presentation.components.formatTimecode
import app.remuxa.presentation.components.parseTimecode

@Composable
fun ChaptersScreen(
    chapters: List<MediaChapter>,
    isModified: Boolean,
    snackbarHostState: SnackbarHostState,
    onAddChapter: (title: String, startMs: Long, endMs: Long) -> Unit,
    onUpdateChapter: (index: Int, title: String, startMs: Long, endMs: Long) -> Unit,
    onDeleteChapter: (index: Int) -> Unit,
    onDeleteChapters: (indices: Set<Int>) -> Unit,
) {
    var editingChapterIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var isAddingChapter by rememberSaveable { mutableStateOf(false) }

    MediaListScaffold(
        title = stringResource(R.string.tab_chapters),
        isModified = isModified,
        addActionTitle = stringResource(R.string.add_chapter),
        onAdd = { isAddingChapter = true },
        items = chapters,
        key = { it.index },
        emptyIcon = R.drawable.ic_chapters,
        emptyTitle = stringResource(R.string.no_chapters),
        snackbarHostState = snackbarHostState,
        bottomActions = { selectedItems, clearSelection ->
            buildList {
                if (selectedItems.size == 1) {
                    val targetIndex = selectedItems.single().index
                    add(
                        editBottomAction {
                            clearSelection()
                            editingChapterIndex = targetIndex
                        },
                    )
                }
                add(
                    BottomAction(
                        title = stringResource(R.string.action_delete),
                        icon = R.drawable.ic_delete,
                        tint = MaterialTheme.colorScheme.error,
                        onClick = {
                            onDeleteChapters(selectedItems.mapTo(HashSet()) { it.index })
                            clearSelection()
                        },
                    ),
                )
            }
        },
    ) { chapter, selection ->
        SwipeableMediaCard(
            icon = R.drawable.ic_chapters,
            title = chapter.title.ifBlank {
                stringResource(R.string.chapter_fallback_name, chapter.index + 1)
            },
            itemKey = chapter.index,
            selection = selection,
            modifier = Modifier.animateItem(),
            subtitle = "${formatTimecode(chapter.startMs)} – ${formatTimecode(chapter.endMs)}",
            monospaceSubtitle = true,
            startAction = cardSwipeAction(
                icon = R.drawable.ic_delete,
                contentDescription = stringResource(R.string.action_delete),
                background = MaterialTheme.colorScheme.errorContainer,
                onSwipe = { onDeleteChapter(chapter.index) },
            ),
            endAction = editSwipeAction { editingChapterIndex = chapter.index },
            badges = {
                AccentBadge(formatTimecode(chapter.endMs - chapter.startMs, includeMillis = false))
            },
        )
    }

    chapters.getOrNull(editingChapterIndex ?: -1)?.let { chapter ->
        ChapterDialog(
            title = stringResource(R.string.edit_chapter, chapter.index + 1),
            initialTitle = chapter.title,
            initialStartMs = chapter.startMs,
            initialEndMs = chapter.endMs,
            onDismiss = { editingChapterIndex = null },
            onConfirm = { title, startMs, endMs ->
                onUpdateChapter(chapter.index, title, startMs, endMs)
                editingChapterIndex = null
            },
        )
    }

    if (isAddingChapter) {
        val preferences = LocalAppPreferences.current
        val defaultDurationMs = preferences.defaultChapterDurationSec.value * 1000L
        val defaultStartMs = chapters.lastOrNull()?.endMs ?: 0L
        ChapterDialog(
            title = stringResource(R.string.new_chapter),
            initialTitle = "",
            initialStartMs = defaultStartMs,
            initialEndMs = defaultStartMs + defaultDurationMs,
            onDismiss = { isAddingChapter = false },
            onConfirm = { title, startMs, endMs ->
                onAddChapter(title, startMs, endMs)
                isAddingChapter = false
            },
        )
    }
}

@Composable
private fun ChapterDialog(
    title: String,
    initialTitle: String,
    initialStartMs: Long,
    initialEndMs: Long,
    onDismiss: () -> Unit,
    onConfirm: (title: String, startMs: Long, endMs: Long) -> Unit,
) {
    var chapterTitle by rememberSaveable { mutableStateOf(initialTitle) }
    var startTimecode by rememberSaveable { mutableStateOf(formatTimecode(initialStartMs)) }
    var endTimecode by rememberSaveable { mutableStateOf(formatTimecode(initialEndMs)) }
    var hasTimeError by rememberSaveable { mutableStateOf(false) }

    FormDialog(
        title = title,
        onDismiss = onDismiss,
        onConfirm = {
            val startMs = parseTimecode(startTimecode)
            val endMs = parseTimecode(endTimecode)
            if (startMs == null || endMs == null || endMs < startMs) {
                hasTimeError = true
            } else {
                onConfirm(chapterTitle.trim(), startMs, endMs)
            }
        },
    ) {
        FormField(chapterTitle, { chapterTitle = it }, stringResource(R.string.chapter_title_label))
        FormField(
            value = startTimecode,
            onValueChange = {
                startTimecode = it
                hasTimeError = false
            },
            label = stringResource(R.string.chapter_start_label),
            isError = hasTimeError,
            hint = stringResource(R.string.time_hint),
        )
        FormField(
            value = endTimecode,
            onValueChange = {
                endTimecode = it
                hasTimeError = false
            },
            label = stringResource(R.string.chapter_end_label),
            isError = hasTimeError,
        )
        if (hasTimeError) {
            Text(
                text = stringResource(R.string.invalid_chapter_times),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
