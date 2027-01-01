package app.learnbrowser

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.data.Language
import app.learnbrowser.data.LanguageFinder
import app.learnbrowser.data.QuickTranslator
import app.learnbrowser.data.Settings
import app.learnbrowser.web.LearningWord
import app.learnbrowser.web.MediaServer
import app.learnbrowser.web.PageText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
class PlayerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val asked = mutableListOf<String>()
    private var fails = false
    private val translator = object : QuickTranslator {
        override suspend fun prepare(languages: LanguagePair) = if (fails) throw IOException() else Unit
        override suspend fun translate(text: String, languages: LanguagePair) = "$text по-русски".also { asked += "${languages.target.code} $text" }
    }
    private val words = mutableListOf<PageText>()
    private var closed = 0
    private val answers = mutableListOf<JSONObject>()
    private fun model() = PlayerModel(
        app, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, Settings(app), translator, LanguageFinder { emptyList() },
        { LanguagePair(Language("en"), Language("ru")) }, { listOf(LearningWord("Goes", "go")) }, onWord = { words += it }, onClose = { closed++ },
    )
    private fun PlayerModel.hear(text: String, isMain: Boolean = true, isLocal: Boolean = false) = hear(JSONObject(text), isMain, isLocal) { answers += it }

    @Test
    fun `the player learns the settings and they are remembered`() {
        val model = model()
        model.hear("""{"type":"setup"}""")
        answers.last().run {
            assertTrue(getBoolean("isOn"))
            assertEquals(0, getInt("lines"))
            assertEquals(1.0, getDouble("speed"), 0.0)
            assertEquals("ru", getString("native"))
            assertEquals("""["goes","go"]""", getJSONArray("words").toString())
            assertTrue(getJSONObject("texts").getString("open_file").isNotEmpty())
        }
        model.hear("""{"type":"lines","lines":2}""")
        model.hear("""{"type":"speed","speed":0.75}""")
        model.turnOn(false)
        val next = model()
        next.hear("""{"type":"setup"}""")
        answers.last().run { assertFalse(getBoolean("isOn")); assertEquals(2, getInt("lines")); assertEquals(0.75, getDouble("speed"), 0.0) }
        next.hear("""{"type":"setup"}""", isLocal = true)
        assertTrue("a file from the phone was opened on purpose", answers.last().getBoolean("isOn"))
    }

    @Test
    fun `a word from the subtitles is explained with what has been said`() {
        val model = model()
        val word = """{"type":"word","text":"become","sentence":"You want to become.","at":12,"title":"A film","heard":"Hello. You want to become.","rect":{"left":0.5,"top":0.7,"right":0.6,"bottom":0.75}}"""
        model.hear(word)
        assertEquals("become", words.last().text)
        assertEquals(12, words.last().at)
        assertEquals(0.7f, words.last().rect.top, 0.001f)
        assertEquals("Hello. You want to become.", model.context!!.text)
        model.goOn()
        model.goOn()
        assertEquals(listOf("resume"), answers.map { it.getString("type") })
        model.hear(word, isMain = false)
        assertEquals("the place of a frame is not known", 0.45f, words.last().rect.top, 0.001f)
        model.hear("""{"type":"close"}""")
        assertEquals(1, closed)
    }

    @Test
    fun `lines are translated in the language of the subtitles`() {
        val model = model()
        model.hear("""{"type":"translate","id":7,"language":"es","sample":"Hola","texts":["Hola","Adiós"]}""")
        assertEquals(7, answers.last().getInt("id"))
        assertEquals("Hola по-русски", answers.last().getJSONArray("texts").getString(0))
        assertEquals(listOf("es Hola", "es Adiós"), asked)
        model.hear("""{"type":"translate","id":8,"language":"ru","sample":"Привет","texts":["Привет"]}""")
        assertEquals("nothing to translate", "", answers.last().getJSONArray("texts").getString(0))
        fails = true
        model.hear("""{"type":"translate","id":9,"language":"en","sample":"Hi","texts":["Hi"]}""")
        assertFalse(answers.last().has("texts"))
    }

    @Test
    fun `subtitle files in old encodings are read`() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nПривет"
        for (set in listOf(Charsets.UTF_8, charset("windows-1251"))) assertEquals(text, PlayerModel.decode(text.toByteArray(set)))
        assertEquals("Привет", PlayerModel.decode(byteArrayOf(-1, -2) + "Привет".toByteArray(Charsets.UTF_16LE)))
        val model = model()
        val address = Uri.parse("content://files/1")
        shadowOf(app.contentResolver).registerInputStream(address, text.byteInputStream())
        model.hear("""{"type":"file","id":3}""")
        model.fileChosen(address)
        assertEquals(text, answers.last().getString("text"))
        assertNull(model.fileWanted)
        model.hear("""{"type":"file","id":4}""")
        model.fileChosen(null)
        assertFalse(answers.last().has("text"))
    }

    @Test
    fun `a file of the phone is given in parts and only to who knows the address`() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val file = File(app.cacheDir, "a.mp4").apply { writeBytes(bytes) }
        MediaServer(app, Uri.fromFile(file), "A <b>.mp4", "video/mp4").use { server ->
            fun get(address: String, range: String? = null) = (URL(address).openConnection() as HttpURLConnection).apply { range?.let { setRequestProperty("Range", it) } }
            val page = get(server.page).inputStream.bufferedReader().readText()
            assertTrue(page.contains("<title>A &lt;b>.mp4</title>") && page.contains("<video src=file"))
            get(server.page + "file").run { assertEquals(200, responseCode); assertArrayEquals(bytes, inputStream.readBytes()) }
            get(server.page + "file", "bytes=150000-").run {
                assertEquals(206, responseCode)
                assertEquals("bytes 150000-199999/200000", getHeaderField("Content-Range"))
                assertArrayEquals(bytes.copyOfRange(150_000, 200_000), inputStream.readBytes())
            }
            get(server.page + "file", "bytes=10-19").run { assertArrayEquals(bytes.copyOfRange(10, 20), inputStream.readBytes()) }
            assertEquals(416, get(server.page + "file", "bytes=200000-").responseCode)
            assertEquals(404, get(server.page.substringBeforeLast('/').dropLast(3) + "/file").responseCode)
        }
    }
}
