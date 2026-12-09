package app.remuxa.util

/** Filename without its trailing extension, preserving dotfiles such as `.hidden`. */
val String.nameWithoutExtension: String
    get() {
        val dotIndex = lastIndexOf('.')
        return if (dotIndex > 0) substring(0, dotIndex) else this
    }

/** Inserts [suffix] before the file extension, or appends it when there is none. */
fun String.appendFileNameSuffix(suffix: String): String {
    if (suffix.isEmpty()) return this
    val dotIndex = lastIndexOf('.')
    return if (dotIndex > 0) {
        "${substring(0, dotIndex)}$suffix${substring(dotIndex)}"
    } else {
        "$this$suffix"
    }
}

/** Trims whitespace and replaces path separators so the result is safe as a suggested filename. */
fun String.sanitizeFileName(): String = trim().replace('/', '_').replace('\\', '_')
