package app.learnbrowser.data

import kotlin.math.hypot

/** How well a word was said: it sounds right, it can be understood, or it cannot. */
enum class Grade { GOOD, FAIR, POOR }

/** Listens to how the reader says a word. */
interface Ear {
    fun canCheck(phrase: String, language: Language): Boolean

    /** Listens until the phrase is said or [isEnough]. Null when nothing was heard. Needs the permission for the microphone. */
    suspend fun check(phrase: String, isEnough: () -> Boolean, onHeard: () -> Unit): Grade?

    /** Nobody is going to say anything soon, so the memory can be freed. */
    fun rest() = Unit
}

/**
 * Compares the sounds that were heard with the ones that should be there. Sounds are written as in the CMU dictionary:
 * "K AH0 M P AE1 SH AH0 N". The stress is left out, because the ear of the app hears it badly.
 */
object SoundMatch {
    /** The limits were chosen with recordings of native speakers and of words read with a Russian accent or by the letters. */
    fun grade(expected: List<List<String>>, heard: List<String>): Grade {
        val distance = expected.minOf { distance(it, heard) }
        return when {
            distance <= 0.16f -> Grade.GOOD
            distance <= 0.45f -> Grade.FAIR
            else -> Grade.POOR
        }
    }

    /** 0 when all the sounds are the same, about 1 when none are. */
    fun distance(expected: List<String>, heard: List<String>): Float {
        var above = FloatArray(heard.size + 1)
        for (j in heard.indices) above[j + 1] = above[j] + gap(heard, j)
        for (i in expected.indices) {
            val row = FloatArray(heard.size + 1)
            val skipped = gap(expected, i)
            row[0] = above[0] + skipped
            for (j in heard.indices) {
                row[j + 1] = minOf(above[j + 1] + skipped, row[j] + gap(heard, j), above[j] + difference(expected[i], heard[j]))
            }
            above = row
        }
        return above.last() / expected.size.coerceAtLeast(1)
    }

    /** The price of a sound that is left out or added. */
    private fun gap(sounds: List<String>, at: Int) = when {
        sounds[at] in WEAK -> 0.5f
        // British English has no such sound in "heart".
        sounds[at] == "R" && at > 0 && sounds[at - 1].plain() in VOWELS -> 0.3f
        else -> 0.8f
    }

    private fun difference(one: String, other: String): Float {
        val a = one.plain()
        val b = other.plain()
        if (a == b) return 0f
        val (x, y) = VOWELS[a] ?: return NEAR[setOf(a, b)] ?: 1f
        val (u, v) = VOWELS[b] ?: return 1f
        return (0.15f + 0.45f * hypot(x - u, y - v)).coerceAtMost(1f)
    }

    private fun String.plain() = trimEnd('0', '1', '2')

    private val WEAK = setOf("AH0", "IH0", "HH")

    /** Where the mouth makes them: from open to closed, from back to front. */
    private val VOWELS = mapOf(
        "AA" to (0f to 0f), "AO" to (0.5f to 0f), "AH" to (0.5f to 0.9f), "AE" to (0f to 1.6f), "AW" to (0.4f to 0.3f),
        "AY" to (0.2f to 1.2f), "EH" to (0.9f to 1.7f), "ER" to (1.1f to 0.9f), "EY" to (1.2f to 2f), "IH" to (1.6f to 1.8f),
        "IY" to (2f to 2.2f), "OW" to (1f to 0.2f), "OY" to (1f to 0.6f), "UH" to (1.6f to 0.5f), "UW" to (2f to 0.3f),
    )
    private val NEAR = buildMap {
        for (pair in "T-D S-Z P-B K-G F-V SH-ZH CH-JH TH-DH N-NG".split(' ')) put(pair.split('-').toSet(), 0.35f)
        for (pair in "V-W TH-S TH-F TH-T DH-Z DH-D DH-V SH-S ZH-Z ZH-JH CH-SH JH-DH JH-D CH-T JH-Z L-W M-N".split(' ')) put(pair.split('-').toSet(), 0.5f)
    }
}

/** Cuts a word out of what the microphone gives. */
class SpeechCut(private val rate: Int) {
    private val loudness = ArrayList<Float>()

    /** The first and the last loud piece. */
    private var word: IntRange? = null

    /** True when the word is over, or when nobody says anything for too long. */
    val isOver get() = word?.let { loudness.size - 1 - it.last > PAUSE || loudness.size >= LONGEST } ?: (loudness.size >= PATIENCE)
    val hasSpeech get() = word != null

    /** The microphone is switched off for the app: a real one always has some noise. */
    val isDead get() = loudness.size >= 10 && loudness.all { it == 0f }

    /** Takes 50 ms of sound. */
    fun add(piece: FloatArray, count: Int) {
        if (count == 0) return
        var sum = 0.0
        for (i in 0 until count) sum += piece[i] * piece[i]
        loudness += kotlin.math.sqrt(sum / count).toFloat()
        word = find()
    }

    /**
     * Looks at the whole recording every time. A word said at once after the press has no silence before it to compare
     * with, only after it. The level says little: many phones give a word said at arm's length as 0.003 of the loudest sound.
     */
    private fun find(): IntRange? {
        val sorted = loudness.filter { it > 0f }.sorted()
        if (sorted.isEmpty()) return null
        val limit = maxOf(FAINT, 2.5f * sorted[sorted.size / 6])
        var first = -1
        var last = -1
        var loud = 0
        loudness.forEachIndexed { i, level ->
            if (level <= limit) return@forEachIndexed
            // A click of the button is not the beginning of a word.
            if (first < 0 || loud < SHORTEST && i - last > GAP) { first = i; loud = 0 }
            loud++
            last = i
        }
        return if (loud >= SHORTEST) first..last else null
    }

    /** The word with a little of the silence around it: a knock somewhere else must not make it quieter. */
    fun cut(whole: FloatArray): FloatArray {
        val found = word ?: return FloatArray(0)
        val piece = rate / 20
        return whole.copyOfRange(((found.first - 5) * piece).coerceIn(0, whole.size), ((found.last + 7) * piece).coerceIn(0, whole.size))
    }

    override fun toString() = "recorded ${loudness.size} pieces, loudest ${loudness.maxOrNull()}, word $word"

    /** All in pieces of 50 ms. */
    private companion object {
        const val PAUSE = 16
        const val LONGEST = 200
        const val PATIENCE = 100
        const val SHORTEST = 2
        const val GAP = 6
        const val FAINT = 0.0005f
    }
}
