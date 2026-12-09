package app.remuxa.mkmedia

internal object MkMediaNative {
    init {
        System.loadLibrary("mkmedia")
    }

    fun interface ProgressListener {
        fun onProgress(doneUs: Long, totalUs: Long): Boolean
    }

    @JvmStatic
    external fun nativeFfmpegVersion(): String

    @JvmStatic
    external fun nativeOpenFd(fd: Int, displayName: String): Long

    @JvmStatic
    external fun nativeClose(handle: Long)

    @JvmStatic
    external fun nativeTitle(handle: Long): String

    @JvmStatic
    external fun nativeSetTitle(handle: Long, title: String)

    @JvmStatic
    external fun nativeDurationMs(handle: Long): Long

    @JvmStatic
    external fun nativeDump(handle: Long): String

    @JvmStatic
    external fun nativeTrackCount(handle: Long): Int

    @JvmStatic
    external fun nativeTrackType(handle: Long, index: Int): Int

    @JvmStatic
    external fun nativeTrackCodec(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeTrackName(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeTrackLanguage(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeTrackFlag(handle: Long, index: Int, flag: Int): Boolean

    @JvmStatic
    external fun nativeTrackExcluded(handle: Long, index: Int): Boolean

    @JvmStatic
    external fun nativeTrackWidth(handle: Long, index: Int): Int

    @JvmStatic
    external fun nativeTrackHeight(handle: Long, index: Int): Int

    @JvmStatic
    external fun nativeTrackChannels(handle: Long, index: Int): Int

    @JvmStatic
    external fun nativeTrackSampleRate(handle: Long, index: Int): Int

    @JvmStatic
    external fun nativeTrackBitrate(handle: Long, index: Int): Long

    @JvmStatic
    external fun nativeTrackExtractExtension(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeSetTrackName(handle: Long, index: Int, name: String)

    @JvmStatic
    external fun nativeSetTrackLanguage(handle: Long, index: Int, language: String)

    @JvmStatic
    external fun nativeSetTrackFlag(handle: Long, index: Int, flag: Int, isEnabled: Boolean)

    @JvmStatic
    external fun nativeSetTrackExcluded(handle: Long, index: Int, isExcluded: Boolean)

    @JvmStatic
    external fun nativeMoveTrack(handle: Long, fromIndex: Int, toIndex: Int)

    @JvmStatic
    external fun nativeImportTracksFd(handle: Long, fd: Int, displayName: String): Int

    @JvmStatic
    external fun nativeChapterCount(handle: Long): Int

    @JvmStatic
    external fun nativeChapterStartMs(handle: Long, index: Int): Long

    @JvmStatic
    external fun nativeChapterEndMs(handle: Long, index: Int): Long

    @JvmStatic
    external fun nativeChapterTitle(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeSetChapterTitle(handle: Long, index: Int, title: String)

    @JvmStatic
    external fun nativeSetChapterTimes(handle: Long, index: Int, startMs: Long, endMs: Long)

    @JvmStatic
    external fun nativeAddChapter(handle: Long, startMs: Long, endMs: Long, title: String): Int

    @JvmStatic
    external fun nativeDeleteChapter(handle: Long, index: Int)

    @JvmStatic
    external fun nativeAttachmentCount(handle: Long): Int

    @JvmStatic
    external fun nativeAttachmentName(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeAttachmentMimeType(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeAttachmentDescription(handle: Long, index: Int): String

    @JvmStatic
    external fun nativeAttachmentSize(handle: Long, index: Int): Long

    @JvmStatic
    external fun nativeAttachmentExcluded(handle: Long, index: Int): Boolean

    @JvmStatic
    external fun nativeSetAttachmentName(handle: Long, index: Int, name: String)

    @JvmStatic
    external fun nativeSetAttachmentMimeType(handle: Long, index: Int, mimeType: String)

    @JvmStatic
    external fun nativeSetAttachmentDescription(handle: Long, index: Int, description: String)

    @JvmStatic
    external fun nativeSetAttachmentExcluded(handle: Long, index: Int, isExcluded: Boolean)

    @JvmStatic
    external fun nativeExtractAttachmentFd(handle: Long, index: Int, fd: Int)

    @JvmStatic
    external fun nativeAddAttachmentFd(handle: Long, fd: Int, name: String, mimeType: String?): Int

    @JvmStatic
    external fun nativeWriteFd(handle: Long, fd: Int, listener: ProgressListener?): Boolean

    @JvmStatic
    external fun nativeExtractTrackFd(handle: Long, index: Int, fd: Int, listener: ProgressListener?): Boolean
}
