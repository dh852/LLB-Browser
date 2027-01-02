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
import app.learnbrowser.files.Entry
import app.learnbrowser.files.Folder
import app.learnbrowser.web.FileLines
import app.learnbrowser.web.Line
import app.learnbrowser.web.LinesTrack
import app.learnbrowser.web.LocalPlayer
import app.learnbrowser.web.PageText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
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

    private fun linesOf(name: String): Pair<List<LinesTrack>, Map<Int, List<Line>>> {
        val file = File(app.cacheDir, name).apply { writeBytes(PlayerTest::class.java.getResourceAsStream("/$name")!!.readBytes()) }
        var tracks = emptyList<LinesTrack>()
        val lines = mutableMapOf<Int, List<Line>>()
        file.inputStream().use { source -> FileLines(source.channel, { tracks = it }, { id, more -> lines[id] = lines[id].orEmpty() + more }).read() }
        return tracks to lines
    }

    @Test
    fun `subtitles inside of films are read`() {
        for (name in listOf("lines.mkv", "lines.mp4")) {
            val (tracks, lines) = linesOf(name)
            assertEquals(name, listOf("en", "ru"), tracks.map { it.language })
            assertEquals(name, listOf("Hello there.", "Good bye."), lines[tracks[0].id]!!.map { it.text })
            assertEquals(name, listOf("Привет.", "Пока."), lines[tracks[1].id]!!.map { it.text })
            lines[tracks[0].id]!![1].run { assertEquals(name, 1.5, start, 0.01); assertEquals(name, 2.5, end, 0.01) }
        }
        assertEquals("Full", linesOf("lines.mkv").first[0].name)
    }

    @Test
    fun `files with subtitles beside a film are found`() {
        fun file(name: String) = Entry(Folder.MAIN, name, false)
        val all = listOf("Film.mkv", "Film.srt", "film.en.SRT", "Film 2.srt", "Filming.srt", "Film.txt").map(::file)
        assertEquals(listOf("Film.srt", "film.en.SRT", "Film 2.srt"), LocalPlayer.besideOf(all[0], all).map { it.name })
        assertEquals("en", LocalPlayer.languageBetween("Film.mkv", "Film.en.srt"))
        assertEquals("ru", LocalPlayer.languageBetween("Film.mkv", "Film.rus.srt"))
        assertEquals("", LocalPlayer.languageBetween("I am.mkv", "I am.srt"))
        for (name in listOf("a.mkv", "a.AVI", "a.ts", "a.flv")) assertTrue(name, file(name).isVideo)
        for (name in listOf("a.opus", "a.m4b", "a.amr", "a.flac")) assertTrue(name, file(name).isSound)
        assertFalse(file("a.txt").isSound || file("a.txt").isVideo)
        assertTrue(LocalPlayer.html("A <b>.mp4", false).contains("<title>A &lt;b>.mp4</title>"))
    }
}
