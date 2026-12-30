package app.learnbrowser.aloud

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.ai.ComputerVoice
import app.learnbrowser.data.Language
import app.learnbrowser.data.PackState
import app.learnbrowser.data.Settings
import app.learnbrowser.data.Speaker
import app.learnbrowser.data.VoicePack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The page that is being read aloud. */
interface AloudPage {
    fun show(place: AloudPlace)
    fun hide()

    /** The text after this one, or null. */
    suspend fun next(): AloudText?
}

/** Connects the reading with the page, the voices, the settings and the notification. */
@OptIn(ExperimentalCoroutinesApi::class)
class AloudModel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val pack: VoicePack,
    private val computer: ComputerVoice?,
    private val likely: () -> List<Language>,
) {
    private val maker = Dispatchers.Default.limitedParallelism(1)
    /** Outlives the screen for a moment, to give the memory of the voice back. */
    private val cleaning = CoroutineScope(SupervisorJob() + maker)
    private var natural: SupertonicVoice? = null
    private val phone = PhoneAloudVoice(context)
    private var page: AloudPage? = null

    var state by mutableStateOf<AloudState?>(null)
        private set

    /** The language of the text that is being read. */
    var language by mutableStateOf(Language("en"))
        private set
    var voice by mutableStateOf(0)
        private set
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
    val hasComputer get() = computer?.isKnown == true

    private val reader = ReadAloud(
        scope, maker, PhoneOutput, ::make, onPlace = { page?.show(it) }, more = { page?.next() },
    )

    init {
        scope.launch { reader.state.collect { state = it } }
    }

    fun start(text: AloudText, page: AloudPage) {
        this.page?.hide()
        this.page = page
        val sample = text.pieces.drop(text.first).take(20).joinToString(" ")
        language = languageOf(sample, text.language, likely())
        voice = settings.aloudVoice(language)
        held = false
        reserve = null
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

    fun chooseVoice(value: Int) {
        voice = value
        settings.setAloudVoice(language, value)
        reserve = null
        reader.voiceChanged()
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
            if (packState == PackState.Ready && state != null && voice >= 0) reader.voiceChanged()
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
    private suspend fun make(text: String, textLanguage: Language?): Sound? = try {
        val language = languageOf(text, textLanguage, likely())
        var chosen = settings.aloudVoice(language)
        if (chosen >= Settings.ON_COMPUTER) {
            readByComputer(text, chosen - Settings.ON_COMPUTER)?.let { return it }
            chosen = SupertonicVoice.voicesFor(language).first()
        }
        (if (chosen >= 0 && pack.isReady) makeNatural(text, language, chosen) else null) ?: phone.make(text, language, 0)
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        failed(e)
    } catch (e: LinkageError) {
        failed(e)
    }

    private suspend fun readByComputer(text: String, speaker: Int): Sound? {
        val found = computer?.speak(text, Speaker.entries[speaker].id)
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

    private fun failed(e: Throwable): Sound? {
        Log.w("AloudModel", e)
        return null
    }

    private fun release() {
        natural?.close()
        natural = null
        phone.close()
    }

    fun close() = stop()

    private companion object {
        const val THREADS = 4
    }
}
