package app.remuxa.mkmedia

import app.remuxa.util.nameWithoutExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * An open media file with pending edits.
 *
 * Keeps an observable copy of the file's metadata. An edit re-reads only the entries it touched.
 * Native calls are serialized and run on [Dispatchers.IO].
 */
class MkMediaSession private constructor(
    private var nativeHandle: Long,
    displayName: String,
) : MediaState {

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var isClosing = false

    private val _info = MutableStateFlow(MediaInfo(displayName, title = "", durationMs = 0L))
    private val _tracks = MutableStateFlow(emptyList<MediaTrack>())
    private val _chapters = MutableStateFlow(emptyList<MediaChapter>())
    private val _attachments = MutableStateFlow(emptyList<MediaAttachment>())
    private val _isModified = MutableStateFlow(false)
    private val _dump = MutableStateFlow("")
    private val revision = MutableStateFlow(0)

    private var nextTrackId = 0L
    private var cachedDump: DumpCache? = null

    override val info: StateFlow<MediaInfo> = _info.asStateFlow()
    override val tracks: StateFlow<List<MediaTrack>> = _tracks.asStateFlow()
    override val chapters: StateFlow<List<MediaChapter>> = _chapters.asStateFlow()
    override val attachments: StateFlow<List<MediaAttachment>> = _attachments.asStateFlow()
    override val isModified: StateFlow<Boolean> = _isModified.asStateFlow()
    override val dump: StateFlow<String> = _dump.asStateFlow()

    init {
        observeDump()
    }

    suspend fun updateTitle(title: String) {
        withExclusiveHandle { handle ->
            MkMediaNative.nativeSetTitle(handle, title)
            val updatedTitle = MkMediaNative.nativeTitle(handle)
            _info.setIfChanged(_info.value.copy(title = updatedTitle))
        }
    }

    suspend fun updateTrack(index: Int, name: String, language: String, flags: Set<TrackFlag>) {
        withExclusiveHandle { handle ->
            try {
                MkMediaNative.nativeSetTrackName(handle, index, name)
                MkMediaNative.nativeSetTrackLanguage(handle, index, language)
                applyTrackFlags(handle, index, flags)
            } finally {
                refreshTrack(handle, index)
            }
        }
    }

    suspend fun setTrackExcluded(index: Int, isExcluded: Boolean) {
        withExclusiveHandle { handle ->
            MkMediaNative.nativeSetTrackExcluded(handle, index, isExcluded)
            refreshTrack(handle, index)
        }
    }

    suspend fun invertTracksExcluded(trackIds: Set<Long>) {
        if (trackIds.isEmpty()) return
        withExclusiveHandle { handle ->
            _tracks.updateMatching({ it.id in trackIds }) { index, track ->
                MkMediaNative.nativeSetTrackExcluded(handle, index, !track.isExcluded)
                MkMediaReader.readTrack(handle, index, id = track.id)
            }
        }
    }

    suspend fun moveTrack(fromIndex: Int, toIndex: Int) {
        withExclusiveHandle { handle ->
            MkMediaNative.nativeMoveTrack(handle, fromIndex, toIndex)

            val reordered = _tracks.value.toMutableList()
            reordered.add(toIndex, reordered.removeAt(fromIndex))
            _tracks.setIfChanged(
                reordered.reindexed({
                    it.index
                }) { track, position -> track.copy(index = position) },
            )
        }
    }

    /** Imports every track of another file and returns how many were added. */
    suspend fun importTracks(fd: Int, displayName: String, nameTracksFromFile: Boolean = false): Int {
        return withExclusiveHandle { handle ->
            val previousCount = _tracks.value.size
            try {
                MkMediaNative.nativeImportTracksFd(handle, fd, displayName)
            } finally {
                if (nameTracksFromFile) applyFallbackTrackNames(handle, previousCount, displayName)
                appendTracks(handle, previousCount)
            }
        }
    }

    suspend fun updateChapter(index: Int, title: String, startMs: Long, endMs: Long) {
        withExclusiveHandle { handle ->
            try {
                MkMediaNative.nativeSetChapterTimes(handle, index, startMs, endMs)
                MkMediaNative.nativeSetChapterTitle(handle, index, title)
            } finally {
                refreshChapter(handle, index)
            }
        }
    }

    suspend fun addChapter(title: String, startMs: Long, endMs: Long) {
        withExclusiveHandle { handle ->
            val index = MkMediaNative.nativeAddChapter(handle, startMs, endMs, title)
            val chapter = MkMediaReader.readChapter(handle, index)
            _chapters.setIfChanged(_chapters.value + chapter)
        }
    }

    suspend fun deleteChapter(index: Int) = deleteChapters(setOf(index))

    suspend fun deleteChapters(indices: Set<Int>) {
        if (indices.isEmpty()) return
        withExclusiveHandle { handle ->
            val remaining = _chapters.value.toMutableList()
            try {
                for (index in indices.sortedDescending()) {
                    if (index !in remaining.indices) continue
                    MkMediaNative.nativeDeleteChapter(handle, index)
                    remaining.removeAt(index)
                }
            } finally {
                _chapters.setIfChanged(
                    remaining.reindexed({ it.index }) { chapter, position -> chapter.copy(index = position) },
                )
            }
        }
    }

    suspend fun updateAttachment(index: Int, name: String, mimeType: String, description: String) {
        withExclusiveHandle { handle ->
            try {
                MkMediaNative.nativeSetAttachmentName(handle, index, name)
                MkMediaNative.nativeSetAttachmentMimeType(handle, index, mimeType)
                MkMediaNative.nativeSetAttachmentDescription(handle, index, description)
            } finally {
                refreshAttachment(handle, index)
            }
        }
    }

    suspend fun setAttachmentExcluded(index: Int, isExcluded: Boolean) {
        withExclusiveHandle { handle ->
            MkMediaNative.nativeSetAttachmentExcluded(handle, index, isExcluded)
            refreshAttachment(handle, index)
        }
    }

    suspend fun invertAttachmentsExcluded(indices: Set<Int>) {
        if (indices.isEmpty()) return
        withExclusiveHandle { handle ->
            _attachments.updateMatching({ it.index in indices }) { index, attachment ->
                MkMediaNative.nativeSetAttachmentExcluded(handle, index, !attachment.isExcluded)
                MkMediaReader.readAttachment(handle, index)
            }
        }
    }

    suspend fun addAttachment(fd: Int, name: String, mimeType: String?) {
        withExclusiveHandle { handle ->
            val index = MkMediaNative.nativeAddAttachmentFd(handle, fd, name, mimeType)
            val attachment = MkMediaReader.readAttachment(handle, index)
            _attachments.setIfChanged(_attachments.value + attachment)
        }
    }

    suspend fun extractAttachment(index: Int, fd: Int) {
        withExclusiveHandle { handle ->
            MkMediaNative.nativeExtractAttachmentFd(handle, index, fd)
        }
    }

    /**
     * Extracts a single track to [fd] in its native format.
     * Cancelling the calling coroutine aborts the extraction and leaves an empty output.
     */
    suspend fun extractTrack(index: Int, fd: Int, onProgress: (WriteProgress) -> Unit) {
        writeCancellable("Track extraction cancelled", onProgress) { handle, listener ->
            MkMediaNative.nativeExtractTrackFd(handle, index, fd, listener)
        }
    }

    /**
     * Writes the edited file to [fd].
     * Cancelling the calling coroutine aborts the write and leaves an empty output.
     */
    suspend fun write(fd: Int, onProgress: (WriteProgress) -> Unit) {
        writeCancellable(
            cancelMessage = "Write cancelled",
            onProgress = onProgress,
            onSuccess = { _isModified.value = false },
        ) { handle, listener ->
            MkMediaNative.nativeWriteFd(handle, fd, listener)
        }
    }

    /** Aborts a running write, waits for pending calls and releases the native handle. */
    suspend fun close() {
        withContext(Dispatchers.IO + NonCancellable) {
            isClosing = true
            scope.cancel()

            mutex.withLock {
                if (nativeHandle != 0L) {
                    MkMediaNative.nativeClose(nativeHandle)
                    nativeHandle = 0L
                }
            }
        }
    }

    /** Runs a native write that reports progress and stops when the caller is cancelled. */
    private suspend fun writeCancellable(
        cancelMessage: String,
        onProgress: (WriteProgress) -> Unit,
        onSuccess: () -> Unit = {},
        writeBlock: (handle: Long, listener: MkMediaNative.ProgressListener) -> Boolean,
    ) {
        val callerContext = currentCoroutineContext()
        val listener = MkMediaNative.ProgressListener { doneUs, totalUs ->
            onProgress(WriteProgress(doneUs, totalUs))
            isClosing || !callerContext.isActive
        }

        val isCompleted = withExclusiveHandle { handle ->
            val completed = writeBlock(handle, listener)
            if (completed) onSuccess()
            completed
        }
        if (!isCompleted) throw CancellationException(cancelMessage)
    }

    private suspend fun <T> withExclusiveHandle(block: (handle: Long) -> T): T {
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                check(nativeHandle != 0L) { "Session is closed" }
                block(nativeHandle)
            }
        }
    }

    private fun loadAll(handle: Long) {
        val trackCount = MkMediaNative.nativeTrackCount(handle)
        val chapterCount = MkMediaNative.nativeChapterCount(handle)
        val attachmentCount = MkMediaNative.nativeAttachmentCount(handle)

        nextTrackId = trackCount.toLong()
        _info.value = MkMediaReader.readInfo(handle, _info.value.displayName)
        _tracks.value = List(trackCount) { index ->
            MkMediaReader.readTrack(handle, index, id = index.toLong())
        }
        _chapters.value = List(chapterCount) { index ->
            MkMediaReader.readChapter(handle, index)
        }
        _attachments.value = List(attachmentCount) { index ->
            MkMediaReader.readAttachment(handle, index)
        }
    }

    private fun applyTrackFlags(handle: Long, index: Int, flags: Set<TrackFlag>) {
        for (flag in TrackFlag.entries) {
            MkMediaNative.nativeSetTrackFlag(handle, index, flag.nativeValue, flag in flags)
        }
    }

    private fun refreshTrack(handle: Long, index: Int) =
        _tracks.refreshAt(index) { MkMediaReader.readTrack(handle, index, id = it.id) }

    private fun applyFallbackTrackNames(handle: Long, previousCount: Int, displayName: String) {
        val totalCount = MkMediaNative.nativeTrackCount(handle)
        if (totalCount <= previousCount) return

        val fallbackName = displayName.nameWithoutExtension.takeIf { it.isNotBlank() } ?: displayName
        for (index in previousCount until totalCount) {
            if (MkMediaNative.nativeTrackName(handle, index).isBlank()) {
                MkMediaNative.nativeSetTrackName(handle, index, fallbackName)
            }
        }
    }

    private fun appendTracks(handle: Long, previousCount: Int) {
        val totalCount = MkMediaNative.nativeTrackCount(handle)
        if (totalCount <= previousCount) return

        val added = (previousCount until totalCount).map { index ->
            MkMediaReader.readTrack(handle, index, id = nextTrackId++)
        }
        _tracks.setIfChanged(_tracks.value + added)
    }

    private fun refreshChapter(handle: Long, index: Int) =
        _chapters.refreshAt(index) { MkMediaReader.readChapter(handle, index) }

    private fun refreshAttachment(handle: Long, index: Int) =
        _attachments.refreshAt(index) { MkMediaReader.readAttachment(handle, index) }

    private inline fun <T> MutableStateFlow<List<T>>.refreshAt(
        index: Int,
        read: (T) -> T,
    ) {
        val current = value
        val existing = current.getOrNull(index) ?: return
        setIfChanged(current.replacing(index, read(existing)))
    }

    private inline fun <T> MutableStateFlow<List<T>>.updateMatching(
        predicate: (T) -> Boolean,
        update: (index: Int, item: T) -> T,
    ) {
        val updated = value.toMutableList()
        try {
            for (index in updated.indices) {
                val item = updated[index]
                if (predicate(item)) updated[index] = update(index, item)
            }
        } finally {
            setIfChanged(updated)
        }
    }

    /** Stores [newValue] and marks the file as modified, unless nothing changed. */
    private fun <T> MutableStateFlow<T>.setIfChanged(newValue: T) {
        if (value == newValue) return

        value = newValue
        revision.value += 1
        _isModified.value = true
    }

    /** Recomputes the dump after each change, but only while [dump] has subscribers. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeDump() {
        scope.launch {
            val hasObservers = _dump.subscriptionCount
                .map { count -> count > 0 }
                .distinctUntilChanged()

            hasObservers
                .flatMapLatest { isObserved -> if (isObserved) revision else emptyFlow() }
                .collectLatest { refreshDump() }
        }
    }

    private suspend fun refreshDump() {
        val dumpText = readDump() ?: return
        _dump.value = dumpText
    }

    private suspend fun readDump(): String? {
        return withContext(Dispatchers.IO) {
            mutex.withLock { readDumpWhileLocked() }
        }
    }

    private fun readDumpWhileLocked(): String? {
        if (nativeHandle == 0L) return null

        val currentRevision = revision.value
        val cache = cachedDump
        if (cache != null && cache.revision == currentRevision) return cache.text

        return try {
            val dumpText = MkMediaNative.nativeDump(nativeHandle)
            cachedDump = DumpCache(currentRevision, dumpText)
            dumpText
        } catch (_: MkMediaException) {
            null
        }
    }

    private class DumpCache(
        val revision: Int,
        val text: String,
    )

    companion object {
        fun ffmpegVersion(): String = MkMediaNative.nativeFfmpegVersion()

        suspend fun open(fd: Int, displayName: String): MkMediaSession {
            return withContext(Dispatchers.IO) {
                val handle = MkMediaNative.nativeOpenFd(fd, displayName)
                val session = MkMediaSession(handle, displayName)
                try {
                    session.withExclusiveHandle { session.loadAll(it) }
                    session.readDump()?.let { session._dump.value = it }
                    session
                } catch (error: Throwable) {
                    session.close()
                    throw error
                }
            }
        }
    }
}

private fun <T> List<T>.replacing(index: Int, item: T): List<T> {
    val copy = toMutableList()
    copy[index] = item
    return copy
}

private inline fun <T> List<T>.reindexed(
    indexOf: (T) -> Int,
    copyWithIndex: (T, Int) -> T,
): List<T> = mapIndexed { position, item ->
    if (indexOf(item) == position) item else copyWithIndex(item, position)
}
