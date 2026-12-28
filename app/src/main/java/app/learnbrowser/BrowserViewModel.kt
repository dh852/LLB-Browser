package app.learnbrowser

import android.app.Application
import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.AiService
import app.learnbrowser.ai.ChatMessage
import app.learnbrowser.ai.Computer
import app.learnbrowser.ai.ComputerAiService
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.ai.PageContext
import app.learnbrowser.data.Language
import app.learnbrowser.data.MlKitTranslator
import app.learnbrowser.data.QuickTranslator
import app.learnbrowser.data.SavedWord
import app.learnbrowser.data.Settings
import app.learnbrowser.data.WordStatus
import app.learnbrowser.data.WordStore
import app.learnbrowser.web.PageText
import app.learnbrowser.web.SavedTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

enum class Screen { ONBOARDING, BROWSER, SETTINGS, WORDS }

enum class ComputerSearch { IDLE, RUNNING, NOT_FOUND, NO_MODELS }

data class WordPopup(
    /** The word as it stands in the text; saved words are looked up by it. */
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
)

data class Answer(val text: String = "", val running: Boolean = true, val error: AiException.Reason? = null)

/** [talk] is the finished explanation and the questions about it; [answer] is being written or has failed. */
data class Explanation(
    val phrase: String,
    val sentence: String,
    val page: PageContext,
    val talk: List<ChatMessage> = emptyList(),
    val answer: Answer? = null,
)

class BrowserViewModel(
    application: Application,
    private val settings: Settings,
    private val words: WordStore,
    private val translator: QuickTranslator,
    private val ai: AiService,
    private val computers: ComputerAiService?,
) : AndroidViewModel(application) {
    @Suppress("unused") // Used by the framework.
    constructor(application: Application) : this(application, Settings(application))

    private constructor(application: Application, settings: Settings) : this(
        application, settings,
        ComputerAiService(settings::computer, onMoved = { settings.computer = it }),
    )

    private constructor(application: Application, settings: Settings, computers: ComputerAiService) : this(
        application, settings, WordStore(application), MlKitTranslator(), ai = computers, computers = computers,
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

    /** The words to mark on pages. */
    var learningWords by mutableStateOf(findLearningWords())
        private set

    private var wordJob: Job? = null
    private var explainJob: Job? = null
    private var chatJob: Job? = null

    val systemLanguage: Language get() = settings.native
    var translateOnTap by mutableStateOf(settings.translateOnTap)
        private set
    var computer by mutableStateOf(settings.computer)
        private set
    var search by mutableStateOf(ComputerSearch.IDLE)
        private set

    /** Models on the computer, for the choice in the settings. */
    var models by mutableStateOf(emptyList<String>())
        private set
    val savedTabs: List<SavedTab> get() = settings.tabs
    val savedCurrentTab: Int get() = settings.currentTab

    fun chooseLanguages(target: Language, native: Language) {
        settings.target = target
        settings.native = native
        val pair = LanguagePair(target, native)
        languages = pair
        learningWords = findLearningWords()
        // Fetch the packs early so that the first tap is instant. A failure shows up on that tap.
        viewModelScope.launch { ignoringFailure { translator.prepare(pair) } }
    }

    fun findComputer() = lookForComputer { find() }

    fun connectTo(input: String) = lookForComputer {
        ComputerAiService.normalizeAddress(input)?.let { address -> models(address)?.let { address to it } }
    }

    private fun lookForComputer(look: suspend ComputerAiService.() -> Pair<String, List<String>>?) {
        if (search == ComputerSearch.RUNNING) return
        search = ComputerSearch.RUNNING
        viewModelScope.launch {
            val found = computers?.look()
            models = found?.second.orEmpty()
            search = when {
                found == null -> ComputerSearch.NOT_FOUND
                models.isEmpty() -> ComputerSearch.NO_MODELS
                else -> ComputerSearch.IDLE
            }
            if (found != null && models.isNotEmpty()) {
                use(Computer(found.first, computer?.model?.takeIf { it in models } ?: models.first()))
            }
        }
    }

    /** Refreshes what the settings show; the address may have changed since they were last open. */
    fun openSettings() {
        screen = Screen.SETTINGS
        computer = settings.computer
        search = ComputerSearch.IDLE
        val address = computer?.address ?: return
        viewModelScope.launch { models = computers?.models(address).orEmpty() }
    }

    fun chooseModel(name: String) {
        computer?.let { use(it.copy(model = name)) }
    }

    fun forgetComputer() = use(null)

    private fun use(value: Computer?) {
        settings.computer = value
        computer = value
    }

    fun toggleTranslateOnTap() {
        translateOnTap = !translateOnTap
        settings.translateOnTap = translateOnTap
        closePopup()
    }

    fun saveTabs(tabs: List<SavedTab>, current: Int) = settings.saveTabs(tabs, current)

    fun openPopup(found: PageText) {
        val pair = languages ?: return
        wordJob?.cancel()
        val saved = words.find(found.text, pair.target)
        popup = WordPopup(found.text, found.sentence, found.rect, status = saved?.status, refining = computer != null)
        wordJob = viewModelScope.launch {
            // The offline translation appears at once; AI then replaces it with the exact meaning.
            launch {
                val quick = ignoringFailure { translator.translate(found.text, pair) }
                popup = popup?.let {
                    if (it.translation != null) it else it.copy(
                        translation = quick, failed = quick == null && computer == null, rough = computer == null,
                    )
                }
            }
            if (computer != null) {
                val exact = ignoringFailure { ai.translateWord(found.text, found.sentence, found.at, pair) }
                popup = popup?.let {
                    if (exact != null) {
                        it.copy(title = exact.dictionaryForm, translation = exact.translation, failed = false, refining = false)
                    } else {
                        it.copy(failed = it.translation == null, rough = true, refining = false)
                    }
                }
            }
        }
    }

    fun closePopup() {
        wordJob?.cancel()
        popup = null
    }

    /** Marks the word, or removes the mark when it is already set. */
    fun mark(status: WordStatus) {
        val word = popup ?: return
        val target = languages?.target ?: return
        if (word.status == status) {
            words.remove(word.word, target)
            popup = word.copy(status = null)
        } else {
            words.save(SavedWord(word.word, target, word.translation.orEmpty(), word.sentence, status))
            popup = word.copy(status = status)
        }
        learningWords = findLearningWords()
    }

    private fun findLearningWords(): List<String> = languages?.let { words.all(it.target) }.orEmpty()
        .filter { it.status == WordStatus.LEARNING }.map { it.word }

    fun loadWords() {
        savedWords = languages?.let { words.all(it.target) }.orEmpty()
    }

    fun forget(word: SavedWord) {
        words.remove(word.word, word.language)
        learningWords = findLearningWords()
        loadWords()
    }

    fun explain(phrase: String, sentence: String, page: PageContext) {
        closePopup()
        explanation = Explanation(phrase, sentence, page)
        continueExplanation()
    }

    fun askAboutExplanation(question: String) {
        explanation = explanation?.let { it.copy(talk = it.talk + ChatMessage(fromUser = true, text = question.trim())) }
        continueExplanation()
    }

    /** Also asks again after an error. */
    fun continueExplanation() {
        val pair = languages ?: return
        val asked = explanation ?: return
        explainJob?.cancel()
        explainJob = viewModelScope.launch {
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

    override fun onCleared() = words.close()
}
