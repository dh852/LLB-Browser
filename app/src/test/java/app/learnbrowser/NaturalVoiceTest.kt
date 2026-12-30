package app.learnbrowser

import app.learnbrowser.data.Language
import app.learnbrowser.data.NaturalVoice
import app.learnbrowser.data.SoundCache
import app.learnbrowser.data.Speaker
import app.learnbrowser.data.Speaking
import app.learnbrowser.data.Speech
import app.learnbrowser.data.Voice
import app.learnbrowser.data.VoiceSpeed
import app.learnbrowser.data.measureVoice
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.nio.file.Files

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
    private fun voice(saved: SoundCache? = null, start: () -> Speaking = { engine }) =
        NaturalVoice({ speaker }, { ready }, phone, start, play = { log += "play" }, scope, saved)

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
    fun `the button is busy until the sound comes`() {
        val voice = voice()
        voice.say("lane", en)
        assertEquals("lane", voice.making)
        scope.runCurrent()
        assertEquals(null, voice.making)
    }

    @Test
    fun `warming up starts the engine only where it is used`() {
        var starts = 0
        val voice = voice { starts++; engine }
        voice.warmUp(Language("de"))
        scope.runCurrent()
        assertEquals(0, starts)
        voice.warmUp(en)
        scope.runCurrent()
        assertEquals(1, starts)
        said(voice, "lane")
        assertEquals(1, starts)
    }

    @Test
    fun `words said before are kept on the disk`() {
        val folder = Files.createTempDirectory("words").toFile()
        assertEquals(listOf("make lane", "play"), said(voice(SoundCache(folder)), "lane"))
        assertEquals("after the app was closed", listOf("play"), said(voice(SoundCache(folder)), "lane"))
        speaker = Speaker.BELLA
        assertEquals("another speaker", listOf("make lane", "play"), said(voice(SoundCache(folder)), "lane"))
        val small = SoundCache(folder, maxFiles = 2)
        small.put("street", Speaker.HEART, Speech(floatArrayOf(0.5f, -1f), 24000))
        assertEquals(2, folder.listFiles()!!.size)
        assertEquals(listOf(0.5f, -1f), small["street", Speaker.HEART]!!.samples.map { Math.round(it * 100) / 100f })
        folder.listFiles()!!.forEach { it.writeText("x") }
        assertEquals(null, small["street", Speaker.HEART])
    }

    @Test
    fun `the speed is counted for ten seconds of speech`() {
        var now = 0L
        fun start(threads: Int) = object : Speaking {
            override fun speak(text: String, speaker: Speaker): Speech {
                now += 6000L / threads
                return Speech(FloatArray(48000), 24000)
            }
            override fun close() { log += "closed $threads" }
        }
        assertEquals(listOf(VoiceSpeed(2, 15f), VoiceSpeed(4, 7.5f)), measureVoice(Speaker.HEART, ::start) { now })
        assertEquals(listOf("closed 2", "closed 4"), log)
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
        scope.advanceTimeBy(320_000)
        assertEquals(listOf("play", "closed"), log)
        assertEquals(listOf("make three", "play"), said(voice, "three"))
    }
}
