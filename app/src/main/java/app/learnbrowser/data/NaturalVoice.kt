package app.learnbrowser.data

import android.app.ActivityManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.ai.ComputerVoice
import com.k2fsa.sherpa.onnx.GenerationConfig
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Sound with samples from -1 to 1. */
class Speech(val samples: FloatArray, val rate: Int)

/** Turns text into sound. */
interface Speaking {
    /** Null when it cannot read the text, for example because it is not in English. */
    fun speak(text: String, speaker: Speaker): Speech?
    fun close()
}

/** Kokoro through sherpa-onnx. Takes a few seconds to start and about 400 MB of memory. */
class KokoroSpeaking(context: Context, folder: File, threads: Int = defaultThreads()) : Speaking {
    private val forms = File(folder, "lexicon-forms.txt")
    private val lexicon = File(folder, VoicePack.LEXICON)
    private val words: Set<String>
    private val engine: OfflineTts
    private val pronunciation: Pronunciation

    init {
        // Rewritten each time, because a new version of the app may bring a better file.
        context.assets.open("voice/lexicon-forms.txt").use { from -> forms.outputStream().use(from::copyTo) }
        words = wordsOf(lexicon) + wordsOf(forms)
        pronunciation = Pronunciation(words::contains, ::lookUp, LetterSounds(context.assets.open("voice/letters.bin")))
        val kokoro = OfflineTtsKokoroModelConfig(
            model = File(folder, VoicePack.MODEL).path, voices = File(folder, VoicePack.VOICES).path,
            tokens = File(folder, VoicePack.TOKENS).path, lexicon = "${lexicon.path},${forms.path}",
        )
        engine = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(kokoro = kokoro, numThreads = threads)))
    }

    override fun speak(text: String, speaker: Speaker): Speech? {
        // The engine leaves out words it does not know without saying so, therefore it gets the sounds of such texts.
        val audio = if (pronunciation.isAllKnown(text)) {
            engine.generate(Pronunciation.plain(text), speaker.id, 1f)
        } else {
            val sounds = pronunciation.soundsOf(text) ?: return null
            val config = GenerationConfig(sid = speaker.id, phonemeCodepoints = arrayOf(sounds.codePoints().toArray()))
            engine.generateWithConfig(text, config)
        }
        return Speech(audio.samples, audio.sampleRate).takeIf { it.samples.isNotEmpty() }
    }

    override fun close() = engine.release()

    private fun lookUp(asked: Set<String>): Map<String, String> {
        val found = HashMap<String, String>()
        for (file in listOf(forms, lexicon)) file.forEachLine { line ->
            val word = line.substringBefore(' ').lowercase()
            if (word in asked) found[word] = line.substringAfter(' ').replace(" ", "")
        }
        return found
    }

    private fun wordsOf(file: File): Set<String> =
        file.useLines { lines -> lines.mapTo(HashSet(300_000)) { it.substringBefore(' ').lowercase() } }

    companion object {
        fun defaultThreads() = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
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
    private val player: SpeechPlayer = SpeechPlayer(),
    private val play: (Speech) -> Unit = player::play,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
    private val saved: SoundCache? = null,
    /** Phones with little memory start the voice only when a word is looked up. */
    private val canWarmUp: Boolean = true,
    private val computer: ComputerVoice? = null,
) : Voice {
    constructor(context: Context, settings: Settings, pack: VoicePack, computer: ComputerVoice) : this(
        settings::speaker, pack::isReady, PhoneVoice(context), { KokoroSpeaking(context, pack.folder) },
        saved = SoundCache(File(context.cacheDir, "words")),
        canWarmUp = !context.getSystemService(ActivityManager::class.java).isLowRamDevice,
        computer = computer,
    )

    override var making by mutableStateOf<String?>(null)
        private set
    private var speaking: Speaking? = null
    private val said = LruCache<Pair<String, Speaker>, Speech>(40)
    private val oneAtATime = Mutex()
    private var saying: Job? = null
    private var preparing: Job? = null
    private var resting: Job? = null

    override fun say(text: String, language: Language, isAsked: Boolean) {
        val speaker = speakerFor(language) ?: return phone.say(text, language, isAsked)
        saying?.cancel()
        making = text
        saying = scope.launch {
            val speech = speech(text, language, speaker)
            withContext(Dispatchers.Main) {
                making = null
                if (speech != null) play(speech) else phone.say(text, language, isAsked)
            }
        }
    }

    override fun forget() {
        saying?.cancel()
        making = null
        phone.forget()
    }

    override fun stop() {
        forget()
        player.stop()
        phone.stop()
    }

    override fun warmUp(language: Language) {
        if (!canWarmUp || speakerFor(language) == null) return
        scope.launch {
            // While the computer reads, the memory of the phone is better left to the pages.
            if (computer?.check() != true && isReady()) withEngine { }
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

    override fun sayByPhone(text: String, language: Language) {
        saying?.cancel()
        making = null
        phone.say(text, language)
    }

    private fun speakerFor(language: Language) = if (language.code == "en" && (isReady() || computer?.isKnown == true)) speaker() else null

    /** One at a time: a press while the same word is being made beforehand waits for that. */
    private suspend fun speech(text: String, language: Language, speaker: Speaker): Speech? = oneAtATime.withLock {
        findOrMake(text, language, speaker)
    }

    private suspend fun findOrMake(text: String, language: Language, speaker: Speaker): Speech? {
        val key = text to speaker
        (said[key] ?: saved?.get(text, speaker))?.let {
            said.put(key, it)
            return it
        }
        val spoken = PhoneVoice.spoken(text, language)
        // The computer is quicker, but nobody waits long for a word.
        val distant = computer?.takeIf { it.isWorthAsking }?.speak(spoken, speaker.id, COMPUTER_MS)
        val speech = when {
            distant != null -> Speech(FloatArray(distant.samples.size) { distant.samples[it] / 32767f }, distant.rate)
            isReady() -> withEngine { it.speak(spoken, speaker) }
            else -> null
        }
        return speech?.also {
            said.put(key, it)
            saved?.put(text, speaker, it)
        }
    }

    /** Null when the engine is broken. */
    private fun <T> withEngine(work: (Speaking) -> T): T? {
        resting?.cancel()
        return try {
            work(speaking ?: start().also { speaking = it })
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
                rest()
            }
        }
    }

    private fun failed(e: Throwable): Nothing? {
        Log.w("NaturalVoice", e)
        return null
    }

    private fun rest() {
        speaking?.close()
        speaking = null
    }

    override fun close() {
        phone.close()
        scope.launch { rest() }.invokeOnCompletion { scope.cancel() }
    }

    private companion object {
        const val COMPUTER_MS = 5_000L
        const val PREPARE_AFTER_MS = 400L
        const val REST_AFTER_MS = 5 * 60_000L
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

class SpeechPlayer {
    private var track: AudioTrack? = null

    fun stop() {
        track?.release()
        track = null
    }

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
