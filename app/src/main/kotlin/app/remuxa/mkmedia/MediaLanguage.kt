package app.remuxa.mkmedia

import android.icu.util.ULocale
import java.util.Locale
import java.util.MissingResourceException

/**
 * Validates and normalizes track language inputs into canonical 3-letter ISO 639-2/B codes
 * expected by Matroska (e.g. "eng", "ara", "fre", "ger").
 */
object MediaLanguage {

    const val UNDETERMINED_LANGUAGE = "und"

    // The 20 ISO 639-2 languages whose terminological (T) code differs from bibliographic (B).
    // Matroska uses ISO 639-2/B, whereas Android's ULocale/Locale return ISO 639-2/T.
    private val TERMINOLOGIC_TO_BIBLIOGRAPHIC = mapOf(
        "bod" to "tib",
        "ces" to "cze",
        "cym" to "wel",
        "deu" to "ger",
        "ell" to "gre",
        "eus" to "baq",
        "fas" to "per",
        "fra" to "fre",
        "hye" to "arm",
        "isl" to "ice",
        "kat" to "geo",
        "mkd" to "mac",
        "mri" to "mao",
        "msa" to "may",
        "mya" to "bur",
        "nld" to "dut",
        "ron" to "rum",
        "slk" to "slo",
        "sqi" to "alb",
        "zho" to "chi",
    )

    private val DEPRECATED_ALIASES = mapOf(
        "in" to "ind",
        "iw" to "heb",
        "ji" to "yid",
        "jw" to "jav",
        "mo" to "rum",
    )

    private val SPECIAL_ISO639_2_CODES = setOf(UNDETERMINED_LANGUAGE, "mul", "zxx", "mis")

    private val BCP47_TAG_REGEX = Regex("""^[A-Za-z]{2,3}(?:[-_][A-Za-z0-9]{1,8})+$""")

    private val codeMap: Map<String, String> by lazy { buildCodeMap() }

    @Volatile
    private var cachedNameMap: Pair<ULocale, Map<String, String>>? = null

    /**
     * Normalizes [input] to a 3-letter ISO 639-2/B code (or "" when [input] is blank),
     * or returns null if [input] is not a recognized language.
     *
     * Supports:
     * - ISO 639-2/B codes ("eng", "ara", "fre", "und")
     * - ISO 639-2/T codes ("fra" -> "fre", "deu" -> "ger", "zho" -> "chi")
     * - ISO 639-1 codes ("en" -> "eng", "ar" -> "ara", "fr" -> "fre")
     * - BCP-47 / POSIX tags ("en-US" -> "eng", "ar_SA" -> "ara", "zh-Hant-TW" -> "chi")
     * - Language display names ("English", "Arabic", "العربية", "Français")
     */
    fun normalize(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""

        codeMap[trimmed.lowercase(Locale.ROOT)]?.let { return it }

        normalizeBcp47Tag(trimmed)?.let { return it }

        return displayNameMap()[trimmed.lowercase(Locale.ROOT)]
    }

    fun isValid(input: String): Boolean = normalize(input) != null

    private fun normalizeBcp47Tag(input: String): String? {
        if (!BCP47_TAG_REGEX.matches(input)) return null

        val tag = input.replace('_', '-')
        val parsed = ULocale.forLanguageTag(tag)
        val parsedTag = parsed.toLanguageTag()
        if (parsed.language.isEmpty()) return null
        if (parsedTag.split('-').size != tag.split('-').size) return null
        if (parsed.script.isEmpty() && parsed.country.isEmpty() && parsed.variant.isEmpty()) return null

        return codeMap[parsed.language.lowercase(Locale.ROOT)]
    }

    private fun buildCodeMap(): Map<String, String> {
        val map = HashMap<String, String>(1024)
        val rawCodes = buildSet {
            addAll(ULocale.getISOLanguages())
            addAll(Locale.getISOLanguages())
        }

        for (rawCode in rawCodes) {
            val code = rawCode.lowercase(Locale.ROOT)
            val iso3 = resolveIso3(code) ?: continue
            val bibliographic = TERMINOLOGIC_TO_BIBLIOGRAPHIC[iso3] ?: iso3
            map[code] = bibliographic
            map.putIfAbsent(iso3, bibliographic)
            map.putIfAbsent(bibliographic, bibliographic)
        }

        for ((terminologic, bibliographic) in TERMINOLOGIC_TO_BIBLIOGRAPHIC) {
            map[terminologic] = bibliographic
            map[bibliographic] = bibliographic
        }
        for ((legacy, bibliographic) in DEPRECATED_ALIASES) {
            map[legacy] = bibliographic
        }
        for (special in SPECIAL_ISO639_2_CODES) {
            map[special] = special
        }

        return map
    }

    private fun resolveIso3(code: String): String? {
        return try {
            ULocale(code).isO3Language.lowercase(Locale.ROOT).takeIf { it.length == 3 }
        } catch (_: MissingResourceException) {
            null
        }
    }

    private fun displayNameMap(): Map<String, String> {
        val currentDefault = ULocale.getDefault()
        val cached = cachedNameMap
        if (cached != null && cached.first == currentDefault) return cached.second

        val built = buildDisplayNameMap(currentDefault)
        cachedNameMap = currentDefault to built
        return built
    }

    private fun buildDisplayNameMap(defaultLocale: ULocale): Map<String, String> {
        val map = HashMap<String, String>(2048)
        val locales = buildList {
            for (code in ULocale.getISOLanguages()) {
                add(ULocale(code))
            }
            addAll(ULocale.getAvailableLocales())
        }

        // First pass: pure language names ("English", "Arabic", "العربية", "Français")
        for (locale in locales) {
            val language = locale.language.lowercase(Locale.ROOT)
            if (language.isEmpty() || language == UNDETERMINED_LANGUAGE) continue
            val bibliographic = codeMap[language] ?: continue
            map.putName(locale.getDisplayLanguage(ULocale.ENGLISH), bibliographic)
            map.putName(locale.getDisplayLanguage(defaultLocale), bibliographic)
            map.putName(locale.getDisplayLanguage(locale), bibliographic)
        }

        // Second pass: full display names ("English (United States)", "العربية (مصر)")
        for (locale in locales) {
            val language = locale.language.lowercase(Locale.ROOT)
            if (language.isEmpty() || language == UNDETERMINED_LANGUAGE) continue
            val bibliographic = codeMap[language] ?: continue
            map.putName(locale.getDisplayName(ULocale.ENGLISH), bibliographic)
            map.putName(locale.getDisplayName(defaultLocale), bibliographic)
            map.putName(locale.getDisplayName(locale), bibliographic)
        }

        return map
    }

    private fun MutableMap<String, String>.putName(name: String, code: String) {
        val normalized = name.trim().lowercase(Locale.ROOT)
        if (normalized.isNotEmpty() && normalized !in this) {
            this[normalized] = code
        }
    }
}
