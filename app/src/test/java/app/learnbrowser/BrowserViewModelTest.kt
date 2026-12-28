package app.learnbrowser

import android.app.Application
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.AiService
import app.learnbrowser.ai.ChatMessage
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.ai.PageContext
import app.learnbrowser.ai.WordMeaning
import app.learnbrowser.data.Language
import app.learnbrowser.data.QuickTranslator
import app.learnbrowser.data.Settings
import app.learnbrowser.data.WordStatus
import app.learnbrowser.data.WordStore
import app.learnbrowser.web.PageText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BrowserViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val page = PageContext("Story", "Read text", truncated = false)
    private val word = PageText("Stressed", "I am stressed.", RectF(0.1f, 0.1f, 0.2f, 0.2f))
    private var translates = true
    private var chatFails = false

    private val translator = object : QuickTranslator {
        override suspend fun prepare(languages: LanguagePair) = Unit
        override suspend fun translate(text: String, languages: LanguagePair) =
            if (translates) "напряжённый" else error("no pack")
    }
    private val ai = object : AiService {
        override suspend fun translateWord(word: String, sentence: String, at: Int, languages: LanguagePair) =
            WordMeaning("stressed about sth", "в стрессе")

        override fun explain(
            phrase: String, sentence: String, page: PageContext, talk: List<ChatMessage>, languages: LanguagePair,
        ): Flow<String> =
            if (chatFails) flow { throw AiException(AiException.Reason.COMPUTER_OFF) }
            else flowOf("Это ", "значит ${talk.size}")

        override fun chat(history: List<ChatMessage>, page: PageContext, languages: LanguagePair): Flow<String> =
            if (chatFails) flow { throw AiException(AiException.Reason.COMPUTER_OFF) } else flowOf("Ответ ${history.size}")
    }

    private fun model() = BrowserViewModel(app, Settings(app), WordStore(app), translator, ai, computers = null)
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
        model.loadWords()
        assertEquals(listOf("stressed"), model.savedWords.map { it.word })
        assertEquals(listOf("stressed"), model.learningWords)
        assertEquals(listOf("stressed"), ready().learningWords)
        model.mark(WordStatus.LEARNING)
        assertNull(model.popup?.status)
        model.loadWords()
        assertTrue(model.savedWords.isEmpty())
        assertTrue(model.learningWords.isEmpty())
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
}
