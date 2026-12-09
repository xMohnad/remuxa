package app.remuxa.presentation.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.remuxa.R
import app.remuxa.mkmedia.MediaTrack
import app.remuxa.mkmedia.TrackFlag
import app.remuxa.mkmedia.TrackType
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

private val TIMECODE_REGEX = Regex("""(?:(?:(\d+):)?(\d+):)?(\d+)(?:\.(\d*))?""")

/** Formats as HH:MM:SS.mmm, or as MM:SS / HH:MM:SS without milliseconds. */
fun formatTimecode(timeMs: Long, includeMillis: Boolean = true): String =
    timeMs.coerceAtLeast(0L).milliseconds.toComponents { hours, minutes, seconds, nanos ->
        when {
            includeMillis -> "%02d:%02d:%02d.%03d".format(
                Locale.US,
                hours,
                minutes,
                seconds,
                nanos / 1_000_000,
            )
            hours > 0L -> "%02d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
            else -> "%02d:%02d".format(Locale.US, minutes, seconds)
        }
    }

/** Accepts [[HH:]MM:]SS[.mmm]. Returns null for anything else. */
fun parseTimecode(timecode: String): Long? {
    val (hours, minutes, seconds, fraction) = TIMECODE_REGEX.matchEntire(timecode.trim())?.destructured
        ?: return null

    fun parsePart(text: String): Long? = if (text.isEmpty()) 0L else text.toLongOrNull()
    val parsedHours = parsePart(hours) ?: return null
    val parsedMinutes = parsePart(minutes) ?: return null
    val parsedSeconds = parsePart(seconds) ?: return null
    val parsedMillis = parsePart(fraction.padEnd(3, '0').take(3)) ?: return null
    return ((parsedHours * 60L + parsedMinutes) * 60L + parsedSeconds) * 1000L + parsedMillis
}

@get:StringRes
val TrackType.labelRes: Int
    get() =
        when (this) {
            TrackType.VIDEO -> R.string.type_video
            TrackType.AUDIO -> R.string.type_audio
            TrackType.SUBTITLE -> R.string.type_subtitle
            TrackType.OTHER -> R.string.type_other
        }

@get:StringRes
val TrackFlag.labelRes: Int
    get() =
        when (this) {
            TrackFlag.DEFAULT -> R.string.flag_default
            TrackFlag.FORCED -> R.string.flag_forced
            TrackFlag.COMMENTARY -> R.string.flag_commentary
            TrackFlag.HEARING_IMPAIRED -> R.string.flag_hearing_impaired
            TrackFlag.VISUAL_IMPAIRED -> R.string.flag_visual_impaired
            TrackFlag.ORIGINAL -> R.string.flag_original
            TrackFlag.DESCRIPTIONS -> R.string.flag_descriptions
        }

@get:DrawableRes
val TrackType.iconRes: Int
    get() =
        when (this) {
            TrackType.VIDEO -> R.drawable.ic_movie
            TrackType.AUDIO -> R.drawable.ic_audio_track
            TrackType.SUBTITLE -> R.drawable.ic_subtitles
            TrackType.OTHER -> R.drawable.ic_info
        }

/** Short technical details such as codec, resolution and bitrate. */
@Composable
fun MediaTrack.formatSpecs(): List<String> =
    buildList {
        if (codec.isNotEmpty()) add(codec.uppercase(Locale.US))
        if (type == TrackType.VIDEO && width > 0 && height > 0) add("${width}x$height")
        if (type == TrackType.AUDIO) {
            if (channels > 0) add(pluralStringResource(R.plurals.spec_channels, channels, channels))
            if (sampleRate > 0) add(stringResource(R.string.spec_sample_rate, sampleRate))
        }
        if (bitrate > 0L) add(stringResource(R.string.spec_bitrate, bitrate / 1000.0))
    }
