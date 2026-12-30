package app.learnbrowser.data

import java.util.Locale

/** A language by its BCP 47 code, e.g. "en" or "uk". */
@JvmInline
value class Language(val code: String) {
    /** Name for the user, in the language of the interface. */
    fun displayName(inLocale: Locale = Locale.getDefault()): String =
        Locale.forLanguageTag(code).getDisplayLanguage(inLocale)
            .replaceFirstChar { it.titlecase(inLocale) }

    /** Name for the AI instructions. */
    val englishName: String get() = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
}

object Languages {
    /** Languages that on-device translation supports. */
    private val codes = listOf(
        "af", "ar", "be", "bg", "bn", "ca", "cs", "cy", "da", "de", "el", "en", "eo", "es", "et",
        "fa", "fi", "fr", "ga", "gl", "gu", "he", "hi", "hr", "ht", "hu", "id", "is", "it", "ja",
        "ka", "kn", "ko", "lt", "lv", "mk", "mr", "ms", "mt", "nl", "no", "pl", "pt", "ro", "ru",
        "sk", "sl", "sq", "sv", "sw", "ta", "te", "th", "tl", "tr", "uk", "ur", "vi", "zh",
    )

    fun all(inLocale: Locale = Locale.getDefault()): List<Language> =
        codes.map(::Language).sortedBy { it.displayName(inLocale).lowercase(inLocale) }

    /** The system language, or English if it is not supported. */
    fun ofSystem(locale: Locale = Locale.getDefault()): Language = ofTag(locale.language) ?: Language("en")

    /** Null for a language that is not supported or is written in foreign letters, such as "ru-Latn". */
    fun ofTag(tag: String): Language? {
        // Old Android versions still report the outdated codes "iw", "in" and "nb".
        val code = when (val language = tag) {
            "iw" -> "he"
            "in" -> "id"
            "nb", "nn" -> "no"
            "fil" -> "tl"
            else -> language
        }
        return if (code in codes) Language(code) else null
    }

    /** What to suggest learning: English, or Spanish for English speakers. */
    fun suggestedTarget(native: Language) = Language(if (native.code == "en") "es" else "en")
}
