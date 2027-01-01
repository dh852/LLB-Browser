package app.learnbrowser.aloud

import app.learnbrowser.data.Language

/** The text of a page cut into pieces of a sentence or less. [ends] are the last pieces of paragraphs. */
data class AloudText(val title: String, val pieces: List<String>, val ends: Set<Int>, val first: Int, val language: Language?)

/**
 * The letters show the language better than what a page says about itself; [page] and [likely] settle the rest.
 * [app.learnbrowser.data.LanguageFinder] knows the words too.
 */
fun languageOf(text: String, page: Language?, likely: List<Language>): Language {
    val cyrillic = text.count { it in '\u0400'..'\u04FF' }
    val latin = text.count { it.isLetter() && it < '\u0250' }
    fun among(codes: Set<String>, other: String) =
        (listOfNotNull(page) + likely).firstOrNull { it.code in codes } ?: Language(other)
    return when {
        cyrillic == 0 && latin == 0 -> page ?: likely.first()
        cyrillic > latin -> when {
            text.any { it in "іїєґІЇЄҐ" } -> among(setOf("uk", "be"), "uk")
            text.any { it in "ыэёЫЭЁ" } -> among(setOf("ru", "be"), "ru")
            else -> among(CYRILLIC, "ru")
        }
        // What a Russian page or book quotes in Latin letters is most likely in the language being learned.
        else -> (listOfNotNull(page) + likely).firstOrNull { it.code !in CYRILLIC && it.code !in OWN_LETTERS } ?: Language("en")
    }
}

internal val CYRILLIC = setOf("ru", "uk", "be", "bg", "mk")
internal val OWN_LETTERS = setOf("ar", "bn", "el", "fa", "gu", "he", "hi", "ja", "ka", "kn", "ko", "mr", "ta", "te", "th", "ur", "zh")

/** When a word sounds: from [start] to [end] in the text, from [at] on, in samples. */
data class WordMark(val start: Int, val end: Int, val at: Int)

private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+(?:['’-][\\p{L}\\p{M}\\p{N}]+)*")

/**
 * The voice does not say when it reads each word, so its time is guessed from the length of the words
 * and the pauses at the punctuation. Within one sentence the mistake stays small.
 */
fun guessMarks(text: String, samples: Int): List<WordMark> {
    val words = WORD.findAll(text).toList()
    if (words.isEmpty()) return emptyList()
    var weight = 0f
    val starts = words.mapIndexed { i, word ->
        val at = weight
        weight += word.value.length + 1.5f
        val gap = text.substring(word.range.last + 1, words.getOrNull(i + 1)?.range?.first ?: text.length)
        if (i < words.lastIndex) weight += if (gap.any { it in ".!?…" }) 7f else if (gap.any { it in ",;:—–" }) 4f else 0f
        at
    }
    return words.mapIndexed { i, word -> WordMark(word.range.first, word.range.last + 1, (samples * (starts[i] / weight)).toInt()) }
}
