package app.remuxa.presentation.attachments

import android.text.format.Formatter
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.remuxa.R
import app.remuxa.mkmedia.MediaAttachment
import app.remuxa.presentation.components.AccentBadge
import app.remuxa.presentation.components.ExcludedBadge
import app.remuxa.presentation.components.FormDialog
import app.remuxa.presentation.components.FormField
import app.remuxa.presentation.components.InfoBadge
import app.remuxa.presentation.components.MediaListScaffold
import app.remuxa.presentation.components.SwipeableMediaCard
import app.remuxa.presentation.components.editBottomAction
import app.remuxa.presentation.components.editSwipeAction
import app.remuxa.presentation.components.excludeSwipeAction
import app.remuxa.presentation.components.extractBottomAction
import app.remuxa.presentation.components.invertExcludeBottomAction

@Composable
fun AttachmentsScreen(
    attachments: List<MediaAttachment>,
    isModified: Boolean,
    snackbarHostState: SnackbarHostState,
    onAddAttachment: () -> Unit,
    onExtractAttachment: (index: Int) -> Unit,
    onUpdateAttachment: (index: Int, name: String, mimeType: String, description: String) -> Unit,
    onSetAttachmentExcluded: (index: Int, isExcluded: Boolean) -> Unit,
    onInvertAttachmentsExcluded: (indices: Set<Int>) -> Unit,
) {
    val context = LocalContext.current
    var editingAttachmentIndex by rememberSaveable { mutableStateOf<Int?>(null) }

    MediaListScaffold(
        title = stringResource(R.string.tab_attachments),
        isModified = isModified,
        addActionTitle = stringResource(R.string.add_attachment),
        onAdd = onAddAttachment,
        items = attachments,
        key = { it.index },
        emptyIcon = R.drawable.ic_attachment,
        emptyTitle = stringResource(R.string.no_attachments),
        snackbarHostState = snackbarHostState,
        bottomActions = { selectedItems, clearSelection ->
            buildList {
                if (selectedItems.size == 1) {
                    val targetIndex = selectedItems.single().index
                    add(
                        extractBottomAction {
                            clearSelection()
                            onExtractAttachment(targetIndex)
                        },
                    )
                }
                add(
                    invertExcludeBottomAction(allExcluded = selectedItems.all { it.isExcluded }) {
                        onInvertAttachmentsExcluded(selectedItems.mapTo(HashSet()) { it.index })
                        clearSelection()
                    },
                )
                if (selectedItems.size == 1) {
                    val targetIndex = selectedItems.single().index
                    add(
                        editBottomAction {
                            clearSelection()
                            editingAttachmentIndex = targetIndex
                        },
                    )
                }
            }
        },
    ) { attachment, selection ->
        SwipeableMediaCard(
            icon = R.drawable.ic_attachment,
            title = attachment.name.ifBlank {
                stringResource(R.string.attachment_fallback_name, attachment.index + 1)
            },
            itemKey = attachment.index,
            selection = selection,
            modifier = Modifier.animateItem(),
            subtitle = attachment.description,
            subtitleMaxLines = 2,
            isExcluded = attachment.isExcluded,
            startAction = excludeSwipeAction(attachment.isExcluded) {
                onSetAttachmentExcluded(attachment.index, !attachment.isExcluded)
            },
            endAction = editSwipeAction { editingAttachmentIndex = attachment.index },
            badges = {
                if (attachment.isExcluded) ExcludedBadge()
                if (attachment.mimeType.isNotBlank()) InfoBadge(attachment.mimeType)
                AccentBadge(Formatter.formatShortFileSize(context, attachment.sizeBytes))
            },
        )
    }

    attachments.getOrNull(editingAttachmentIndex ?: -1)?.let { attachment ->
        EditAttachmentDialog(
            attachment = attachment,
            onDismiss = { editingAttachmentIndex = null },
            onConfirm = { name, mimeType, description ->
                onUpdateAttachment(attachment.index, name, mimeType, description)
                editingAttachmentIndex = null
            },
        )
    }
}

@Composable
private fun EditAttachmentDialog(
    attachment: MediaAttachment,
    onDismiss: () -> Unit,
    onConfirm: (name: String, mimeType: String, description: String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(attachment.name) }
    var mimeType by rememberSaveable { mutableStateOf(attachment.mimeType) }
    var description by rememberSaveable { mutableStateOf(attachment.description) }

    FormDialog(
        title = stringResource(R.string.edit_attachment, attachment.index + 1),
        onDismiss = onDismiss,
        onConfirm = { onConfirm(name.trim(), mimeType.trim(), description.trim()) },
    ) {
        FormField(name, { name = it }, stringResource(R.string.attachment_name_label))
        FormField(mimeType, { mimeType = it }, stringResource(R.string.attachment_mime_label))
        FormField(description, { description = it }, stringResource(R.string.attachment_desc_label))
    }
}
