package app.learnbrowser.aloud

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.learnbrowser.data.Language
import app.learnbrowser.data.PhoneVoice
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Sound of one piece of text. */
class Sound(val samples: ShortArray, val rate: Int, val marks: List<WordMark>) {
    val seconds get() = samples.size.toFloat() / rate
}

/** Turns pieces of text into sound, one at a time. */
interface AloudVoice {
    /** Null when it cannot read this. [voice] is the number of a speaker, for voices that have several. */
    suspend fun make(text: String, language: Language, voice: Int): Sound?
    fun close()
}

/** Supertonic 3 through sherpa-onnx: 31 languages with the same ten speakers, about four times quicker than Kokoro. */
class SupertonicVoice(folder: File, threads: Int) : AloudVoice {
    private val engine: OfflineTts

    init {
        fun file(name: String) = File(folder, name).path
        val model = OfflineTtsSupertonicModelConfig(
            durationPredictor = file("duration_predictor.int8.onnx"), textEncoder = file("text_encoder.int8.onnx"),
            vectorEstimator = file("vector_estimator.int8.onnx"), vocoder = file("vocoder.int8.onnx"),
            ttsJson = file("tts.json"), unicodeIndexer = file("unicode_indexer.bin"), voiceStyle = file("voice.bin"),
        )
        engine = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(supertonic = model, numThreads = threads)))
    }

    override suspend fun make(text: String, language: Language, voice: Int): Sound? {
        if (language.code !in LANGUAGES) return null
        val config = GenerationConfig(sid = voice, numSteps = STEPS, extra = mapOf("lang" to language.code))
        val audio = engine.generateWithConfig(text, config)
        if (audio.samples.isEmpty()) return null
        val samples = ShortArray(audio.samples.size) { (audio.samples[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        return Sound(samples, audio.sampleRate, guessMarks(text, samples.size))
    }

    override fun close() = engine.release()

    companion object {
        /** More steps sound a little better, but a middle-class phone would not keep up with the reading. */
        private const val STEPS = 4
        val LANGUAGES = setOf(
            "ar", "bg", "cs", "da", "de", "el", "en", "es", "et", "fi", "fr", "hi", "hr", "hu", "id", "it", "ja", "ko", "lt", "lv",
            "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
        )
        /** The best ones for the language, the first is the default. Russian ones were chosen by ear. */
        fun voicesFor(language: Language) = if (language.code == "ru") listOf(3, 5, 7, 8) else (0..9).toList()
        const val WOMEN = 5
        val FILES = setOf(
            "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx",
            "tts.json", "unicode_indexer.bin", "voice.bin",
        )
    }
}

/** The speech of the phone. It makes files, so that pauses, speed and the marks of words work as with other voices. */
class PhoneAloudVoice(private val context: Context) : AloudVoice {
    private var engine: TextToSpeech? = null
    private val file = File(context.cacheDir, "aloud.wav")

    /** What is being made now. Answers about anything else come from a piece that was given up. */
    private var asked: Pair<String, CompletableDeferred<Boolean>>? = null
    private var count = 0
    private val oneAtATime = Mutex()
    private val ranges = mutableListOf<WordMark>()

    override suspend fun make(text: String, language: Language, voice: Int): Sound? = oneAtATime.withLock { makeFile(text, language) }

    private suspend fun makeFile(text: String, language: Language): Sound? {
        val engine = engine ?: start() ?: return null
        if (engine.setLanguage(PhoneVoice.localeOf(language)) < TextToSpeech.LANG_AVAILABLE) return null
        val id = "aloud${count++}"
        val done = CompletableDeferred<Boolean>()
        synchronized(ranges) {
            asked = id to done
            ranges.clear()
        }
        if (engine.synthesizeToFile(text, Bundle(), file, id) != TextToSpeech.SUCCESS) return null
        if (withTimeoutOrNull(TIMEOUT_MS) { done.await() } != true) return null
        val (samples, rate) = try {
            readWav(file.readBytes())
        } catch (_: IOException) {
            null
        } finally {
            file.delete()
        } ?: return null
        val told = synchronized(ranges) { ranges.toList() }
        return Sound(samples, rate, told.ifEmpty { guessMarks(text, samples.size) })
    }

    private suspend fun start(): TextToSpeech? {
        val started = CompletableDeferred<Int>()
        val new = TextToSpeech(context) { started.complete(it) }
        if (withTimeoutOrNull(TIMEOUT_MS) { started.await() } != TextToSpeech.SUCCESS) {
            new.shutdown()
            return null
        }
        new.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = answer(id, true)
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = answer(id, false)
            override fun onError(id: String?, code: Int) = answer(id, false)
            override fun onStop(id: String?, interrupted: Boolean) = answer(id, false)
            override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) {
                synchronized(ranges) { if (asked?.first == id) ranges += WordMark(start, end, frame) }
            }
        })
        engine = new
        return new
    }

    private fun answer(id: String?, isDone: Boolean) {
        val now = synchronized(ranges) { asked }
        if (now?.first == id) now?.second?.complete(isDone)
    }

    override fun close() {
        engine?.shutdown()
        engine = null
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
    }
}

/** Sound with 16 bits and its rate, or null for other kinds of files. Two channels become one. */
internal fun readWav(bytes: ByteArray): Pair<ShortArray, Int>? {
    if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
    val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    var at = 12
    var channels = 1
    var rate = 0
    while (at + 8 <= bytes.size) {
        val name = String(bytes, at, 4, Charsets.US_ASCII)
        val size = data.getInt(at + 4)
        val body = at + 8
        if (name == "fmt ") {
            channels = data.getShort(body + 2).toInt()
            rate = data.getInt(body + 4)
            if (data.getShort(body + 14).toInt() != 16) return null
        } else if (name == "data") {
            // Some engines do not go back to write the size.
            val length = if (size <= 0) bytes.size - body else minOf(size, bytes.size - body)
            if (rate <= 0 || channels !in 1..2) return null
            return ShortArray(length / 2 / channels) { data.getShort(body + it * 2 * channels) } to rate
        }
        if (size < 0) return null
        at = body + size + size % 2
    }
    return null
}
