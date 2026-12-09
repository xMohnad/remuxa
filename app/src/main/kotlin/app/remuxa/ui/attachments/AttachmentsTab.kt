package app.remuxa.ui.attachments

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.remuxa.Constants
import app.remuxa.presentation.attachments.AttachmentsScreen
import app.remuxa.ui.home.HomeViewModel
import app.remuxa.util.sanitizeFileName

private const val NO_ATTACHMENT_INDEX = -1

@Composable
fun AttachmentsTab() {
    val viewModel = viewModel<HomeViewModel>()
    val media = viewModel.media.collectAsStateWithLifecycle().value ?: return
    val attachments by media.attachments.collectAsStateWithLifecycle()
    val isModified by media.isModified.collectAsStateWithLifecycle()

    var pendingExtractIndex by rememberSaveable { mutableIntStateOf(NO_ATTACHMENT_INDEX) }

    val addAttachmentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(viewModel::addAttachment)
    }
    val extractAttachmentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(Constants.ANY_MIME_TYPE),
    ) { uri ->
        if (uri != null && pendingExtractIndex != NO_ATTACHMENT_INDEX) {
            viewModel.extractAttachment(pendingExtractIndex, uri)
        }
        pendingExtractIndex = NO_ATTACHMENT_INDEX
    }

    AttachmentsScreen(
        attachments = attachments,
        isModified = isModified,
        snackbarHostState = viewModel.snackbarHostState,
        onAddAttachment = { addAttachmentLauncher.launch(Constants.ANY_FILE_MIME_TYPES) },
        onExtractAttachment = { index ->
            pendingExtractIndex = index
            val name = attachments[index].name
            extractAttachmentLauncher.launch(
                name.sanitizeFileName().ifBlank { "attachment_${index + 1}" },
            )
        },
        onUpdateAttachment = viewModel::updateAttachment,
        onSetAttachmentExcluded = viewModel::setAttachmentExcluded,
        onInvertAttachmentsExcluded = viewModel::invertAttachmentsExcluded,
    )
}
