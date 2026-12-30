package app.learnbrowser

import app.learnbrowser.data.Language
import app.learnbrowser.data.NaturalVoice
import app.learnbrowser.data.Pronounced
import app.learnbrowser.data.Speaker
import app.learnbrowser.data.Speaking
import app.learnbrowser.data.Speech
import app.learnbrowser.data.Voice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NaturalVoiceTest {
    private val scope = TestScope(StandardTestDispatcher())
    private val log = mutableListOf<String>()
    private var speaker: Speaker? = Speaker.HEART
    private var ready = true
    private val en = Language("en")

    private val phone = object : Voice {
        override fun say(text: String, language: Language) { log += "phone $text" }
        override fun close() = Unit
    }
    private val engine = object : Speaking {
        override fun speak(text: String, speaker: Speaker): Speech? {
            log += "make $text"
            return if (text == "xyzzy") null else Speech(floatArrayOf(0f), 24000)
        }
        override fun close() { log += "closed" }
    }
    private fun voice(start: () -> Speaking = { engine }) =
        NaturalVoice({ speaker }, { ready }, phone, start, play = { log += "play" }, scope)

    @Before fun before() = Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
    @After fun after() = Dispatchers.resetMain()

    private fun said(voice: NaturalVoice, text: String, language: Language = en): List<String> {
        log.clear()
        voice.say(text, language)
        scope.runCurrent()
        return log.toList()
    }

    @Test
    fun `english goes to the natural voice, the rest to the phone`() {
        val voice = voice()
        assertEquals(listOf("make lane", "play"), said(voice, "lane"))
        assertEquals("a repeated word is not made again", listOf("play"), said(voice, "lane"))
        assertEquals(listOf("make xyzzy", "phone xyzzy"), said(voice, "xyzzy"))
        assertEquals(listOf("phone haus"), said(voice, "haus", Language("de")))
        speaker = null
        assertEquals(listOf("phone lane"), said(voice, "lane"))
        speaker = Speaker.HEART
        ready = false
        assertEquals(listOf("phone lane"), said(voice, "lane"))
    }

    @Test
    fun `a broken engine leaves the voice of the phone`() {
        assertEquals(listOf("phone lane"), said(voice { throw UnsatisfiedLinkError() }, "lane"))
        assertEquals(listOf("phone lane"), said(voice { throw IOException() }, "lane"))
    }

    @Test
    fun `the last looked up word is made beforehand, and memory is freed later`() {
        val voice = voice()
        voice.prepare("one", en)
        scope.advanceTimeBy(100)
        voice.prepare("two", en)
        scope.advanceTimeBy(1000)
        assertEquals(listOf("make two"), log)
        assertEquals(listOf("play"), said(voice, "two"))
        scope.advanceTimeBy(200_000)
        assertEquals(listOf("play", "closed"), log)
        assertEquals(listOf("make three", "play"), said(voice, "three"))
    }

    @Test
    fun `words to look up`() {
        assertEquals(listOf("don't", "well", "known"), Pronounced.wordsIn("Don’t “well-known”!"))
        assertNull(Pronounced.wordsIn("42 cats"))
        assertNull(Pronounced.wordsIn("..."))
    }
}
