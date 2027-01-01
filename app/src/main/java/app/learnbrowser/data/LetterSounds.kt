package app.learnbrowser.data

import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Guesses how an English word is read from its letters. The table is learned from the dictionary of the voice
 * by tools/build-g2p.js, which describes the format and reads words in the same way.
 */
class LetterSounds(input: InputStream) {
    private val units: List<String>
    private val byLetter: Map<Char, List<Int>>
    private val keys: LongArray
    private val prices: ByteArray
    private val backs: ByteArray

    init {
        val data = ByteArrayInputStream(input.use { it.readBytes() })
        val head = ByteArray((data.read() shl 8) or data.read()).also { data.read(it) }
        units = String(head).split('\n')
        byLetter = units.indices.drop(FIRST).groupBy { units[it][0] }
        val count = (0 until 4).fold(0) { sum, _ -> (sum shl 8) or data.read() }
        keys = LongArray(count)
        var last = 0L
        for (i in 0 until count) {
            var shift = 0
            do {
                val byte = data.read()
                last += (byte and 127).toLong() shl shift
                shift += 7
            } while (byte and 128 != 0)
            keys[i] = last
        }
        prices = ByteArray(count).also { data.read(it) }
        backs = ByteArray(count).also { data.read(it) }
    }

    private class Path(val sounds: String, val last: Long, val price: Int)

    /** Sounds without spaces, or null when there is something besides the letters a to z. */
    fun read(word: String): String? {
        if (word.isEmpty() || word.any { it !in 'a'..'z' }) return null
        var paths = listOf(Path("", START, 0))
        for (letter in word) {
            val next = HashMap<Long, Path>()
            for (path in paths) for (unit in byLetter[letter].orEmpty()) {
                val price = path.price + price(path.last, unit)
                val state = ((path.last shl BITS) or unit.toLong()) and HISTORY
                if ((next[state]?.price ?: Int.MAX_VALUE) > price) {
                    next[state] = Path(path.sounds + units[unit].substring(2).replace(" ", ""), state, price)
                }
            }
            paths = next.values.sortedBy { it.price }.take(WIDTH)
        }
        return paths.minByOrNull { it.price + price(it.last, END) }?.sounds?.takeIf { it.isNotEmpty() }?.let(::stressed)
    }

    /** How unlikely [unit] is after the previous ones, falling back to fewer of them when they were never seen. */
    private fun price(history: Long, unit: Int): Int {
        var previous = history
        var total = 0
        while (true) {
            val at = keys.binarySearch((previous shl BITS) or unit.toLong())
            if (at >= 0 && prices[at] != NONE) return total + (prices[at].toInt() and 255)
            if (previous == 0L) return total + NEVER
            val back = keys.binarySearch(previous)
            if (back >= 0) total += backs[back].toInt() and 255
            previous = previous and (1L shl (BITS * (length(previous) - 1))) - 1
        }
    }

    private fun length(history: Long): Int = (64 - history.countLeadingZeroBits() + BITS - 1) / BITS

    companion object {
        private const val BITS = 10
        private const val HISTORY = (1L shl (5 * BITS)) - 1
        private const val START = 1L
        private const val END = 2
        private const val FIRST = 3
        private const val NEVER = 128
        private const val WIDTH = 24
        private const val NONE = 255.toByte()
        private val VOWEL = Regex("[aeiouæɑɔəɛɜɪʊʌᵻAIOWY]")

        /** Every word has one main stress. */
        fun stressed(sounds: String): String = when {
            'ˈ' in sounds -> sounds
            'ˌ' in sounds -> sounds.replaceFirst('ˌ', 'ˈ')
            else -> VOWEL.find(sounds)?.let { sounds.substring(0, it.range.first) + "ˈ" + sounds.substring(it.range.first) } ?: sounds
        }
    }
}
