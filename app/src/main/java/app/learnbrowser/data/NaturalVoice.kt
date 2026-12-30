package app.learnbrowser.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.util.Log
import android.util.LruCache
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Sound with samples from -1 to 1. */
class Speech(val samples: FloatArray, val rate: Int)

/** Turns text into sound. */
interface Speaking {
    /** Null when it does not know how to pronounce something in the text. */
    fun speak(text: String, speaker: Speaker): Speech?
    fun close()
}

/** Kokoro through sherpa-onnx. Takes a few seconds to start and about 400 MB of memory. */
class KokoroSpeaking(context: Context, folder: File) : Speaking {
    private val forms = File(folder, "lexicon-forms.txt")
    private val lexicon = File(folder, VoicePack.LEXICON)
    private val words: Set<String>
    private val engine: OfflineTts

    init {
        // Rewritten each time, because a new version of the app may bring a better file.
        context.assets.open("voice/lexicon-forms.txt").use { from -> forms.outputStream().use(from::copyTo) }
        words = wordsOf(lexicon) + wordsOf(forms)
        val kokoro = OfflineTtsKokoroModelConfig(
            model = File(folder, VoicePack.MODEL).path, voices = File(folder, VoicePack.VOICES).path,
            tokens = File(folder, VoicePack.TOKENS).path, lexicon = "${lexicon.path},${forms.path}",
        )
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
        engine = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(kokoro = kokoro, numThreads = threads)))
    }

    override fun speak(text: String, speaker: Speaker): Speech? {
        // The engine leaves out words it does not know without saying so.
        val asked = Pronounced.wordsIn(text) ?: return null
        if (asked.any { it !in words }) return null
        val audio = engine.generate(text.replace('’', '\''), speaker.id, 1f)
        return Speech(audio.samples, audio.sampleRate).takeIf { it.samples.isNotEmpty() }
    }

    override fun close() = engine.release()

    private fun wordsOf(file: File): Set<String> =
        file.useLines { lines -> lines.mapTo(HashSet(300_000)) { it.substringBefore(' ').lowercase() } }
}

internal object Pronounced {
    /** The words to look up, or null when the text has something that is not a word. */
    fun wordsIn(text: String): List<String>? {
        val plain = text.replace('’', '\'').lowercase()
        if (plain.any { it.isDigit() }) return null
        return Regex("[\\p{L}\\p{M}']+").findAll(plain).map { it.value.trim('\'') }.filter { it.isNotEmpty() }.toList().ifEmpty { null }
    }
}

/**
 * The natural voice for English. Everything it cannot say, and all other languages, go to the voice of the phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NaturalVoice(
    private val speaker: () -> Speaker?,
    private val isReady: () -> Boolean,
    private val phone: Voice,
    private val start: () -> Speaking,
    private val play: (Speech) -> Unit = SpeechPlayer()::play,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
) : Voice {
    constructor(context: Context, settings: Settings, pack: VoicePack) : this(
        settings::speaker, pack::isReady, PhoneVoice(context), { KokoroSpeaking(context, pack.folder) },
    )

    private var speaking: Speaking? = null
    private val said = LruCache<Pair<String, Speaker>, Speech>(40)
    private var saying: Job? = null
    private var preparing: Job? = null
    private var resting: Job? = null

    override fun say(text: String, language: Language) {
        val speaker = speakerFor(language) ?: return phone.say(text, language)
        saying?.cancel()
        saying = scope.launch {
            val speech = speech(text, language, speaker)
            withContext(Dispatchers.Main) { if (speech != null) play(speech) else phone.say(text, language) }
        }
    }

    /** Makes the sound beforehand, so that it comes at once when asked for. */
    override fun prepare(text: String, language: Language) {
        val speaker = speakerFor(language) ?: return
        preparing?.cancel()
        preparing = scope.launch {
            // Most looked up words are not listened to when the reader goes through them quickly.
            delay(PREPARE_AFTER_MS)
            speech(text, language, speaker)
        }
    }

    private fun speakerFor(language: Language) = if (language.code == "en" && isReady()) speaker() else null

    private fun speech(text: String, language: Language, speaker: Speaker): Speech? {
        val key = text to speaker
        said[key]?.let { return it }
        resting?.cancel()
        return try {
            val engine = speaking ?: start().also { speaking = it }
            engine.speak(PhoneVoice.spoken(text, language), speaker)?.also { said.put(key, it) }
        } catch (e: IOException) {
            failed(e)
        } catch (e: RuntimeException) {
            failed(e)
        } catch (e: LinkageError) {
            failed(e)
        } finally {
            // It takes a lot of memory, which the pages need more.
            resting = scope.launch {
                delay(REST_AFTER_MS)
                stop()
            }
        }
    }

    private fun failed(e: Throwable): Speech? {
        Log.w("NaturalVoice", e)
        return null
    }

    private fun stop() {
        speaking?.close()
        speaking = null
    }

    override fun close() {
        phone.close()
        scope.launch { stop() }.invokeOnCompletion { scope.cancel() }
    }

    private companion object {
        const val PREPARE_AFTER_MS = 400L
        const val REST_AFTER_MS = 3 * 60_000L
    }
}

/** Plays the recordings of the speakers that come with the app. */
class SamplePlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun play(speaker: Speaker) {
        stop()
        player = MediaPlayer.create(context, speaker.sample)?.apply { start() }
    }

    fun stop() {
        player?.release()
        player = null
    }
}

private class SpeechPlayer {
    private var track: AudioTrack? = null

    fun play(speech: Speech) {
        track?.release()
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(speech.rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(speech.samples.size * Float.SIZE_BYTES)
            .build().apply {
                write(speech.samples, 0, speech.samples.size, AudioTrack.WRITE_BLOCKING)
                play()
            }
    }
}
