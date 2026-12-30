package app.learnbrowser.aloud

import app.learnbrowser.data.Language
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the player shows. Times are in seconds of listening at the chosen speed. */
data class AloudState(
    val title: String,
    val isPlaying: Boolean = true,
    /** The sound is not ready yet. */
    val isWaiting: Boolean = false,
    val position: Float = 0f,
    val length: Float = 0f,
    val speed: Float = 1f,
    /** The voice could not read several pieces in a row. */
    val failed: Boolean = false,
)

/** What is being read now: a piece of the text and the word in it. */
data class AloudPlace(val piece: Int, val start: Int, val end: Int)

/**
 * Reads a long text aloud. The sound of the next pieces is made while the current one is heard.
 * All calls come from the thread of [scope]; [maker] does the slow work and must run one task at a time.
 */
class ReadAloud(
    private val scope: CoroutineScope,
    private val maker: CoroutineDispatcher,
    private val output: Output,
    private val make: suspend (text: String, language: Language?) -> Sound?,
    private val onPlace: (AloudPlace) -> Unit,
    /** Gives the text that follows, such as the next chapter, or null at the very end. */
    private val more: suspend () -> AloudText?,
) {
    private val shown = MutableStateFlow<AloudState?>(null)
    /** Null while nothing is being read. */
    val state: StateFlow<AloudState?> = shown.asStateFlow()

    private var text: AloudText? = null
    private var piece = 0
    /** Seconds from the start of the piece, at normal speed. */
    private var inside = 0f
    private var reading: Job? = null
    private var cut: Cut? = null
    private val sounds = HashMap<Int, Deferred<Sound?>>()
    /** The real length of the pieces that were made. */
    private val lengths = HashMap<Int, Float>()
    private var perLetter = 0.065f
    private var speed = 1f

    fun start(text: AloudText, speed: Float) {
        this.speed = speed
        open(text)
        shown.value = AloudState(text.title, speed = speed)
        play()
    }

    private fun open(text: AloudText) {
        forgetSounds()
        lengths.clear()
        this.text = text
        piece = text.first
        inside = 0f
    }

    /**
     * The piece is read from the middle. Where a word is in a made sound is only a guess, so the rest
     * of the piece gets its own sound: that starts exactly with the word.
     */
    private class Cut(val letter: Int, val seconds: Float, val sound: Deferred<Sound?>)

    private fun dropCut() {
        cut?.sound?.cancel()
        cut = null
    }

    fun play() {
        if (text == null) return
        reading?.cancel()
        shown.update { it?.copy(isPlaying = true, failed = false) }
        reading = scope.launch { read() }
    }

    fun pause() {
        reading?.cancel()
        shown.update { it?.copy(isPlaying = false, isWaiting = false) }
    }

    fun toggle() = if (shown.value?.isPlaying == true) pause() else play()

    fun stop() {
        reading?.cancel()
        forgetSounds()
        text = null
        shown.value = null
    }

    fun changeSpeed(value: Float) {
        speed = value
        showTime()
        continueFromHere()
    }

    /** The sound is made again, for example with another voice. */
    fun voiceChanged() {
        forgetSounds()
        lengths.clear()
        inside = 0f
        continueFromHere()
    }

    /** Goes forward or back by [seconds] of listening. */
    fun skip(seconds: Float) = shown.value?.let { goTo(it.position + seconds) } ?: Unit

    /** Goes to this time of listening. */
    fun goTo(seconds: Float) {
        val pieces = text?.pieces ?: return
        var left = (seconds * speed).coerceAtLeast(0f)
        var index = 0
        while (index < pieces.lastIndex && left >= length(index)) left -= length(index++)
        dropCut()
        piece = index
        inside = left.coerceIn(0f, (length(index) - 0.2f).coerceAtLeast(0f))
        dropFarSounds()
        showTime()
        tell(piece, null)
        continueFromHere()
    }

    /** Reads from this word on, also when the reading was paused. */
    fun goToWord(index: Int, letter: Int) {
        val now = text ?: return
        val whole = now.pieces.getOrNull(index) ?: return
        reading?.cancel()
        dropCut()
        piece = index
        inside = 0f
        if (whole.take(letter).any(Char::isLetterOrDigit)) {
            inside = length(index) * letter / whole.length
            val rest = scope.async { withContext(maker) { make(whole.substring(letter), now.language) } }
            cut = Cut(letter, inside, rest)
        }
        dropFarSounds()
        showTime()
        play()
    }

    private fun continueFromHere() {
        if (shown.value?.isPlaying == true) play()
    }

    private suspend fun read() {
        var silentPieces = 0
        while (true) {
            var now = text ?: return
            if (piece >= now.pieces.size) {
                shown.update { it?.copy(isWaiting = true) }
                now = more()?.takeIf { it.pieces.isNotEmpty() } ?: return finish(now)
                open(now)
                shown.update { it?.copy(title = now.title) }
            }
            val index = piece
            tell(index, null)
            val part = cut
            val task = part?.sound ?: soundOf(index)
            if (!task.isCompleted) shown.update { it?.copy(isWaiting = true) }
            val sound = task.await()
            shown.update { it?.copy(isWaiting = false) }
            if (sound == null) {
                // One strange piece is left out; many of them mean that the voice does not work.
                if (++silentPieces >= MAX_SILENT) {
                    forgetSounds()
                    shown.update { it?.copy(isPlaying = false, failed = true) }
                    return
                }
            } else {
                silentPieces = 0
                if (part == null) learn(index, sound)
                val skipped = part?.seconds ?: 0f
                val ahead = scope.launch { makeAhead(index) }
                try {
                    var word: WordMark? = null
                    var told = -1f
                    output.play(sound, ((inside - skipped) * sound.rate).toInt().coerceIn(0, sound.samples.size - 1), speed) { at ->
                        inside = skipped + at.toFloat() / sound.rate
                        // Often enough for the clock, but not for every word of a whole novel.
                        if (inside - told > 0.4f || inside < told) {
                            told = inside
                            showTime()
                        }
                        val current = sound.marks.lastOrNull { it.at <= at }
                        if (current != word) {
                            word = current
                            tell(index, current, part?.letter ?: 0)
                        }
                    }
                    delay(((if (index in now.ends) PARAGRAPH_MS else SENTENCE_MS) / speed).toLong())
                } finally {
                    ahead.cancel()
                }
            }
            dropCut()
            piece = index + 1
            inside = 0f
        }
    }

    private fun finish(text: AloudText) {
        piece = text.first
        inside = 0f
        shown.update { it?.copy(isPlaying = false, isWaiting = false) }
        showTime()
    }

    private fun soundOf(index: Int): Deferred<Sound?> = sounds.getOrPut(index) {
        val now = text!!
        scope.async { withContext(maker) { make(now.pieces[index], now.language) } }
    }

    private suspend fun makeAhead(index: Int) {
        var ready = 0f
        var next = index + 1
        val now = text ?: return
        while (next < now.pieces.size && next <= index + KEEP_AHEAD && ready < AHEAD_SECONDS * speed) {
            soundOf(next).await()?.let { learn(next, it) }
            ready += length(next++)
        }
        dropFarSounds()
    }

    private fun learn(index: Int, sound: Sound) {
        val pieces = text?.pieces ?: return
        val isNew = lengths.put(index, sound.seconds) == null
        // Short ones say little about the pace.
        if (isNew && pieces[index].length > 30) perLetter += (sound.seconds / pieces[index].length - perLetter) * 0.2f
        showTime()
    }

    private fun length(index: Int) = lengths[index] ?: (text!!.pieces[index].length * perLetter).coerceAtLeast(0.4f)

    private fun showTime() {
        val pieces = text?.pieces ?: return
        var before = 0f
        var all = 0f
        for (i in pieces.indices) {
            if (i == piece) before = all
            all += length(i)
        }
        if (piece >= pieces.size) before = all
        shown.update { it?.copy(position = (before + inside) / speed, length = all / speed, speed = speed) }
    }

    /** [from] is the letter of the piece where its sound starts. */
    private fun tell(index: Int, word: WordMark?, from: Int = 0) =
        onPlace(if (word == null) AloudPlace(index, 0, 0) else AloudPlace(index, from + word.start, from + word.end))

    /** Sound takes about 5 MB a minute. */
    private fun dropFarSounds() {
        val far = sounds.keys.filter { it < piece - KEEP_BEHIND || it > piece + KEEP_AHEAD }
        for (index in far) sounds.remove(index)?.cancel()
    }

    private fun forgetSounds() {
        dropCut()
        sounds.values.forEach { it.cancel() }
        sounds.clear()
    }

    private companion object {
        const val AHEAD_SECONDS = 60f
        const val KEEP_BEHIND = 8
        const val KEEP_AHEAD = 40
        const val MAX_SILENT = 4
        const val SENTENCE_MS = 100f
        const val PARAGRAPH_MS = 380f
    }
}
