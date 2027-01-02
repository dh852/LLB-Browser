package app.learnbrowser

import android.app.Application
import android.graphics.RectF
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.learnbrowser.adblock.AdBlocker
import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.AiService
import app.learnbrowser.ai.ChatMessage
import app.learnbrowser.ai.Computer
import app.learnbrowser.ai.ComputerAiService
import app.learnbrowser.ai.ComputerVoice
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.ai.Presence
import app.learnbrowser.ai.PageContext
import app.learnbrowser.ai.WordKind
import app.learnbrowser.ai.WordMeaning
import app.learnbrowser.aloud.AloudModel
import app.learnbrowser.books.Book
import app.learnbrowser.books.BookException
import app.learnbrowser.books.BookPages
import app.learnbrowser.books.BookStore
import app.learnbrowser.data.Ear
import app.learnbrowser.data.FileOffer
import app.learnbrowser.data.Grade
import app.learnbrowser.data.KokoroSpeaking
import app.learnbrowser.data.Language
import app.learnbrowser.data.MlKitTranslator
import app.learnbrowser.data.NaturalVoice
import app.learnbrowser.data.PackState
import app.learnbrowser.data.PhoneEar
import app.learnbrowser.data.PhoneVoice
import app.learnbrowser.data.QuickTranslator
import app.learnbrowser.data.Recall
import app.learnbrowser.data.SamplePlayer
import app.learnbrowser.data.SavedWord
import app.learnbrowser.data.LanguageFinder
import app.learnbrowser.data.Settings
import app.learnbrowser.data.Sites
import app.learnbrowser.data.Suggestions
import app.learnbrowser.data.Speaker
import app.learnbrowser.data.Voice
import app.learnbrowser.data.VoicePack
import app.learnbrowser.data.WordStatus
import app.learnbrowser.data.WordStore
import app.learnbrowser.web.LearningWord
import app.learnbrowser.web.PageText
import app.learnbrowser.web.PagePlayer
import app.learnbrowser.web.PageTranslation
import app.learnbrowser.web.SavedTab
import app.learnbrowser.web.TranslatedPage
import java.io.IOException
import java.time.LocalDate
import app.learnbrowser.files.FilesModel
import app.learnbrowser.files.Folder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen {
    ONBOARDING, BROWSER, WORDS, REVIEW, BOOKS, DOWNLOADS, HISTORY,
    SETTINGS, SETTINGS_LANGUAGES, SETTINGS_AI, SETTINGS_VOICE, SETTINGS_PRIVACY, SETTINGS_ADS, SETTINGS_PLAYER, GUIDE,
}

enum class ComputerSearch { IDLE, RUNNING, NOT_FOUND, NO_MODELS, NO_WIFI, INTERNET_ADDRESS }

data class WordPopup(
    /** The word as it stands in the text. */
    val word: String,
    val sentence: String,
    val rect: RectF,
    val title: String = word,
    val translation: String? = null,
    val failed: Boolean = false,
    /** Translated by the phone without looking at the sentence, and nothing better is coming. */
    val rough: Boolean = false,
    /** The computer is still looking for the exact meaning in this sentence. */
    val refining: Boolean = false,
    val status: WordStatus? = null,
) {
    /** A longer text is only read: it is no use in the list of words. */
    val isShort get() = word.length <= SHORT

    companion object {
        const val SHORT = 60
    }
}

private val ONE_WORD = Regex("[\\p{L}\\p{M}\\p{N}'’-]{1,30}")

/** A round of cards. [left] starts with the card on the screen; forgotten words come back at its end. */
data class Review(val left: List<SavedWord>, val total: Int, val isOpen: Boolean = false) {
    val card: SavedWord? get() = left.firstOrNull()
}

data class Answer(val text: String = "", val running: Boolean = true, val error: AiException.Reason? = null)

/** What the microphone shows. */
enum class Trying { NOTHING, LISTENING, CHECKING, GOOD, FAIR, POOR, SILENCE, BROKEN, FORBIDDEN }

/** [talk] is the finished explanation and the questions about it; [answer] is being written or has failed. */
data class Explanation(
    val phrase: String,
    val sentence: String,
    val page: PageContext,
    val talk: List<ChatMessage> = emptyList(),
    val answer: Answer? = null,
    val kind: WordKind? = null,
) {
    /** A whole sentence has no part of speech. */
    val isShort get() = phrase.split(' ', '\n').size <= SHORT

    companion object {
        const val SHORT = 4
    }
}

