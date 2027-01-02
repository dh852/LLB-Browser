package app.learnbrowser.aloud

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.ai.ComputerVoice
import app.learnbrowser.data.Language
import app.learnbrowser.data.LanguageFinder
import app.learnbrowser.data.PackState
import app.learnbrowser.data.SamplePhrases
import app.learnbrowser.data.SamplePlayer
import app.learnbrowser.data.Settings
import app.learnbrowser.data.Speaker
import app.learnbrowser.data.Speech
import app.learnbrowser.data.SpeechPlayer
import app.learnbrowser.data.VoicePack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The page that is being read aloud. */
interface AloudPage {
    fun show(place: AloudPlace)
    fun hide()

    /** The text after this one, or null. */
    suspend fun next(): AloudText?
}

/** What is known about a voice on the computer. */
enum class Distant { NO_COMPUTER, READY, OFF, NOT_INSTALLED }

/** Connects the reading with the page, the voices, the settings and the notification. */
@OptIn(ExperimentalCoroutinesApi::class)
class AloudModel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val pack: VoicePack,
    private val computer: ComputerVoice?,
    /** The other voice of the computer, for the languages of [SupertonicVoice]. */
    private val worldComputer: ComputerVoice?,
    val own: OwnVoices = OwnVoices(context),
    private val finder: LanguageFinder = LanguageFinder(),
    private val likely: () -> List<Language>,
) {
    private val maker = Dispatchers.Default.limitedParallelism(1)
    /** Outlives the screen for a moment, to give the memory of the voice back. */
    private val cleaning = CoroutineScope(SupervisorJob() + maker)
    private var natural: SupertonicVoice? = null
    /** The voice of the reader that was used last, by its number. */
    private var ownEngine: Pair<Int, OwnAloudVoice>? = null
    private val phone = PhoneAloudVoice(context)
    private var page: AloudPage? = null

    var state by mutableStateOf<AloudState?>(null)
        private set

    /** The language of the text that is being read. */
    var language by mutableStateOf(Language("en"))
        private set
    private val voices = mutableStateMapOf<Language, Int>()
    var speed by mutableStateOf(settings.aloudSpeed)
        private set
    var packState by mutableStateOf(pack.currentState())
        private set
    private var packJob: Job? = null

    /** Seconds that the phone needed for ten seconds of speech lately, or null while that is not known. */
    var pace by mutableStateOf<Float?>(null)
        private set

    /** Why another voice than the chosen one is reading, or null. */
    var reserve by mutableStateOf<ComputerVoice.Problem?>(null)
        private set

    /** The reader has closed the message about [reserve]; it may come back the next time the player is opened. */
    var isReserveHidden by mutableStateOf(false)
        private set

    fun hideReserve() {
        isReserveHidden = true
    }

    val hasComputer get() = computer?.isKnown == true

    private val reader = ReadAloud(
        scope, maker, PhoneOutput, ::make, onPlace = { page?.show(it) }, more = { page?.next() },
    )

    init {
        scope.launch { reader.state.collect { state = it } }
    }

    suspend fun start(text: AloudText, page: AloudPage) {
        val sample = text.pieces.drop(text.first).take(20).joinToString(" ")
        val found = finder.find(sample, text.language, likely()).language
        stopSample()
        this.page?.hide()
        this.page = page
        language = found
        held = false
        reserve = null
        if (state == null) isReserveHidden = false
        reader.start(text.copy(language = language), speed)
        AloudService.start(context, reader)
    }

    fun toggle() {
        held = false
        reader.toggle()
    }

    fun skip(seconds: Float) = reader.skip(seconds)
    fun goTo(seconds: Float) = reader.goTo(seconds)

    fun readFrom(piece: Int, letter: Int) {
        held = false
        reader.goToWord(piece, letter)
    }

    fun stop() {
        reader.stop()
        page?.hide()
        page = null
        held = false
        cleaning.launch { release() }
    }

    fun chooseSpeed(value: Float) {
        speed = value
        settings.aloudSpeed = value
        reader.changeSpeed(value)
    }

    fun voiceFor(language: Language) = voices[language] ?: settings.aloudVoice(language)

    fun chooseVoice(language: Language, value: Int) {
        voices[language] = value
        settings.setAloudVoice(language, value)
        if (state == null || language != this.language) return
        reserve = null
        reader.voiceChanged()
    }

    /** Whether the voices of the computer answer: Kokoro for English and Supertonic for [SupertonicVoice.LANGUAGES]. */
    var english by mutableStateOf(expected())
        private set
    var world by mutableStateOf(expected())
        private set

    private fun expected() = if (computer?.isKnown == true) Distant.READY else Distant.NO_COMPUTER

    fun checkComputer() {
        english = expected()
        world = expected()
        scope.launch { english = check(computer) }
        scope.launch { world = check(worldComputer) }
    }

    private suspend fun check(voice: ComputerVoice?) = when {
        voice?.isKnown != true -> Distant.NO_COMPUTER
        voice.check() -> Distant.READY
        voice.problem == ComputerVoice.Problem.NO_VOICE -> Distant.NOT_INSTALLED
        else -> Distant.OFF
    }

    /** The voice whose sample is being made. */
    var listening by mutableStateOf<Pair<Language, Int>?>(null)
        private set
    private var sampleJob: Job? = null
    private val recordings = SamplePlayer(context)
    private val player = SpeechPlayer()

    /** Lets the reader hear [voice], a number like that of [voiceFor]. No other voice takes its place. */
    fun listen(language: Language, voice: Int, onFailure: () -> Unit) {
        stopSample()
        reader.pause()
        if (voice in Settings.ON_COMPUTER until Settings.OWN) return recordings.play(Speaker.entries[voice - Settings.ON_COMPUTER])
        val asked = language to voice
        listening = asked
        sampleJob = scope.launch {
            try {
                val sound = withContext(maker) { orNull { sampleOf(language, voice) } }
                if (sound == null) onFailure()
                else player.play(Speech(FloatArray(sound.samples.size) { sound.samples[it] / 32767f }, sound.rate))
            } finally {
                if (listening == asked) listening = null
            }
            delay(REST_MS)
            // The voices take a lot of memory.
            if (state == null) withContext(maker) { release() }
        }
    }

    fun stopSample() {
        sampleJob?.cancel()
        listening = null
        recordings.stop()
        player.stop()
    }

    private suspend fun sampleOf(language: Language, voice: Int): Sound? {
        val text = SamplePhrases.of(language)
        return when {
            voice < 0 -> phone.make(text, language, 0)
            voice >= Settings.OWN -> makeOwn(text, language, voice - Settings.OWN)
            else -> (if (hasComputer) worldComputer?.speak(text, voice, language = language.code)?.let { Sound(it.samples, it.rate, emptyList()) } else null)
                ?: if (pack.isReady) makeNatural(text, language, voice) else null
        }
    }

    /** Adds a voice for this language from files and chooses it. */
    fun addOwn(files: List<Uri>, language: Language) {
        scope.launch { own.add(files, language)?.let { chooseVoice(language, Settings.OWN + it.id) } }
    }

    fun removeOwn(voice: OwnVoice) {
        stopSample()
        val wasChosen = voiceFor(voice.language) == Settings.OWN + voice.id
        scope.launch {
            withContext(maker) { closeOwn() }
            own.remove(voice)
            if (wasChosen) {
                settings.forgetAloudVoice(voice.language)
                chooseVoice(voice.language, settings.aloudVoice(voice.language))
            }
        }
    }

    private var held = false

    /** The reader looks at a translation, so the reading waits until that is closed. */
    fun hold(on: Boolean) {
        if (on && state?.isPlaying == true) {
            held = true
            reader.pause()
        } else if (!on && held) {
            held = false
            reader.play()
        }
    }

    /** The download goes on without the app, but someone has to unpack it. */
    fun continueLoading() {
        if (pack.isLoading) install()
    }

    fun install() {
        if (packJob?.isActive == true) return
        packJob = scope.launch {
            pack.install().collect { packState = it }
            // What was read by the phone goes on with the new voice.
            if (packState == PackState.Ready && state != null && voiceFor(language) >= 0) reader.voiceChanged()
        }
    }

    fun removePack() {
        val job = packJob
        packJob = null
        scope.launch {
            job?.cancelAndJoin()
            withContext(maker) {
                release()
                pack.remove()
            }
            packState = pack.currentState()
            pace = null
            reader.voiceChanged()
        }
    }

    /** On the thread of [maker]. */
    private suspend fun make(text: String, textLanguage: Language?): Sound? = orNull {
        val language = finder.find(text, textLanguage, likely(), around = listOf(language)).language
        var chosen = settings.aloudVoice(language)
        if (chosen >= Settings.OWN) {
            orNull { makeOwn(text, language, chosen - Settings.OWN) }?.let { return@orNull it }
            chosen = if (language.code in SupertonicVoice.LANGUAGES) SupertonicVoice.voicesFor(language).first() else -1
        }
        if (chosen >= Settings.ON_COMPUTER) {
            readByComputer(computer, text, Speaker.entries[chosen - Settings.ON_COMPUTER].id, null)?.let { return@orNull it }
            chosen = SupertonicVoice.voicesFor(language).first()
        } else if (chosen >= 0 && hasComputer && language.code in SupertonicVoice.LANGUAGES) {
            // The same voice, only quicker, so the phone goes on with it when the computer is off.
            readByComputer(worldComputer, text, chosen, language.code)?.let { return@orNull it }
        }
        (if (chosen >= 0 && pack.isReady) makeNatural(text, language, chosen) else null) ?: phone.make(text, language, 0)
    }

    private inline fun orNull(make: () -> Sound?): Sound? = try {
        make()
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        failed(e)
    } catch (e: LinkageError) {
        failed(e)
    }

    private suspend fun readByComputer(computer: ComputerVoice?, text: String, speaker: Int, language: String?): Sound? {
        val found = computer?.speak(text, speaker, language = language)
        val problem = if (found == null) computer?.problem else null
        withContext(Dispatchers.Main) { reserve = problem }
        return found?.let { Sound(it.samples, it.rate, guessMarks(text, it.samples.size)) }
    }

    private suspend fun makeNatural(text: String, language: Language, voice: Int): Sound? {
        val engine = natural ?: SupertonicVoice(pack.folder, THREADS).also { natural = it }
        val before = SystemClock.elapsedRealtime()
        val sound = engine.make(text, language, voice) ?: return null
        val now = (SystemClock.elapsedRealtime() - before) / 100f / sound.seconds
        withContext(Dispatchers.Main) { pace = pace?.let { it + (now - it) * 0.3f } ?: now }
        return sound
    }

    private fun makeOwn(text: String, language: Language, id: Int): Sound? {
        if (own.all.none { it.id == id }) return null
        val engine = ownEngine?.takeIf { it.first == id }?.second ?: run {
            closeOwn()
            OwnAloudVoice(own.folderOf(id), THREADS).also { ownEngine = id to it }
        }
        return engine.speak(text, language)
    }

    private fun closeOwn() {
        ownEngine?.second?.close()
        ownEngine = null
    }

    private fun failed(e: Throwable): Sound? {
        Log.w("AloudModel", e)
        return null
    }

    private fun release() {
        natural?.close()
        natural = null
        closeOwn()
        phone.close()
    }

    fun close() {
        stopSample()
        stop()
    }

    private companion object {
        const val THREADS = 4
        const val REST_MS = 60_000L
    }
}
