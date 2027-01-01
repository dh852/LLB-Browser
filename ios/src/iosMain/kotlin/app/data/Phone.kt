package app.learnbrowser.data

import android.content.Context
import android.widget.Toast
import app.learnbrowser.R
import app.learnbrowser.Shell
import app.learnbrowser.Texts
import app.learnbrowser.ai.ComputerVoice
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.rawNames
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.setActive
import platform.Foundation.NSNumber
import platform.NaturalLanguage.NLLanguageRecognizer
import shim.toNSData

/** The language of the app's own texts. */
class InterfaceLanguage(context: Context) {
    private val prefs = context.getSharedPreferences("interface", Context.MODE_PRIVATE)

    /** Null for the language of the system. */
    val chosen: Language? get() = prefs.getString("language", null)?.let(::Language)

    fun choose(language: Language?) {
        prefs.edit().putString("language", language?.code)
        apply()
    }

    fun apply() {
        Locale.chosen = chosen?.let { Locale(it.code) }
        // Russian is what these readers know better than English.
        Texts.language = Locale.getDefault().language.takeIf { code -> ALL.any { it.code == code } } ?: "en"
    }

    companion object {
        /** The languages that the app is translated into. */
        val ALL = listOf(Language("en"), Language("ru"))
    }
}

/** The library itself is called from Swift, see Host. */
class MlKitTranslator : QuickTranslator {
    override suspend fun prepare(languages: LanguagePair) {
        if (languages.target == languages.native) return
        val isDone = suspendCancellableCoroutine { next ->
            Shell.host.prepare(languages.target.code, languages.native.code) { if (next.isActive) next.resume(it) }
        }
        if (!isDone) throw IOException("no languages")
    }

    override suspend fun translate(text: String, languages: LanguagePair): String {
        if (languages.target == languages.native) return text
        return suspendCancellableCoroutine { next ->
            Shell.host.translate(text, languages.target.code, languages.native.code) { if (next.isActive) next.resume(it) }
        } ?: throw IOException("no translation")
    }
}

/** Works on the phone, without a connection. */
internal suspend fun systemGuesses(text: String): List<LanguageGuess> {
    val finder = NLLanguageRecognizer()
    finder.processString(text)
    return finder.languageHypothesesWithMaximum(5u).mapNotNull { (tag, sure) ->
        Languages.ofTag(tag.toString())?.let { LanguageGuess(it, (sure as NSNumber).floatValue) }
    }
}

/** The big voices do not run on an iPhone yet. Everything asks about the state first. */
class VoicePack(@Suppress("UNUSED_PARAMETER") context: Context, private val kind: Kind = WORDS) {
    enum class Kind { WORDS, ALOUD }

    val folder = File(context.filesDir, "voice-" + kind.name.lowercase())
    val isReady get() = false
    val isLoading get() = false
    fun currentState(): PackState = PackState.Unsupported
    fun install(): Flow<PackState> = flowOf(PackState.Unsupported)
    fun remove() = Unit

    companion object {
        val WORDS = Kind.WORDS
        val ALOUD = Kind.ALOUD
    }
}

internal object AudioRoom {
    /** Sound is heard also when the phone is set to silent, as in players. */
    fun open() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, error = null)
        session.setMode(AVAudioSessionModeSpokenAudio, null)
        session.setActive(true, null)
    }

    fun voiceFor(language: Language): AVSpeechSynthesisVoice? {
        val code = PhoneVoice.localeOf(language).language
        val wanted = AVSpeechSynthesisVoice.currentLanguageCode()
        val fitting = AVSpeechSynthesisVoice.speechVoices().filterIsInstance<AVSpeechSynthesisVoice>()
            .filter { it.language.substringBefore('-') == code && "eloquence" !in it.identifier && "speech.synthesis" !in it.identifier }
        val best = fitting.maxOfOrNull { it.quality.toInt() } ?: return AVSpeechSynthesisVoice.voiceWithLanguage(code)
        val good = fitting.filter { it.quality.toInt() == best }
        return good.firstOrNull { it.language == wanted } ?: good.firstOrNull { it.language == USUAL[code] } ?: good.first()
    }

    private val USUAL = mapOf("en" to "en-US", "es" to "es-ES", "pt" to "pt-BR", "fr" to "fr-FR", "zh" to "zh-CN", "de" to "de-DE")
}

