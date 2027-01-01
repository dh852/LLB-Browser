package app.learnbrowser.data

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Hears single sounds with a tiny model in the phone itself, so the voice of the reader goes nowhere and is not kept.
 * The model is described in tools/build-pronounce.py.
 */
class PhoneEar(private val context: Context) : Ear {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The model takes a second or more to start, so it is kept while the reader repeats the word. */
    private var recognizer: OnlineRecognizer? = null
    private val oneAtATime = Mutex()

    override fun rest() {
        scope.launch {
            oneAtATime.withLock {
                recognizer?.release()
                recognizer = null
            }
        }
    }

    override fun canCheck(phrase: String, language: Language) =
        language.code == "en" && Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" && phrase.length <= 60 && PHRASE.matches(Pronunciation.plain(phrase))

    override suspend fun check(phrase: String, isEnough: () -> Boolean, onHeard: () -> Unit): Grade? = withContext(Dispatchers.IO) {
        // It starts while the reader speaks.
        scope.launch { oneAtATime.withLock { runCatching { start() } } }
        val sound = record(isEnough) ?: return@withContext null
        withContext(Dispatchers.Main) { onHeard() }
        try {
            oneAtATime.withLock { grade(phrase, sound) }
        } catch (e: LinkageError) {
            throw IOException(e)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(isEnough: () -> Boolean): FloatArray? = withContext(Dispatchers.IO) {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE)
        val recorder = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        }
        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("No microphone")
            recorder.startRecording()
            val cut = SpeechCut(RATE)
            val raw = ShortArray(RATE / 20)
            val piece = FloatArray(raw.size)
            val all = ArrayList<FloatArray>()
            while (!cut.isOver && !isEnough()) {
                ensureActive()
                // Waits until the whole piece is there.
                val count = recorder.read(raw, 0, raw.size)
                if (count <= 0) throw IOException("Microphone: $count")
                for (i in 0 until count) piece[i] = raw[i] / 32768f
                cut.add(piece, count)
                all += piece.copyOf(count)
            }
            Log.i("Ear", "$cut")
            if (cut.isDead) throw IOException("The microphone gives nothing")
            val whole = FloatArray(all.sumOf { it.size })
            all.fold(0) { at, part -> part.copyInto(whole, at); at + part.size }
            // Stopped by hand right after the word, there is no silence to compare it with. The model hears nothing in mere noise.
            if (cut.hasSpeech) cut.cut(whole) else if (isEnough()) whole else null
        } catch (e: IllegalStateException) {
            throw IOException(e)
        } finally {
            recorder.release()
        }
    }

    /** Null when there is nothing but noise. */
    internal fun grade(phrase: String, sound: FloatArray): Grade? {
        val expected = soundsOf(phrase)
        fun listen(ear: OnlineRecognizer, help: Float, before: Int) =
            hear(ear, expected, sound, help, before).also { Log.i("Ear", "$expected heard $it") }.ifEmpty { null }?.let { SoundMatch.grade(expected, it) }
        // The ear is small and can mishear a short word even from a native speaker, and hears it right from another moment.
        // So a word is wrong only when every attempt says so. A really different word is not accepted with any help.
        val first = listen(start(), 0.8f, RATE / 4)
        if (first == Grade.GOOD) return first
        val second = listen(start(), 1.5f, RATE / 3)
        if (second == Grade.GOOD) return second
        if (first == Grade.FAIR || second == Grade.FAIR) return Grade.FAIR
        val third = listen(start(), 2.5f, RATE / 4)
        if (third != null && third != Grade.POOR) return Grade.FAIR
        if (first != null || second != null || third != null) return Grade.POOR
        // Nothing at all: it takes the word for silence. What it hears now is a guess, too weak to blame the reader.
        val careful = open(attention = 3f)
        return try { listen(careful, 0.8f, RATE / 4) } finally { careful.release() }.takeIf { it != Grade.POOR }
    }

    private fun start() = recognizer ?: open(attention = 1f).also { recognizer = it }

    /** @param attention how unwillingly it takes a piece of sound for silence */
    private fun open(attention: Float) = OnlineRecognizer(
        context.assets,
        OnlineRecognizerConfig(
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig("$FOLDER/encoder.onnx", "$FOLDER/decoder.onnx", "$FOLDER/joiner.onnx"),
                tokens = "$FOLDER/tokens.txt", numThreads = 2,
                // Without it the library closes the whole app. Here it only means that the sounds are separated by spaces.
                modelingUnit = "cjkchar",
            ),
            // A doubtful sound is taken for the right one: a fair word must not be scolded because of a bad microphone.
            decodingMethod = "modified_beam_search", maxActivePaths = 8, blankPenalty = attention, enableEndpoint = false,
        ),
    )

    /**
     * @param help how willingly it takes a doubtful sound for the right one
     * @param before silence before the word: it moves the borders of the pieces in which the model listens
     */
    private fun hear(recognizer: OnlineRecognizer, expected: List<List<String>>, sound: FloatArray, help: Float, before: Int): List<String> {
        val loudest = sound.maxOf { abs(it) }.coerceAtLeast(0.001f)
        val stream = recognizer.createStream(expected.joinToString("/") { "${it.joinToString(" ")} :$help" })
        try {
            stream.acceptWaveform(FloatArray(before), RATE)
            stream.acceptWaveform(FloatArray(sound.size) { sound[it] / loudest * 0.4f }, RATE)
            stream.acceptWaveform(FloatArray(RATE / 2), RATE)
            stream.inputFinished()
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            return recognizer.getResult(stream).tokens.toList()
        } finally {
            stream.release()
        }
    }

    /** All the ways to say the phrase: "read" has two. */
    internal fun soundsOf(phrase: String): List<List<String>> {
        val words = WORD.findAll(Pronunciation.plain(phrase)).map { it.value.trim('\'').uppercase() }.filter { it.isNotEmpty() }.toList()
        val wanted = words.toSet() + words.map { it.removeSuffix("'S") }
        val found = HashMap<String, MutableList<List<String>>>()
        context.assets.open("$FOLDER/words.txt").bufferedReader().useLines { lines ->
            for (line in lines) {
                val end = line.indexOf(' ')
                if (end <= 0) continue
                val word = line.substring(0, end)
                if (word in wanted) found.getOrPut(word) { ArrayList() } += line.substring(end + 1).trim().split(' ')
            }
        }
        val letters by lazy { LetterSounds(context.assets.open("voice/letters.bin")) }
        return words.fold(listOf(emptyList())) { all, word ->
            val ways = found[word]
                ?: found[word.removeSuffix("'S")]?.map { it + "Z" }
                ?: listOf(fromVoice(letters.read(word.replace("'", "").lowercase()).orEmpty()))
            all.flatMap { start -> ways.map { start + it } }.take(MAX_WAYS)
        }
    }

    internal companion object {
        const val RATE = 16_000
        private const val FOLDER = "pronounce"
        private const val MAX_WAYS = 8
        private val PHRASE = Regex("[a-zA-Z][a-zA-Z' \\-.,!?;:\"]*")
        private val WORD = Regex("[a-zA-Z']+")

        /** The sounds of the voice, which LetterSounds gives, in the letters of this model. Longer ones come first. */
        private val LETTERS = listOf(
            "ɜɹ" to "ER1", "əɹ" to "ER0", "A" to "EY1", "I" to "AY1", "O" to "OW1", "W" to "AW1", "Y" to "OY1", "ʤ" to "JH", "ʧ" to "CH",
            "ɑ" to "AA1", "ɔ" to "AO1", "ʌ" to "AH1", "ə" to "AH0", "ᵊ" to "AH0", "ᵻ" to "IH0", "æ" to "AE1", "ɛ" to "EH1", "ɜ" to "ER1",
            "ɪ" to "IH1", "i" to "IY1", "ʊ" to "UH1", "u" to "UW1", "ɹ" to "R", "ɾ" to "T", "ð" to "DH", "θ" to "TH", "ʃ" to "SH", "ʒ" to "ZH",
            "ŋ" to "NG", "j" to "Y", "h" to "HH", "ɡ" to "G", "g" to "G", "b" to "B", "d" to "D", "f" to "F", "k" to "K", "l" to "L",
            "m" to "M", "n" to "N", "p" to "P", "s" to "S", "t" to "T", "T" to "T", "v" to "V", "w" to "W", "z" to "Z",
        )

        fun fromVoice(sounds: String): List<String> {
            val text = sounds.filter { it !in "ˈˌː " }
            val all = ArrayList<String>()
            var at = 0
            while (at < text.length) {
                val next = LETTERS.firstOrNull { text.startsWith(it.first, at) }
                if (next != null) all += next.second
                at += next?.first?.length ?: 1
            }
            return all
        }
    }
}
