package app.remuxa.mkmedia

/** Builds model objects from the native handle. */
internal object MkMediaReader {
    fun readInfo(handle: Long, displayName: String): MediaInfo =
        with(MkMediaNative) {
            MediaInfo(
                displayName = displayName,
                title = nativeTitle(handle),
                durationMs = nativeDurationMs(handle),
            )
        }

    fun readTrack(handle: Long, index: Int, id: Long): MediaTrack =
        with(MkMediaNative) {
            MediaTrack(
                id = id,
                index = index,
                type = TrackType.fromNative(nativeTrackType(handle, index)),
                codec = nativeTrackCodec(handle, index),
                name = nativeTrackName(handle, index),
                language = nativeTrackLanguage(handle, index),
                flags = TrackFlag.entries
                    .filter { flag -> nativeTrackFlag(handle, index, flag.nativeValue) }
                    .toSet(),
                isExcluded = nativeTrackExcluded(handle, index),
                width = nativeTrackWidth(handle, index),
                height = nativeTrackHeight(handle, index),
                channels = nativeTrackChannels(handle, index),
                sampleRate = nativeTrackSampleRate(handle, index),
                bitrate = nativeTrackBitrate(handle, index),
                extractExtension = nativeTrackExtractExtension(handle, index),
            )
        }

    fun readChapter(handle: Long, index: Int): MediaChapter =
        with(MkMediaNative) {
            MediaChapter(
                index = index,
                startMs = nativeChapterStartMs(handle, index),
                endMs = nativeChapterEndMs(handle, index),
                title = nativeChapterTitle(handle, index),
            )
        }

    fun readAttachment(handle: Long, index: Int): MediaAttachment =
        with(MkMediaNative) {
            MediaAttachment(
                index = index,
                name = nativeAttachmentName(handle, index),
                mimeType = nativeAttachmentMimeType(handle, index),
                description = nativeAttachmentDescription(handle, index),
                sizeBytes = nativeAttachmentSize(handle, index),
                isExcluded = nativeAttachmentExcluded(handle, index),
            )
        }
}
