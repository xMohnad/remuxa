package app.remuxa.ui.home

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.remuxa.R
import app.remuxa.data.preferences.AppPreferences
import app.remuxa.mkmedia.MediaState
import app.remuxa.mkmedia.MkMediaException
import app.remuxa.mkmedia.MkMediaSession
import app.remuxa.mkmedia.TrackFlag
import app.remuxa.mkmedia.WriteProgress
import app.remuxa.presentation.util.showReplacing
import app.remuxa.util.appendFileNameSuffix
import app.remuxa.util.deleteDocumentQuietly
import app.remuxa.util.resolveDisplayName
import app.remuxa.util.withFileDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    val snackbarHostState = SnackbarHostState()

    private val _media = MutableStateFlow<MkMediaSession?>(null)

    /** Read-only view of the open file, null while nothing is open. */
    val media: StateFlow<MediaState?> = _media.asStateFlow()

    private val activeSession: MkMediaSession? get() = _media.value

    private var openJob: Job? = null
    private var openRequestId = 0L
    private var writeJob: Job? = null

    private val appContext: Context get() = getApplication()

    private val contentResolver get() = appContext.contentResolver

    fun notifyCopied() = showSnackbar(R.string.copied_to_clipboard)

    fun openFile(uri: Uri) {
        val requestId = ++openRequestId
        openJob?.cancel()
        _uiState.update { it.copy(isLoading = true) }
        openJob = launchTask(
            failureMessageRes = R.string.error_open,
            onFailure = {
                if (openRequestId == requestId) {
                    openJob = null
                    _uiState.update { it.copy(isLoading = false) }
                }
            },
        ) {
            val displayName = contentResolver.resolveDisplayName(uri, DEFAULT_MEDIA_DISPLAY_NAME)
            val openedSession = contentResolver.withFileDescriptor(uri, "r") { fd ->
                MkMediaSession.open(fd, displayName)
            }
            if (!currentCoroutineContext().isActive || openRequestId != requestId) {
                closeSessionInBackground(openedSession)
                throw CancellationException("Open superseded")
            }
            val previousSession = activeSession
            _media.value = openedSession
            openJob = null
            closeSessionInBackground(previousSession)
            _uiState.value = UiState()
        }
    }

    fun saveCopy(uri: Uri) =
        withSession(R.string.error_save) { session ->
            trackWriteProgress(R.string.saving_title, R.string.save_cancelled) { onProgress ->
                withWritableFileDescriptor(uri) { fd -> session.write(fd, onProgress) }
                showSnackbar(R.string.save_success)
            }
        }

    fun cancelWrite() {
        writeJob?.cancel()
    }

    fun defaultOutputFileName(): String {
        val baseName = activeSession?.info?.value?.displayName ?: DEFAULT_OUTPUT_FILE_NAME
        val suffix = AppPreferences.getInstance(appContext).outputFileSuffix.value.trim()
        return baseName.appendFileNameSuffix(suffix)
    }

    fun updateTitle(title: String) = editSession { it.updateTitle(title) }

    fun updateTrack(index: Int, name: String, language: String, flags: Set<TrackFlag>) =
        editSession { it.updateTrack(index, name, language, flags) }

    fun setTrackExcluded(index: Int, isExcluded: Boolean) =
        editSession { it.setTrackExcluded(index, isExcluded) }

    fun invertTracksExcluded(trackIds: Set<Long>) =
        editSession { it.invertTracksExcluded(trackIds) }

    fun moveTrack(fromIndex: Int, toIndex: Int) =
        editSession { it.moveTrack(fromIndex, toIndex) }

    fun importTracks(uri: Uri) =
        withSession(R.string.error_import_tracks) { session ->
            val displayName = contentResolver.resolveDisplayName(uri, DEFAULT_MEDIA_DISPLAY_NAME)
            val nameTracksFromFile = AppPreferences.getInstance(appContext).useFilenameAsTrackName.value
            val importedCount = contentResolver.withFileDescriptor(uri, "r") { fd ->
                session.importTracks(fd, displayName, nameTracksFromFile)
            }
            showSnackbar(
                appContext.resources.getQuantityString(R.plurals.tracks_added, importedCount, importedCount),
            )
        }

    fun extractTrack(index: Int, uri: Uri) =
        withSession(R.string.error_track_extract) { session ->
            trackWriteProgress(
                R.string.extracting_track_title,
                R.string.extract_track_cancelled,
            ) { onProgress ->
                withWritableFileDescriptor(uri) { fd -> session.extractTrack(index, fd, onProgress) }
                showSnackbar(R.string.track_extracted)
            }
        }

    fun updateChapter(index: Int, title: String, startMs: Long, endMs: Long) =
        editSession { it.updateChapter(index, title, startMs, endMs) }

    fun addChapter(title: String, startMs: Long, endMs: Long) =
        editSession { it.addChapter(title, startMs, endMs) }

    fun deleteChapter(index: Int) = editSession { it.deleteChapter(index) }

    fun deleteChapters(indices: Set<Int>) = editSession { it.deleteChapters(indices) }

    fun updateAttachment(index: Int, name: String, mimeType: String, description: String) =
        editSession { it.updateAttachment(index, name, mimeType, description) }

    fun setAttachmentExcluded(index: Int, isExcluded: Boolean) =
        editSession { it.setAttachmentExcluded(index, isExcluded) }

    fun invertAttachmentsExcluded(indices: Set<Int>) =
        editSession { it.invertAttachmentsExcluded(indices) }

    fun addAttachment(uri: Uri) =
        withSession(R.string.error_attachment_add) { session ->
            val displayName = contentResolver.resolveDisplayName(uri, DEFAULT_MEDIA_DISPLAY_NAME)
            val mimeType = withContext(Dispatchers.IO) { contentResolver.getType(uri) }
            contentResolver.withFileDescriptor(uri, "r") { fd ->
                session.addAttachment(fd, displayName, mimeType)
            }
            showSnackbar(R.string.attachment_added)
        }

    fun extractAttachment(index: Int, uri: Uri) =
        withSession(R.string.error_attachment_extract) { session ->
            withWritableFileDescriptor(uri) { fd -> session.extractAttachment(index, fd) }
            showSnackbar(R.string.attachment_extracted)
        }

    private fun editSession(block: suspend (MkMediaSession) -> Unit) {
        withSession(R.string.error_edit, block)
    }

    private fun withSession(
        @StringRes failureMessageRes: Int,
        block: suspend (MkMediaSession) -> Unit,
    ) {
        val session = activeSession ?: return
        launchTask(failureMessageRes) { block(session) }
    }

    private fun launchTask(
        @StringRes failureMessageRes: Int,
        onFailure: () -> Unit = {},
        block: suspend () -> Unit,
    ): Job = viewModelScope.launch {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(LOG_TAG, "Task failed", error)
            onFailure()
            showSnackbar(resolveString(failureMessageRes, formatErrorReason(error)))
        }
    }

    private suspend fun trackWriteProgress(
        @StringRes titleRes: Int,
        @StringRes cancelledMessageRes: Int,
        block: suspend (onProgress: (WriteProgress) -> Unit) -> Unit,
    ) {
        val currentJob = currentCoroutineContext()[Job]
        writeJob = currentJob
        _uiState.update { it.copy(progressTitleRes = titleRes, writeProgress = WriteProgress(0L, 0L)) }
        try {
            block { progress ->
                if (writeJob === currentJob) {
                    _uiState.update { it.copy(writeProgress = progress) }
                }
            }
        } catch (error: CancellationException) {
            showSnackbar(cancelledMessageRes)
            throw error
        } finally {
            if (writeJob === currentJob) {
                writeJob = null
                _uiState.update { it.copy(writeProgress = null) }
            }
        }
    }

    // Documents created by the system picker stay behind empty when writing fails
    private suspend fun <T> withWritableFileDescriptor(uri: Uri, block: suspend (fd: Int) -> T): T {
        return try {
            contentResolver.withFileDescriptor(uri, "w", block)
        } catch (error: Exception) {
            withContext(Dispatchers.IO + NonCancellable) {
                contentResolver.deleteDocumentQuietly(uri)
            }
            throw error
        }
    }

    private fun formatErrorReason(error: Exception): String =
        when {
            error is MkMediaException && error.isInvalidData -> resolveString(R.string.reason_invalid_data)
            else -> error.localizedMessage ?: resolveString(R.string.reason_unknown)
        }

    private fun resolveString(
        @StringRes resId: Int,
        vararg formatArgs: Any,
    ): String = appContext.getString(resId, *formatArgs)

    private fun showSnackbar(@StringRes resId: Int) = showSnackbar(resolveString(resId))

    private fun showSnackbar(message: String) {
        viewModelScope.launch { snackbarHostState.showReplacing(message) }
    }

    private fun closeSessionInBackground(session: MkMediaSession?) {
        if (session != null) CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { session.close() }
    }

    override fun onCleared() = closeSessionInBackground(activeSession)

    @Immutable
    data class UiState(
        val isLoading: Boolean = false,
        val writeProgress: WriteProgress? = null,
        @StringRes val progressTitleRes: Int = R.string.saving_title,
    )

    private companion object {
        const val LOG_TAG = "Remuxa"
        const val DEFAULT_OUTPUT_FILE_NAME = "output.mkv"
        const val DEFAULT_MEDIA_DISPLAY_NAME = "media.mkv"
    }
}
