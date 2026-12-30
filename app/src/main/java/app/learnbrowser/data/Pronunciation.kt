package app.learnbrowser.data

import java.text.Normalizer

/** Turns English text into the sounds that Kokoro reads, including names and made-up words. */
class Pronunciation(
    private val isKnown: (String) -> Boolean,
    /** Finds words in the dictionary of the voice. Slow, so all words of a text are asked for at once. */
    private val lookUp: (Set<String>) -> Map<String, String>,
    private val letters: LetterSounds,
) {
    /** False when the voice would silently leave something out if it read the text by itself. */
    fun isAllKnown(text: String): Boolean {
        val plain = plain(text)
        return plain.none { it.isDigit() } && WORD.findAll(plain).all { isKnown(it.value.trim('\'').lowercase()) }
    }

    /** Null when the text is not English at all or has nothing to say. */
    fun soundsOf(text: String): String? {
        // First, 2nd and the like are read in their own way.
        if (ORDINAL.containsMatchIn(text)) return null
        val pieces = PIECE.findAll(plain(text)).map { it.value }.toList()
        val parts = pieces.map { piece ->
            when {
                piece[0].isDigit() -> (piece.replace(",", "").toIntOrNull() ?: return null).let(::number).map(::Known)
                piece[0].isLetter() || piece[0] == '\'' -> split(piece) ?: return null
                else -> listOf(Sounds(piece))
            }
        }
        if (parts.none { word -> word.any { it !is Sounds || it.text[0].isLetter() || it.text[0] in STRESS } }) return null
        val found = lookUp(parts.flatten().filterIsInstance<Known>().mapTo(HashSet()) { it.word })
        return buildString {
            parts.forEachIndexed { i, word ->
                val isMark = pieces[i][0].let { !it.isLetterOrDigit() && it != '\'' }
                if (isNotEmpty() && !isMark) append(' ')
                val separate = pieces[i][0].isDigit()
                word.forEachIndexed { j, part ->
                    val sounds = when (part) {
                        is Sounds -> part.text
                        is Known -> found[part.word] ?: letters.read(part.word) ?: return null
                    }
                    if (separate && j > 0) append(' ')
                    // One word has one main stress: YouTube, werewolf.
                    append(if (j > 0 && !separate && part !is Ending) sounds.replace('ˈ', 'ˌ') else sounds)
                }
            }
        }.trim().ifEmpty { null }
    }

    private sealed interface Part
    private data class Known(val word: String) : Part
    private open class Sounds(val text: String) : Part
    private class Ending(text: String) : Sounds(text)

    /** The parts of one word, each of which can be read. */
    private fun split(raw: String): List<Part>? {
        val word = raw.trim('\'')
        val lower = word.lowercase()
        if (word.isEmpty()) return emptyList()
        if (word.length > 1 && isKnown(lower)) return listOf(Known(lower))
        NAMES[lower]?.let { return listOf(Sounds(it)) }
        if (word.length == 1) return if (lower == "a" && isKnown("a")) listOf(Known("a")) else LETTERS[word[0].lowercaseChar()]?.let { listOf(Sounds(it)) }
        if (lower.endsWith("'s")) return split(word.dropLast(2))?.let { it + Ending(possessive(it)) }
        val pieces = word.split('\'').flatMap { HUMP.split(it) }.filter { it.isNotEmpty() }
        if (pieces.size > 1) return pieces.map { split(it) ?: return null }.flatten()
        // HTC, but not XADEN, which is a shouted name.
        if (word.all { it.isUpperCase() } && (word.length <= 3 || lower.none { it in "aeiouy" })) {
            return lower.map { Sounds(LETTERS[it] ?: return null) }
        }
        for (i in SHORTEST..lower.length - SHORTEST) {
            if (isKnown(lower.take(i)) && isKnown(lower.drop(i))) return listOf(Known(lower.take(i)), Known(lower.drop(i)))
        }
        return listOf(Sounds(letters.read(lower) ?: return null))
    }

    private fun possessive(word: List<Part>): String {
        val last = when (val part = word.lastOrNull()) {
            is Known -> lookUp(setOf(part.word))[part.word]
            is Sounds -> part.text
            null -> null
        }?.lastOrNull()
        return when (last) {
            's', 'z', 'ʃ', 'ʒ', 'ʧ', 'ʤ' -> "ᵻz"
            'p', 't', 'k', 'f', 'θ' -> "s"
            else -> "z"
        }
    }

    companion object {
        private const val SHORTEST = 4
        private const val STRESS = "ˈˌ"
        private val WORD = Regex("[\\p{L}']*\\p{L}[\\p{L}']*")
        private val ORDINAL = Regex("\\d(?:st|nd|rd|th)\\b", RegexOption.IGNORE_CASE)
        private val PIECE = Regex("\\d+(?:,\\d{3})*(?![\\p{L}\\d])|\\d+|[\\p{L}']*\\p{L}[\\p{L}']*|[.,!?;:]")

        /** Between a small letter and a capital one. */
        private val HUMP = Regex("(?<=\\p{Ll})(?=\\p{Lu})")
        private val SPECIAL = mapOf('ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ø' to "o", 'ł' to "l", 'đ' to "d", 'ð' to "th", 'þ' to "th", 'ı' to "i")

        /** Straight apostrophes and no accents: Chloé, naïve. */
        fun plain(text: String): String = Normalizer.normalize(text.replace('’', '\'').replace('‘', '\''), Normalizer.Form.NFD)
            .filter { it.category != CharCategory.NON_SPACING_MARK }
            .map { SPECIAL[it] ?: it.toString() }.joinToString("")

        private val LETTERS = mapOf(
            'a' to "ˈA", 'b' to "bˈi", 'c' to "sˈi", 'd' to "dˈi", 'e' to "ˈi", 'f' to "ˈɛf", 'g' to "ʤˈi", 'h' to "ˈAʧ", 'i' to "ˈI",
            'j' to "ʤˈA", 'k' to "kˈA", 'l' to "ˈɛl", 'm' to "ˈɛm", 'n' to "ˈɛn", 'o' to "ˈO", 'p' to "pˈi", 'q' to "kjˈu", 'r' to "ˈɑɹ",
            's' to "ˈɛs", 't' to "tˈi", 'u' to "jˈu", 'v' to "vˈi", 'w' to "dˈʌbᵊlju", 'x' to "ˈɛks", 'y' to "wˈI", 'z' to "zˈi",
        )
        /** Well-known names that are not read by the usual rules. */
        private val NAMES = mapOf(
            "hermione" to "həɹmˈIəni", "naruto" to "nɑɹˈutO", "sasuke" to "sˈɑskA", "daenerys" to "dənˈɛɹɪs", "xiaomi" to "ʃˈWmi",
            "huawei" to "wˈɑwˌA", "wattpad" to "wˈɑtpˌæd", "tiktok" to "tˈɪktˌɑk",
        )
        private val ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(' ')
        private val TENS = "twenty thirty forty fifty sixty seventy eighty ninety".split(' ')

        fun number(n: Int): List<String> = when {
            n < 20 -> listOf(ONES[n])
            n < 100 -> listOf(TENS[n / 10 - 2]) + rest(n % 10)
            n < 1000 -> listOf(ONES[n / 100], "hundred") + rest(n % 100)
            n < 1_000_000 -> number(n / 1000) + "thousand" + rest(n % 1000)
            else -> number(n / 1_000_000) + "million" + rest(n % 1_000_000)
        }

        private fun rest(n: Int) = if (n == 0) emptyList() else number(n)
    }
}
