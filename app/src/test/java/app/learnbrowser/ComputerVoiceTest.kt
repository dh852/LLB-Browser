package app.learnbrowser

import app.learnbrowser.ai.Away
import app.learnbrowser.ai.Computer
import app.learnbrowser.ai.ComputerVoice
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class ComputerVoiceTest {
    private val home = MockWebServer()
    private val internet = MockWebServer()
    private var network = listOf("192.168.0")
    private var time = 0L
    private var away: Away? = null

    @Before fun before() { home.start(); internet.start() }
    @After fun after() { home.close(); internet.close() }

    private fun voice(path: String = ComputerVoice.ENGLISH) = ComputerVoice(
        { Computer("${home.hostName}:11434", "m") }, { away }, { "phone-id" }, { network }, home.port, path, { time },
    )
    private fun sound(vararg bytes: Int) =
        MockResponse.Builder().addHeader("X-Rate", "24000").body(Buffer().apply { bytes.forEach(::writeByte) }).build()
    private fun code(code: Int) = MockResponse.Builder().code(code).build()

    @Test
    fun `at home the sound comes as it is`() = runBlocking {
        val voice = voice()
        home.enqueue(sound(1, 0, 0xfe, 0xff))
        val found = voice.speak("cat", 3)!!
        assertArrayEquals(shortArrayOf(1, -2), found.samples)
        assertEquals(24000, found.rate)
        val request = home.takeRequest()
        assertEquals("/speech", request.url.encodedPath)
        assertEquals("phone-id", request.headers["X-LLB-Phone"])
        val body = JSONObject(request.body!!.utf8())
        assertEquals("cat", body.getString("text"))
        assertEquals(3, body.getInt("speaker"))
        assertFalse(body.getBoolean("compact"))
    }

    @Test
    fun `without Wi-Fi it comes compressed over the internet`() = runBlocking {
        away = Away(internet.url("/").toString().trimEnd('/'), "secret")
        network = emptyList()
        val voice = voice()
        // Made by compress() in pc/gate/speech.go from 0, 100, 300, 600, 900.
        internet.enqueue(sound(5, 0, 0, 0, 0x70, 0x77, 0x07))
        val found = voice.speak("cat", 3)!!
        assertArrayEquals(shortArrayOf(0, 11, 41, 104, 240), found.samples)
        val request = internet.takeRequest()
        assertEquals("Bearer secret", request.headers["Authorization"])
        assertNull(request.headers["X-LLB-Phone"])
        assertEquals(0, home.requestCount)
    }

    @Test
    fun `a silent computer is left alone for a while`() = runBlocking {
        val voice = voice()
        home.enqueue(code(404))
        assertNull(voice.speak("cat", 3))
        assertEquals(ComputerVoice.Problem.NO_VOICE, voice.problem)
        assertFalse(voice.isWorthAsking)
        assertNull(voice.speak("cat", 3))
        assertEquals(1, home.requestCount)
        time += 121_000
        home.enqueue(sound(1, 0))
        assertTrue(voice.speak("cat", 3) != null)
        assertNull(voice.problem)
        home.close()
        assertNull(voice.speak("cat", 3))
        assertEquals(ComputerVoice.Problem.OFF, voice.problem)
    }

    @Test
    fun `nobody waits long for a computer that hangs`() = runBlocking {
        val voice = voice()
        home.enqueue(MockResponse.Builder().headersDelay(30, TimeUnit.SECONDS).build())
        assertNull(voice.speak("cat", 3, patience = 300))
        assertEquals(ComputerVoice.Problem.OFF, voice.problem)
        assertFalse(voice.isWorthAsking)
    }

    @Test
    fun `another language is not a problem of the computer`() = runBlocking {
        val voice = voice()
        home.enqueue(code(422))
        assertNull(voice.speak("кот", 3))
        assertNull(voice.problem)
        assertTrue(voice.isWorthAsking)
    }

    @Test
    fun `the voice for other languages has its own address`() = runBlocking {
        home.enqueue(sound(1, 0))
        assertTrue(voice(ComputerVoice.WORLD).speak("кот", 7, language = "ru") != null)
        val request = home.takeRequest()
        assertEquals("/speech/world", request.url.encodedPath)
        val body = JSONObject(request.body!!.utf8())
        assertEquals("ru", body.getString("language"))
        assertEquals(7, body.getInt("speaker"))
    }
}
