package app.learnbrowser

import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.data.Language
import app.learnbrowser.data.QuickTranslator
import app.learnbrowser.web.PageSample
import app.learnbrowser.web.PageTexts
import app.learnbrowser.web.PageTranslation
import app.learnbrowser.web.PageTranslation.Problem
import app.learnbrowser.web.PageTranslation.State
import app.learnbrowser.web.TranslatedPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PageTranslationTest {
    private val waiting = ArrayDeque<List<String>>()
    private val put = mutableListOf<List<String?>>()
    private var originals = 0
    private var isOpen = true
    private var watched = true
    private val problems = mutableListOf<Problem>()

    private val page = object : TranslatedPage {
        override val isWatched get() = watched
        override suspend fun startTranslation(native: Language) = PageSample(waiting.flatten().joinToString(" "), Language("en"))
        override suspend fun nextTexts() = when {
            !isOpen -> null
            waiting.isEmpty() -> PageTexts("", emptyList())
            else -> PageTexts("[1]", waiting.removeFirst())
        }
        override fun putTexts(ids: String, texts: List<String?>) { put += texts }
        override fun showOriginal() { originals++ }
    }
    private var pack = CompletableDeferred(Unit)
    private val translator = object : QuickTranslator {
        override suspend fun prepare(languages: LanguagePair) = pack.await()
        override suspend fun translate(text: String, languages: LanguagePair) = "${languages.target.code}>${languages.native.code} $text"
    }

    private fun TestScope.translation() = PageTranslation(
        backgroundScope, page, translator, { listOf(Language("en"), Language("ru")) }, Language("ru"), { problems += it },
    )

    @Test
    fun translatesThePageAndWhatItAddsLater() = runTest {
        waiting += listOf("Hello there", "Привет")
        val translation = translation()
        translation.start()
        assertEquals(State.WORKING, translation.state)
        runCurrent()
        assertEquals(State.DONE, translation.state)
        assertEquals(listOf(listOf("en>ru Hello there", null)), put)
        watched = false
        waiting += listOf("More")
        advanceTimeBy(10_000)
        assertEquals(1, put.size)
        watched = true
        advanceTimeBy(2_000)
        assertEquals(listOf("en>ru More"), put.last())
        // Another page was opened in the tab.
        isOpen = false
        advanceTimeBy(2_000)
        assertEquals(State.OFF, translation.state)
        assertEquals(emptyList<Problem>(), problems)
        assertEquals(0, originals)
    }

    @Test
    fun sayWhyThereIsNoTranslation() = runTest {
        val translation = translation()
        translation.start()
        runCurrent()
        waiting += listOf("Это русская страница")
        translation.start()
        runCurrent()
        waiting.clear()
        waiting += listOf("Hello")
        pack = CompletableDeferred()
        translation.start()
        advanceTimeBy(200_000)
        assertEquals(listOf(Problem.NOTHING, Problem.ALREADY_NATIVE, Problem.FAILED), problems)
        assertEquals(State.OFF, translation.state)
    }

    @Test
    fun theOriginalComesBackInTheMiddleOfTheWork() = runTest {
        waiting += listOf("Hello")
        pack = CompletableDeferred()
        val translation = translation()
        translation.start()
        runCurrent()
        translation.showOriginal()
        pack.complete(Unit)
        advanceTimeBy(5_000)
        assertEquals(State.OFF, translation.state)
        assertEquals(1, originals)
        assertEquals(0, put.size)
    }
}
