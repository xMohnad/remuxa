package app.remuxa.util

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