/** The speech of the phone itself: free, and works offline. */
class PhoneVoice(private val context: Context) : Voice {
    private var engine: AVSpeechSynthesizer? = null

    override fun say(text: String, language: Language, isAsked: Boolean) {
        val voice = AudioRoom.voiceFor(language) ?: return if (isAsked) complain(language) else Unit
        AudioRoom.open()
        val engine = engine ?: AVSpeechSynthesizer().also { engine = it }
        engine.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        engine.speakUtterance(AVSpeechUtterance.speechUtteranceWithString(spoken(text, language)).also { it.voice = voice })
    }

    private fun complain(language: Language) =
        Toast.makeText(context, context.getString(R.string.no_voice, language.displayName()), Toast.LENGTH_LONG).show()

    override fun close() {
        engine?.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        engine = null
    }

    internal companion object {
        fun localeOf(language: Language): Locale = Locale.forLanguageTag(
            when (language.code) {
                "no" -> "nb"
                "tl" -> "fil"
                else -> language.code
            },
        )

        /** Dictionary shorthand is read in full. */
        fun spoken(text: String, language: Language) = if (language.code != "en") text else text
            .replace(Regex("\\bsth\\b"), "something").replace(Regex("\\bsb\\b"), "somebody")
    }
}

fun naturalVoice(context: Context, settings: Settings, pack: VoicePack, computer: ComputerVoice) = NaturalVoice(
    settings::speaker, pack::isReady, PhoneVoice(context), { throw IOException("not here") },
    saved = SoundCache(File(context.cacheDir, "words")), canWarmUp = false, computer = computer,
)

/** Plays the recordings of the speakers that come with the app. */
class SamplePlayer(private val context: Context) {
    private var player: AVAudioPlayer? = null

    fun play(speaker: Speaker) {
        stop()
        AudioRoom.open()
        val data = context.assets.open("raw/${rawNames[speaker.sample]}.m4a").use { it.readBytes() }
        player = AVAudioPlayer(data = data.toNSData(), error = null).apply { play() }
    }

    fun stop() {
        player?.stop()
        player = null
    }
}

internal class SpeechPlayer {
    private var player: AVAudioPlayer? = null

    fun stop() {
        player?.stop()
        player = null
    }

    fun play(speech: Speech) {
        stop()
        AudioRoom.open()
        val samples = ShortArray(speech.samples.size) { (speech.samples[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
        player = AVAudioPlayer(data = wavOf(samples, speech.rate).toNSData(), error = null).apply { play() }
    }
}

/** A file with one channel of 16 bits. */
internal fun wavOf(samples: ShortArray, rate: Int): ByteArray {
    val size = samples.size * 2
    val out = ByteArray(44 + size)
    fun put(at: Int, value: Int, bytes: Int) { for (i in 0 until bytes) out[at + i] = (value shr (8 * i)).toByte() }
    "RIFF".encodeToByteArray().copyInto(out, 0)
    put(4, 36 + size, 4)
    "WAVEfmt ".encodeToByteArray().copyInto(out, 8)
    put(16, 16, 4)
    put(20, 1, 2)
    put(22, 1, 2)
    put(24, rate, 4)
    put(28, rate * 2, 4)
    put(32, 2, 2)
    put(34, 16, 2)
    "data".encodeToByteArray().copyInto(out, 36)
    put(40, size, 4)
    for (i in samples.indices) put(44 + i * 2, samples[i].toInt(), 2)
    return out
}
