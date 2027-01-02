package app.learnbrowser

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.AiService
import app.learnbrowser.ai.ChatMessage
import app.learnbrowser.ai.Computer
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.ai.PageContext
import app.learnbrowser.ai.WordKind
import app.learnbrowser.ai.WordMeaning
import app.learnbrowser.books.BookException
import app.learnbrowser.data.Language
import app.learnbrowser.data.QuickTranslator
import app.learnbrowser.data.Recall
import app.learnbrowser.data.Settings
import app.learnbrowser.data.Voice
import app.learnbrowser.data.WordStatus
import app.learnbrowser.data.WordStore
import app.learnbrowser.web.LearningWord
import app.learnbrowser.web.PageText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import app.learnbrowser.data.Ear
import app.learnbrowser.data.Grade
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BrowserViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val page = PageContext("Story", "Read text", truncated = false)
    private val word = PageText("Stressed", "I am stressed.", RectF(0.1f, 0.1f, 0.2f, 0.2f))
    private var translates = true
    private var chatFails = false
    private var kindFailure: AiException.Reason? = null

    private val translator = object : QuickTranslator {
        override suspend fun prepare(languages: LanguagePair) = Unit
        override suspend fun translate(text: String, languages: LanguagePair) =
            if (translates) "напряжённый" else error("no pack")
    }
    private val ai = object : AiService {
        override suspend fun translateWord(word: String, sentence: String, at: Int, languages: LanguagePair) =
            WordMeaning("stressed about", "в стрессе", "stressed about sth")

        override suspend fun translatePhrase(phrase: String, sentence: String, page: PageContext, languages: LanguagePair) =
            if (chatFails) throw AiException(AiException.Reason.COMPUTER_OFF) else "фраза со страницы ${page.title}"

        override suspend fun wordKind(phrase: String, sentence: String, languages: LanguagePair): WordKind? {
            kindFailure?.let { throw AiException(it) }
            return WordKind("to $phrase", "глагол")
        }

        override fun explain(
            phrase: String, sentence: String, page: PageContext, talk: List<ChatMessage>, languages: LanguagePair,
        ): Flow<String> =
            if (chatFails) flow { throw AiException(AiException.Reason.COMPUTER_OFF) }
            else flowOf("Это ", "значит ${talk.size}")

        override fun chat(history: List<ChatMessage>, page: PageContext, languages: LanguagePair): Flow<String> =
            if (chatFails) flow { throw AiException(AiException.Reason.COMPUTER_OFF) } else flowOf("Ответ ${history.size}")
    }

    private val said = mutableListOf<String>()
    private val voice = object : Voice {
        override fun say(text: String, language: Language, isAsked: Boolean) { said += "${language.code} $text" + if (isAsked) "" else " (by itself)" }
        override fun stop() { said += "stop" }
        override fun close() = Unit
    }
    private var day = 20_000L

    private fun model(ai: AiService = this.ai, ear: Ear? = null) = BrowserViewModel(
        app, Settings(app), WordStore(app), translator, ai, computers = null, voice, ear = ear, today = { day }, io = Dispatchers.Main,
    )
    private fun ready() = model().apply { chooseLanguages(Language("en"), Language("ru")) }

    @Before fun before() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun after() = Dispatchers.resetMain()

    @Test
    fun `languages are asked only on the first launch`() {
        assertEquals(Screen.ONBOARDING, model().screen)
        ready()
        val next = model()
        assertEquals(Screen.BROWSER, next.screen)
        assertEquals(LanguagePair(Language("en"), Language("ru")), next.languages)
    }

    @Test
    fun `popup shows the translation and remembers marks`() {
        val model = ready()
        model.openPopup(word)
        assertEquals("напряжённый", model.popup?.translation)
        assertTrue("no computer looked at the sentence", model.popup!!.rough)
        model.mark(WordStatus.LEARNING)
        model.closePopup()
        model.openPopup(word.copy(text = "stressed"))
        assertEquals(WordStatus.LEARNING, model.popup?.status)
        model.openWords()
        assertEquals(listOf("stressed"), model.savedWords.map { it.word })
        assertEquals(listOf(LearningWord("stressed", null)), model.learningWords)
        assertEquals(listOf(LearningWord("stressed", null)), ready().learningWords)
        model.mark(WordStatus.LEARNING)
        assertNull(model.popup?.status)
        model.openWords()
        assertTrue(model.savedWords.isEmpty())
        assertTrue(model.learningWords.isEmpty())
    }

    @Test
    fun `the fourth tap past the words tells about the translate mode`() {
        val model = ready()
        repeat(3) { model.countTap(foundWord = false) }
        assertFalse(model.showsModeHint)
        model.countTap(foundWord = true)
        repeat(3) { model.countTap(foundWord = false) }
        assertFalse("a word starts the count again", model.showsModeHint)
        model.countTap(foundWord = false)
        assertTrue(model.showsModeHint)
        model.translateModeChanged(isOn = false)
        assertFalse(model.showsModeHint)
    }

    @Test
    fun `popup says when there is no translation`() {
        translates = false
        val model = ready()
        model.openPopup(word)
        assertTrue(model.popup!!.failed)
    }

    @Test
    fun `explanation is put together from pieces`() {
        val model = ready()
        model.explain("stressed", "I am stressed.", page)
        assertNull(model.explanation?.answer)
        assertEquals(listOf("Это значит 0"), model.explanation?.talk?.map { it.text })
    }

    @Test
    fun `explanation begins with the part of speech, but does not depend on it`() {
        val model = ready()
        model.explain("unite", "Readers unite.", page)
        assertEquals(WordKind("to unite", "глагол"), model.explanation?.kind)
        model.askAboutExplanation("А почему?")
        assertEquals(WordKind("to unite", "глагол"), model.explanation?.kind)

        model.explain("Readers from all countries unite here.", "Readers from all countries unite here.", page)
        assertNull("a sentence is not a part of speech", model.explanation?.kind)

        kindFailure = AiException.Reason.OTHER
        model.explain("unite", "Readers unite.", page)
        assertNull(model.explanation?.kind)
        assertEquals("Это значит 0", model.explanation?.talk?.single()?.text)

        kindFailure = AiException.Reason.COMPUTER_OFF
        model.explain("unite", "Readers unite.", page)
        assertEquals(AiException.Reason.COMPUTER_OFF, model.explanation?.answer?.error)
        kindFailure = null
        model.continueExplanation()
        assertEquals("глагол", model.explanation?.kind?.partOfSpeech)
        assertEquals(1, model.explanation?.talk?.size)
    }

    @Test
    fun `explanation can be asked about, also again after an error`() {
        val model = ready()
        model.explain("stressed", "I am stressed.", page)
        chatFails = true
        model.askAboutExplanation(" А почему? ")
        assertEquals(AiException.Reason.COMPUTER_OFF, model.explanation?.answer?.error)
        chatFails = false
        model.continueExplanation()
        assertNull(model.explanation?.answer)
        assertEquals(listOf("Это значит 0", "А почему?", "Это значит 2"), model.explanation?.talk?.map { it.text })
    }

    @Test
    fun `failed chat question can be asked again without repeating it`() {
        val model = ready()
        chatFails = true
        model.send("Кто это?", page)
        assertEquals(AiException.Reason.COMPUTER_OFF, model.chatAnswer?.error)
        chatFails = false
        model.answerChat(page)
        assertNull(model.chatAnswer)
        assertEquals(listOf("Кто это?", "Ответ 1"), model.chat.map { it.text })
    }

    @Test
    fun `another form of a learned word is the same word`() {
        val model = ready()
        model.openPopup(word)
        model.mark(WordStatus.LEARNING)
        val form = PageText("stress", "Stress is bad.", RectF(), saved = "stressed")
        model.openPopup(form)
        assertEquals(WordStatus.LEARNING, model.popup?.status)
        model.mark(WordStatus.KNOWN)
        model.openWords()
        assertEquals(listOf("stressed" to WordStatus.KNOWN), model.savedWords.map { it.word to it.status })
        assertEquals("I am stressed.", model.savedWords.single().sentence)
        model.openPopup(form.copy(saved = null))
        assertNull(model.popup?.status)
    }

    /** Has a computer, whose answer about a word comes when [meaning] is completed. */
    private fun withComputer(meaning: CompletableDeferred<WordMeaning>): BrowserViewModel {
        Settings(app).computer = Computer("http://pc", "gemma")
        val slow = object : AiService by ai {
            override suspend fun translateWord(word: String, sentence: String, at: Int, languages: LanguagePair) = meaning.await()
        }
        return model(slow).apply { chooseLanguages(Language("en"), Language("ru")) }
    }

    @Test
    fun `a word saved before its exact meaning came gets it, even with the popup closed`() {
        val meaning = CompletableDeferred<WordMeaning>()
        val model = withComputer(meaning)
        model.openPopup(word)
        model.mark(WordStatus.LEARNING)
        model.closePopup()
        model.openPopup(PageText("cat", "A cat.", RectF()))
        meaning.complete(WordMeaning("stressed", "напряжённый", "stress", "напрягать"))
        assertEquals("cat", model.popup?.word)
        assertNull(model.popup?.status)
        model.openWords()
        val saved = model.savedWords.single()
        assertEquals(listOf("stressed", "stress", "напрягать"), listOf(saved.word, saved.title, saved.translation))
        assertEquals(listOf(LearningWord("stressed", "stress")), model.learningWords)
    }

    @Test
    fun `selected text is translated with the page in view, and a single word like a tapped one`() {
        val model = withComputer(CompletableDeferred(WordMeaning("Stressed", "В стрессе", "stressed", "напряжённый")))
        model.openPopup(PageText("am stressed", "I am stressed.", RectF()), page)
        assertEquals("фраза со страницы Story", model.popup?.translation)
        assertFalse(model.popup!!.refining || model.popup!!.rough)
        model.openPopup(word, page)
        assertEquals("В стрессе", model.popup?.translation)
        // The computer went silent: the phone's own translation stays, with a note.
        chatFails = true
        model.openPopup(PageText("am stressed", "I am stressed.", RectF()), page)
        assertEquals("напряжённый", model.popup?.translation)
        assertTrue(model.popup!!.rough)
        assertEquals("only a tapped word is said by itself", emptyList<String>(), said)
    }

    @Test
    fun `a phrase is learned whole, but only the word is marked by its own forms`() {
        val meaning = CompletableDeferred(WordMeaning("had to", "пришлось", "have to", "быть должным"))
        val model = withComputer(meaning)
        model.openPopup(PageText("to", "You had to go.", RectF()))
        assertEquals("had to" to "пришлось", model.popup!!.let { it.title to it.translation })
        model.mark(WordStatus.LEARNING)
        assertEquals("the popup keeps the form of the text", "had to", model.popup?.title)
        assertEquals(listOf(LearningWord("to", null)), model.learningWords)
        model.openWords()
        assertEquals("have to" to "быть должным", model.savedWords.single().let { it.title to it.translation })
        model.say(model.savedWords.single().title)
        assertEquals("the word at the tap, the rest at the button", listOf("en to (by itself)", "en have to"), said)
    }

    @Test
    fun `the microphone listens to the phrase of the explanation and shows a grade`() {
        var answer = CompletableDeferred<Grade?>()
        val ear = object : Ear {
            override fun canCheck(phrase: String, language: Language) = language.code == "en"
            override suspend fun check(phrase: String, isEnough: () -> Boolean, onHeard: () -> Unit): Grade? = answer.await().also { said += "checked $phrase ${isEnough()}" }
        }
        val model = model(ear = ear).apply { chooseLanguages(Language("en"), Language("ru")) }
        model.explain("compassion", "With compassion.", page)
        assertTrue(model.canTry("compassion"))
        assertFalse("too long", model.canTry("one two three four five"))
        model.trySaying(mayListen = false)
        assertEquals(Trying.FORBIDDEN, model.trying)
        model.trySaying(mayListen = true)
        assertEquals(Trying.LISTENING, model.trying)
        model.trySaying(mayListen = true)
        answer.complete(Grade.FAIR)
        assertEquals(Trying.FAIR, model.trying)
        assertEquals("the app is silent while it listens", listOf("stop", "checked compassion true"), said)
        answer = CompletableDeferred()
        model.trySaying(mayListen = true)
        model.say("compassion")
        assertEquals("its own voice is not graded", Trying.NOTHING, model.trying)
        model.trySaying(mayListen = true)
        answer.complete(null)
        assertEquals(Trying.SILENCE, model.trying)
        model.closeExplanation()
        assertEquals(Trying.NOTHING, model.trying)
    }

    @Test
    fun `the microphone in the pop-up listens to its word`() {
        val checked = mutableListOf<String>()
        val answer = CompletableDeferred<Grade?>()
        val ear = object : Ear {
            override fun canCheck(phrase: String, language: Language) = true
            override suspend fun check(phrase: String, isEnough: () -> Boolean, onHeard: () -> Unit): Grade? { checked += phrase; return answer.await() }
        }
        val model = model(ear = ear).apply { chooseLanguages(Language("en"), Language("ru")) }
        model.openPopup(PageText("wing", "A wing.", RectF()))
        model.trySaying(mayListen = true)
        model.openPopup(PageText("unite", "They unite.", RectF()))
        assertEquals("another word", Trying.NOTHING, model.trying)
        answer.complete(Grade.GOOD)
        assertEquals(Trying.NOTHING, model.trying)
        model.trySaying(mayListen = true)
        assertEquals(Trying.GOOD, model.trying)
        assertEquals(listOf("wing", "unite"), checked)
        model.closePopup()
        assertEquals(Trying.NOTHING, model.trying)
    }

    @Test
    fun `the microphone in the review listens to the card, and the next card starts without a grade`() {
        val checked = mutableListOf<String>()
        val ear = object : Ear {
            override fun canCheck(phrase: String, language: Language) = true
            override suspend fun check(phrase: String, isEnough: () -> Boolean, onHeard: () -> Unit): Grade? { checked += phrase; return Grade.GOOD }
        }
        val model = model(ear = ear).apply { chooseLanguages(Language("en"), Language("ru")) }
        model.learn("one", "two")
        model.startReview()
        val title = model.review!!.card!!.title
        model.trySaying(mayListen = true)
        assertEquals(listOf(title), checked)
        model.openCard()
        assertEquals("the grade stays while the translation is read", Trying.GOOD, model.trying)
        model.answerCard(Recall.GOOD)
        assertEquals(Trying.NOTHING, model.trying)
    }

    private fun BrowserViewModel.learn(vararg words: String) = words.forEach {
        openPopup(PageText(it, "$it.", RectF()))
        mark(WordStatus.LEARNING)
    }

    @Test
    fun `forgotten words come back in the same round, remembered ones on later days`() {
        val model = ready()
        model.learn("one", "two")
        assertEquals(2, model.dueCount)
        model.startReview()
        val first = model.review!!.card!!.word
        model.openCard()
        assertTrue(model.review!!.isOpen)
        model.answerCard(Recall.AGAIN)
        assertFalse(model.review!!.isOpen)
        val second = model.review!!.card!!.word
        assertTrue(first != second)
        model.answerCard(Recall.GOOD)
        assertEquals(first, model.review!!.card!!.word)
        assertEquals("a forgotten word is still due", 1, model.dueCount)
        model.answerCard(Recall.EASY)
        assertNull(model.review!!.card)
        assertEquals(0, model.dueCount)

        day += 1
        model.refreshDue()
        assertEquals(1, model.dueCount)
        model.startReview()
        assertEquals(second, model.review!!.card!!.word)
        day += 2
        model.refreshDue()
        assertEquals(2, model.dueCount)
    }

    @Test
    fun `marking a word again does not start its repetition over`() {
        val model = ready()
        model.learn("one")
        model.startReview()
        model.answerCard(Recall.GOOD)
        model.openPopup(PageText("one", "One.", RectF()))
        model.mark(WordStatus.KNOWN)
        model.mark(WordStatus.LEARNING)
        assertEquals(0, model.dueCount)
    }

    @Test
    fun `words from the version without cards are kept`() {
        val old = SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath("words.db").apply { parentFile!!.mkdirs() }, null)
        old.execSQL(
            """CREATE TABLE words (word TEXT NOT NULL, language TEXT NOT NULL, translation TEXT NOT NULL,
            sentence TEXT NOT NULL, status TEXT NOT NULL, updated INTEGER NOT NULL, PRIMARY KEY (word, language))""",
        )
        old.execSQL("INSERT INTO words VALUES ('brave', 'en', 'храбрый', 'A brave cat.', 'LEARNING', 1)")
        old.version = 1
        old.close()
        val model = ready()
        assertEquals(1, model.dueCount)
        assertEquals(listOf(LearningWord("brave", null)), model.learningWords)
    }

    @Test
    fun `a file that is not a book is refused with a reason`() {
        val model = ready()
        model.screen = Screen.BROWSER
        val file = File(app.cacheDir, "a.txt").apply { writeText("hello") }
        model.addBook(Uri.fromFile(file))
        assertEquals(BookException.Reason.UNKNOWN_FORMAT, model.bookProblem)
        assertEquals(Screen.BOOKS, model.screen)
        assertFalse(model.addingBook)
    }
}