class BrowserViewModel(
    application: Application,
    private val settings: Settings,
    private val words: WordStore,
    private val translator: QuickTranslator,
    private val ai: AiService,
    private val computers: ComputerAiService?,
    private val voice: Voice = PhoneVoice(application),
    private val voicePack: VoicePack = VoicePack(application),
    private val aloudPack: VoicePack = VoicePack(application, VoicePack.ALOUD),
    private val computerVoice: ComputerVoice? = null,
    private val worldVoice: ComputerVoice? = null,
    private val ear: Ear? = null,
    /** Its own one: a page in a third language must not take the packs away from the words. */
    private val pageTranslator: QuickTranslator = translator,
    val bookPages: BookPages = BookPages(application, BookStore(application)),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> Long = { LocalDate.now().toEpochDay() },
) : AndroidViewModel(application) {
    @Suppress("unused") // Used by the framework.
    constructor(application: Application) : this(application, Settings(application))

    private constructor(application: Application, settings: Settings) : this(
        application, settings,
        ComputerAiService(
            settings::computer, onMoved = { settings.computer = it },
            away = settings::away, onAway = { settings.away = it }, phoneId = settings::phoneId,
        ),
        VoicePack(application), ComputerVoice(settings::computer, settings::away, settings::phoneId),
    )

    private constructor(
        application: Application, settings: Settings, computers: ComputerAiService, pack: VoicePack, computerVoice: ComputerVoice,
    ) : this(
        application, settings, WordStore(application), MlKitTranslator(), ai = computers, computers = computers,
        voice = NaturalVoice(application, settings, pack, computerVoice), voicePack = pack, computerVoice = computerVoice,
        worldVoice = ComputerVoice(settings::computer, settings::away, settings::phoneId, path = ComputerVoice.WORLD),
        ear = PhoneEar(application),
        pageTranslator = MlKitTranslator(),
    )

    var screen by mutableStateOf(if (settings.target == null) Screen.ONBOARDING else Screen.BROWSER)
    var languages by mutableStateOf(settings.target?.let { LanguagePair(it, settings.native) })
        private set
    var popup by mutableStateOf<WordPopup?>(null)
        private set
    var explanation by mutableStateOf<Explanation?>(null)
        private set
    var chatOpen by mutableStateOf(false)
    val chat = mutableStateListOf<ChatMessage>()

    /** The answer being written; it joins [chat] when it is complete. */
    var chatAnswer by mutableStateOf<Answer?>(null)
        private set
    var savedWords by mutableStateOf(emptyList<SavedWord>())
        private set

    /** The words to mark on pages, in all their forms. */
    var learningWords by mutableStateOf(findLearningWords())
        private set

    var review by mutableStateOf<Review?>(null)
        private set

    private var reviewFromWords = false

    /** The file that the page offers, until the reader decides. */
    var fileOffer by mutableStateOf<FileOffer?>(null)
        private set
    var speaker by mutableStateOf(settings.speaker)
        private set
    var packState by mutableStateOf(voicePack.currentState())
        private set
    private var packJob: Job? = null

    /** How many words wait to be repeated today. */
    var dueCount by mutableIntStateOf(countDue())
        private set

    var books by mutableStateOf(emptyList<Book>())
        private set
    var addingBook by mutableStateOf(false)
        private set
    var bookProblem by mutableStateOf<BookException.Reason?>(null)
        private set

    /** Address of the book that the browser has to show next. */
    var bookToShow by mutableStateOf<String?>(null)

    /** The word in the pop-up. It outlives the pop-up when the word was saved before its translation came. */
    private class Lookup(var card: WordPopup, var savedAs: String?, var isNew: Boolean = false, var exact: WordMeaning? = null) {
        /** The list of words keeps the dictionary form, so its translation is in that form too. */
        val translation get() = exact?.dictionaryTranslation ?: card.translation
    }

    /** Reads pages and books aloud. */
    private val languageFinder = LanguageFinder()
    val aloud = AloudModel(application, viewModelScope, settings, aloudPack, computerVoice, worldVoice, finder = languageFinder) { listOfNotNull(languages?.target, languages?.native) }

    val pictures = PicturesModel(application, viewModelScope, io, onOffer = ::offerFile, onSee = { files.see(it) })
    val player = PlayerModel(
        application, viewModelScope, io, settings, pageTranslator, languageFinder, { languages }, { learningWords }, onWord = ::openPopup, onClose = ::closePopup,
    )
    val files: FilesModel = FilesModel(application, viewModelScope, io, onBook = ::addBook) { entry, others ->
        when {
            entry.isPicture -> pictures.open(entry, others)
            player.isOn && PagePlayer.isSupported -> player.show(entry, others)
            else -> return@FilesModel false
        }
        true
    }
    val sites = Sites(application, settings, viewModelScope, io)
    val suggestions = Suggestions(settings, sites, io)

    /** Reads the rules on the threads of the pages too. */
    val ads = AdBlocker(application, viewModelScope, io) { host, what -> sites.rules.any { it.host == host && it.access == what && it.isAllowed } }

    /** An address that a section of the menu wants to show in the open tab. */
    var pageToShow by mutableStateOf<String?>(null)

    /** The translation of the page in this tab into the native language, or null before the languages are chosen. */
    fun translationOf(page: TranslatedPage, onProblem: (PageTranslation.Problem) -> Unit) = languages?.let { pair ->
        PageTranslation(viewModelScope, page, pageTranslator, { listOf(pair.target, pair.native) }, pair.native, languageFinder, onProblem)
    }

    private var lookup: Lookup? = null
    private var wordJob: Job? = null
    private var explainJob: Job? = null
    private var chatJob: Job? = null

    init {
        // The download goes on without the app, but someone has to unpack it.
        if (voicePack.isLoading) installVoice()
        aloud.continueLoading()
        if (savedTabs.getOrNull(savedCurrentTab)?.translates == true) warmUpVoice()
    }

    /** Starting the voice takes seconds, so it happens before the first word is looked up. */
    private fun warmUpVoice() {
        languages?.let { voice.warmUp(it.target) }
    }

    val systemLanguage: Language get() = settings.native
    var computer by mutableStateOf(settings.computer)
        private set
    /** The computer can also be asked away from home. */
    var worksAway by mutableStateOf(settings.away != null)
        private set
    var search by mutableStateOf(ComputerSearch.IDLE)
        private set

    /** Models on the computer, for the choice in the settings. */
    var models by mutableStateOf(emptyList<String>())
        private set
    /** Whether the computer answers now. Null until it is known. */
    var presence by mutableStateOf<Presence?>(null)
        private set

    /** Runs while the settings show the computer, which may be switched off or on meanwhile. */
    suspend fun watchComputer() {
        var isFirst = true
        while (true) {
            val asked = computer ?: return
            val (now, found) = computers?.presence(search = isFirst) ?: return
            if (computer?.address == asked.address) {
                computer = settings.computer
                presence = now
                if (found.isNotEmpty()) models = found
                if (now == Presence.HOME && isFirst) pair(settings.computer?.address ?: asked.address)
            }
            isFirst = false
            delay(5000)
        }
    }

    /** The app was started anew, and not brought back by the phone after it had closed it to free memory. */
    var startsAtHome = false
    val savedTabs: List<SavedTab> get() = settings.tabs
    val savedCurrentTab: Int get() = settings.currentTab

    fun chooseLanguages(target: Language, native: Language) {
        settings.target = target
        settings.native = native
        val pair = LanguagePair(target, native)
        languages = pair
        wordsChanged()
        // Fetch the packs early so that the first tap is instant. A failure shows up on that tap.
        viewModelScope.launch { ignoringFailure { translator.prepare(pair) } }
    }

    fun findComputer() = lookForComputer { find() }

    fun connectTo(input: String) {
        // The computer shows this address too, but without the key, which only the home network gives, it is useless.
        if (ComputerAiService.isInternetAddress(input)) {
            search = ComputerSearch.INTERNET_ADDRESS
            return
        }
        lookForComputer { ComputerAiService.normalizeAddress(input)?.let { address -> models(address)?.let { address to it } } }
    }

    private fun lookForComputer(look: suspend ComputerAiService.() -> Pair<String, List<String>>?) {
        if (search == ComputerSearch.RUNNING) return
        search = ComputerSearch.RUNNING
        viewModelScope.launch {
            val found = computers?.look()
            models = found?.second.orEmpty()
            search = when {
                found == null -> if (computers?.isInWifi() == false) ComputerSearch.NO_WIFI else ComputerSearch.NOT_FOUND
                models.isEmpty() -> ComputerSearch.NO_MODELS
                else -> ComputerSearch.IDLE
            }
            if (found != null && models.isNotEmpty()) {
                presence = Presence.HOME
                use(Computer(found.first, computer?.model?.takeIf { it in models } ?: models.first()))
                pair(found.first)
            }
        }
    }

    fun openPage(url: String) {
        pageToShow = url
        screen = Screen.BROWSER
    }

    fun openHistory() {
        screen = Screen.HISTORY
    }

    /** The address of the computer may have changed since the settings were last open, so what they show is refreshed. */
    fun openSettings(part: Screen = Screen.SETTINGS) {
        // What was true a minute ago may not be true any more.
        if (screen !in PARTS && screen != Screen.SETTINGS) presence = null
        screen = part
        computer = settings.computer
        search = ComputerSearch.IDLE
        worksAway = settings.away != null
    }

    /** How to connect the computer. */
    fun openGuide() {
        screen = Screen.GUIDE
    }

    private suspend fun pair(address: String) {
        computers?.pair(address)
        worksAway = settings.away != null
    }

    fun chooseModel(name: String) {
        computer?.let { use(it.copy(model = name)) }
    }

    fun forgetComputer() {
        use(null)
        presence = null
        settings.away = null
        worksAway = false
    }

    private fun use(value: Computer?) {
        settings.computer = value
        computer = value
    }

    /** Several taps in a row found no word: the reader is probably trying to press something on the page. */
    var showsModeHint by mutableStateOf(false)
        private set
    private var missedTaps = 0

    fun countTap(foundWord: Boolean) {
        missedTaps = if (foundWord) 0 else missedTaps + 1
        showsModeHint = missedTaps > MISSED_TAPS
    }

    fun closeModeHint() = countTap(foundWord = true)

    /** The mode of the tab on the screen was switched. */
    fun translateModeChanged(isOn: Boolean) {
        closeModeHint()
        if (isOn) warmUpVoice()
        closePopup()
    }

    fun saveTabs(tabs: List<SavedTab>, current: Int) = settings.saveTabs(tabs, current)

    /** With [page] the text was selected by hand, so it can be a phrase or several sentences. */
    fun openPopup(found: PageText, page: PageContext? = null) {
        val pair = languages ?: return
        closePopup()
        // Another form of a word that is being learned is the same word.
        val saved = words.find(found.saved ?: found.text, pair.target)
        val word = Lookup(
            WordPopup(found.text, found.sentence, found.rect, status = saved?.status, refining = computer != null), saved?.word,
        )
        lookup = word
        popup = word.card
        val isPhrase = page != null && !ONE_WORD.matches(found.text)
        when {
            // A tapped word is heard at once; the button is for hearing it again.
            page == null -> voice.say(found.text, pair.target, isAsked = false)
            !isPhrase || found.text.length <= WordPopup.SHORT -> voice.prepare(found.text, pair.target)
        }
        wordJob = viewModelScope.launch {
            // The offline translation appears at once; AI then replaces it with the exact meaning.
            launch {
                val quick = ignoringFailure { translator.translate(found.text, pair) }
                word.change(pair.target) {
                    if (it.translation != null) it else it.copy(
                        translation = quick, failed = quick == null && !it.refining, rough = !it.refining,
                    )
                }
            }
            if (computer != null && page != null && isPhrase) {
                val exact = ignoringFailure { ai.translatePhrase(found.text, found.sentence, page, pair) }
                word.change(pair.target) {
                    if (exact != null) it.copy(translation = exact, failed = false, refining = false)
                    else it.copy(failed = it.translation == null, rough = true, refining = false)
                }
            } else if (computer != null) {
                val exact = ignoringFailure { ai.translateWord(found.text, found.sentence, found.at, pair) }
                word.exact = exact
                if (exact != null && exact.inText != found.text) voice.prepare(exact.inText, pair.target)
                word.change(pair.target) {
                    if (exact != null) {
                        it.copy(title = exact.inText, translation = exact.translation, failed = false, refining = false)
                    } else {
                        it.copy(failed = it.translation == null, rough = true, refining = false)
                    }
                }
            }
        }
    }

    /** Shows the change if this word is still in the pop-up, and passes it on to the list if the word was just added. */
    private fun Lookup.change(language: Language, change: (WordPopup) -> WordPopup) {
        card = change(card)
        if (lookup === this) {
            // The word has grown into a phrase, so what was said is not what stands there now.
            if (popup?.title != card.title) stopTrying()
            popup = card
        }
        val name = savedAs
        val translation = this.translation
        if (isNew && name != null && translation != null) {
            words.describe(name, language, translation, exact?.dictionaryForm)
            wordsChanged()
        }
    }

    fun closePopup() {
        // A word that was just saved still waits for its translation.
        if (lookup?.isNew != true) wordJob?.cancel()
        wordJob = null
        // A word that comes late would be heard over the page or the next word.
        if (lookup != null) {
            voice.forget()
            stopTrying()
            ear?.rest()
        }
        lookup = null
        popup = null
    }

    /** Marks the word, or removes the mark when it is already set. */
    fun mark(status: WordStatus) {
        val word = lookup ?: return
        val target = languages?.target ?: return
        val name = word.savedAs
        if (name != null && word.card.status == status) {
            words.remove(name, target)
            word.savedAs = null
            word.isNew = false
        } else if (name != null) {
            words.update(name, target, status = status)
        } else {
            val card = word.card
            words.save(SavedWord(card.word, target, word.translation.orEmpty(), card.sentence, status, word.exact?.dictionaryForm))
            word.savedAs = card.word
            word.isNew = true
        }
        word.card = word.card.copy(status = status.takeIf { word.savedAs != null })
        popup = word.card
        wordsChanged()
    }

    private fun findLearningWords(): List<LearningWord> = languages?.let { words.all(it.target) }.orEmpty()
        .filter { it.status == WordStatus.LEARNING }.map { LearningWord(it.word, it.base) }

    private fun countDue() = languages?.let { words.due(it.target, today()).size } ?: 0

    private fun wordsChanged() {
        learningWords = findLearningWords()
        dueCount = countDue()
    }

    /** The day may have changed since the last time. */
    fun refreshDue() {
        dueCount = countDue()
    }

    fun openWords() {
        savedWords = languages?.let { words.all(it.target) }.orEmpty()
        refreshDue()
        screen = Screen.WORDS
    }

    fun forget(word: SavedWord) {
        words.remove(word.word, word.language)
        savedWords = savedWords - word
        wordsChanged()
    }

    fun offerFile(offer: FileOffer) {
        fileOffer = offer
    }

    /** [folder] is null when the file is not wanted. */
    fun decideOnFile(folder: Folder?, name: String) {
        val offer = fileOffer ?: return
        fileOffer = null
        if (folder != null && offer.canBeSaved) files.save(offer.copy(name = name), folder)
    }

    fun openDownloads(folder: Folder = Folder.MAIN) {
        files.open(folder)
        screen = Screen.DOWNLOADS
    }

    private val samples = SamplePlayer(application)

    /** Null is the voice of the phone. */
    fun chooseSpeaker(value: Speaker?) {
        settings.speaker = value
        speaker = value
        listenTo(value)
    }

    /** Speakers are heard from their samples, so this works before the download too. */
    fun listenTo(value: Speaker?) {
        if (value != null) {
            samples.play(value)
        } else {
            samples.stop()
            voice.sayByPhone(VOICE_SAMPLE, Language("en"))
        }
    }

    fun installVoice() {
        if (packJob?.isActive == true) return
        packJob = viewModelScope.launch {
            voicePack.install().collect { packState = it }
            if (packState == PackState.Ready && speaker == null) {
                settings.speaker = Speaker.HEART
                speaker = Speaker.HEART
            }
        }
    }

    /** Stops the download or deletes the voice from the phone. */
    fun removeVoice() {
        val job = packJob
        packJob = null
        settings.speaker = null
        speaker = null
        viewModelScope.launch {
            job?.cancelAndJoin()
            withContext(io) { voicePack.remove() }
            packState = voicePack.currentState()
        }
    }

    /** The text whose sound is being made after a press. */
    val making: String? get() = voice.making

    fun say(text: String) {
        // The microphone would hear it.
        if (trying == Trying.LISTENING) stopTrying()
        languages?.let { voice.say(text, it.target) }
    }

    fun startReview() {
        val target = languages?.target ?: return
        stopTrying()
        val round = words.due(target, today()).take(ROUND).shuffled()
        review = Review(round, round.size)
        reviewFromWords = screen == Screen.WORDS
        screen = Screen.REVIEW
    }

    /** A link from another app has come, whatever section is open. */
    fun showPage() {
        if (screen == Screen.REVIEW) leaveSection()
        player.shown = null
        if (screen != Screen.ONBOARDING) screen = Screen.BROWSER
    }

    /** One step back from a section of the menu. */
    fun leaveSection() {
        if (screen == Screen.REVIEW) {
            stopTrying()
            ear?.rest()
        }
        when {
            screen == Screen.REVIEW && reviewFromWords -> openWords()
            screen == Screen.GUIDE -> screen = Screen.SETTINGS_AI
            screen in PARTS -> screen = Screen.SETTINGS
            screen == Screen.DOWNLOADS && files.back() -> Unit
            else -> screen = Screen.BROWSER
        }
    }

    fun openCard() {
        review = review?.copy(isOpen = true)
    }

    fun answerCard(recall: Recall) {
        val round = review ?: return
        val card = round.card ?: return
        stopTrying()
        val progress = card.progress.after(recall, today())
        words.update(card.word, card.language, progress = progress)
        val rest = round.left.drop(1)
        review = round.copy(
            left = if (recall == Recall.AGAIN) rest + card.copy(progress = progress) else rest, isOpen = false,
        )
        refreshDue()
    }

    fun openBooks() {
        bookProblem = null
        screen = Screen.BOOKS
        loadBooks()
    }

    private fun loadBooks() {
        viewModelScope.launch { books = withContext(io) { bookPages.store.all() } }
    }

    /** Adds the book the user picked, or that another app passed on, and opens it. */
    fun addBook(uri: Uri) {
        if (addingBook) return
        addingBook = true
        bookProblem = null
        if (screen != Screen.ONBOARDING) screen = Screen.BOOKS
        viewModelScope.launch {
            try {
                show(withContext(io) { readBook(uri) })
            } catch (e: BookException) {
                bookProblem = e.reason
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                bookProblem = BookException.Reason.BROKEN
            } finally {
                addingBook = false
                loadBooks()
            }
        }
    }

    private fun readBook(uri: Uri): Book {
        val files = getApplication<Application>().contentResolver
        val name = runCatching {
            files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return files.openInputStream(uri)?.use { bookPages.store.add(it, name.orEmpty()) }
            ?: throw BookException(BookException.Reason.BROKEN)
    }

    fun show(book: Book) {
        bookToShow = bookPages.urlOf(book)
        if (screen != Screen.ONBOARDING) screen = Screen.BROWSER
    }

    fun removeBook(book: Book) {
        bookPages.store.remove(book.id)
        books = books - book
    }

    /** How the reader said the phrase of the explanation or the word in the pop-up. */
    var trying by mutableStateOf(Trying.NOTHING)
        private set
    private var tryJob: Job? = null
    private var isSaidEnough = false
    fun canTry(phrase: String) = phrase.split(' ', '\n').size <= Explanation.SHORT && languages?.let { ear?.canCheck(phrase, it.target) } == true

    /** Starts to listen; the second press ends it before the silence does. */
    fun trySaying(mayListen: Boolean) {
        val ear = ear ?: return
        val phrase = (if (screen == Screen.REVIEW) review?.card?.title else explanation?.phrase ?: popup?.title) ?: return
        if (trying == Trying.LISTENING) { isSaidEnough = true; return }
        if (trying == Trying.CHECKING) return
        if (!mayListen) { trying = Trying.FORBIDDEN; return }
        // The microphone must not hear how the app says the word.
        voice.stop()
        isSaidEnough = false
        trying = Trying.LISTENING
        tryJob = viewModelScope.launch {
            val grade = try {
                ear.check(phrase, { isSaidEnough }) { trying = Trying.CHECKING }
            } catch (_: IOException) {
                trying = Trying.BROKEN
                return@launch
            }
            trying = when (grade) {
                Grade.GOOD -> Trying.GOOD
                Grade.FAIR -> Trying.FAIR
                Grade.POOR -> Trying.POOR
                null -> Trying.SILENCE
            }
        }
    }

    private fun stopTrying() {
        tryJob?.cancel()
        trying = Trying.NOTHING
    }

    fun explain(phrase: String, sentence: String, page: PageContext) {
        closePopup()
        stopTrying()
        explanation = Explanation(phrase, sentence, page).also {
            if (it.isShort) languages?.let { pair -> voice.prepare(phrase, pair.target) }
        }
        continueExplanation()
    }

    fun askAboutExplanation(question: String) {
        explanation = explanation?.let { it.copy(talk = it.talk + ChatMessage(fromUser = true, text = question.trim())) }
        continueExplanation()
    }

    /** Also asks again after an error. */
    fun continueExplanation() {
        val pair = languages ?: return
        var asked = explanation ?: return
        explainJob?.cancel()
        explainJob = viewModelScope.launch {
            // Asked first and separately: it takes a moment, always has the same shape and does not push the text down later.
            if (asked.kind == null && asked.talk.isEmpty() && asked.isShort) {
                explanation = asked.copy(answer = Answer())
                try {
                    asked = asked.copy(kind = ai.wordKind(asked.phrase, asked.sentence, pair))
                } catch (e: AiException) {
                    // The explanation would only wait for the same computer again.
                    if (e.reason != AiException.Reason.OTHER) {
                        explanation = asked.copy(answer = Answer(running = false, error = e.reason))
                        return@launch
                    }
                }
            }
            val answer = collect(ai.explain(asked.phrase, asked.sentence, asked.page, asked.talk, pair)) {
                explanation = asked.copy(answer = it)
            }
            if (answer.error == null) {
                explanation = asked.copy(talk = asked.talk + ChatMessage(fromUser = false, text = answer.text), answer = null)
            }
        }
    }

    fun closeExplanation() {
        explainJob?.cancel()
        stopTrying()
        ear?.rest()
        explanation = null
    }

    fun send(text: String, page: PageContext) {
        chat += ChatMessage(fromUser = true, text = text.trim())
        answerChat(page)
    }

    /** Asks again after an error; the question is still the last message. */
    fun answerChat(page: PageContext) {
        val pair = languages ?: return
        if (chat.lastOrNull()?.fromUser != true) return
        chatJob?.cancel()
        chatAnswer = Answer()
        chatJob = viewModelScope.launch {
            val answer = collect(ai.chat(chat.toList(), page, pair)) { chatAnswer = it }
            if (answer.error == null) {
                chat += ChatMessage(fromUser = false, text = answer.text)
                chatAnswer = null
            }
        }
    }

    fun clearChat() {
        chatJob?.cancel()
        chat.clear()
        chatAnswer = null
    }

    private suspend fun collect(pieces: Flow<String>, show: (Answer) -> Unit): Answer {
        var answer = Answer()
        show(answer)
        answer = try {
            pieces.collect {
                answer = answer.copy(text = answer.text + it)
                show(answer)
            }
            if (answer.text.isBlank()) throw AiException(AiException.Reason.OTHER)
            answer.copy(running = false)
        } catch (e: AiException) {
            answer.copy(running = false, error = e.reason)
        }
        show(answer)
        return answer
    }

    private suspend fun <T> ignoringFailure(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    override fun onCleared() {
        samples.stop()
        aloud.close()
        voice.close()
        words.close()
    }

    private companion object {
        val PARTS = setOf(Screen.SETTINGS_LANGUAGES, Screen.SETTINGS_AI, Screen.SETTINGS_VOICE, Screen.SETTINGS_PRIVACY, Screen.SETTINGS_ADS, Screen.SETTINGS_PLAYER)
        /** Words in one round of cards; more than this is tiring. */
        const val ROUND = 30
        private const val MISSED_TAPS = 3
        const val VOICE_SAMPLE = "Hello. This is how I read words."
    }
}
