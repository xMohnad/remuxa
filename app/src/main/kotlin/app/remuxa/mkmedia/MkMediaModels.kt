package app.remuxa.mkmedia

import kotlinx.coroutines.flow.StateFlow

enum class TrackType(
    val nativeValue: Int,
) {
    VIDEO(0),
    AUDIO(1),
    SUBTITLE(2),
    OTHER(3),
    ;

    companion object {
        fun fromNative(nativeValue: Int): TrackType =
            entries.firstOrNull { it.nativeValue == nativeValue } ?: OTHER
    }
}

enum class TrackFlag(
    val nativeValue: Int,
) {
    DEFAULT(0),
    FORCED(1),
    COMMENTARY(2),
    HEARING_IMPAIRED(3),
    VISUAL_IMPAIRED(4),
    ORIGINAL(5),
    DESCRIPTIONS(6),
}

data class MediaInfo(
    val displayName: String,
    val title: String,
    val durationMs: Long,
)

data class MediaTrack(
    /** Stays the same when tracks are reordered, unlike [index]. */
    val id: Long,
    val index: Int,
    val type: TrackType,
    val codec: String,
    val name: String,
    val language: String,
    val flags: Set<TrackFlag>,
    val isExcluded: Boolean,
    val width: Int,
    val height: Int,
    val channels: Int,
    val sampleRate: Int,
    val bitrate: Long,
    val extractExtension: String,
)

data class MediaChapter(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val title: String,
)

data class MediaAttachment(
    val index: Int,
    val name: String,
    val mimeType: String,
    val description: String,
    val sizeBytes: Long,
    val isExcluded: Boolean,
)

data class WriteProgress(
    val doneUs: Long,
    val totalUs: Long,
) {
    val fraction: Float?
        get() = if (totalUs > 0L) (doneUs.toFloat() / totalUs.toFloat()).coerceIn(0f, 1f) else null
}

/** Observable, read-only view of an open file. Each part updates on its own. */
interface MediaState {
    val info: StateFlow<MediaInfo>
    val tracks: StateFlow<List<MediaTrack>>
    val chapters: StateFlow<List<MediaChapter>>
    val attachments: StateFlow<List<MediaAttachment>>

    /** True while there are edits that were not written out yet. */
    val isModified: StateFlow<Boolean>

    /** Technical dump of the current state. Refreshed in the background while observed. */
    val dump: StateFlow<String>
}
