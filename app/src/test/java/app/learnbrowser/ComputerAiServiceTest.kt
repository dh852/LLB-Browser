package app.learnbrowser

import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.Away
import app.learnbrowser.ai.ChatMessage
import app.learnbrowser.ai.Computer
import app.learnbrowser.ai.ComputerAiService
import app.learnbrowser.ai.ComputerFinder
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.ai.PageContext
import app.learnbrowser.ai.BaseForm
import app.learnbrowser.ai.Presence
import app.learnbrowser.ai.WordKind
import app.learnbrowser.ai.WordMeaning
import app.learnbrowser.data.Language
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress

/** Checks the exchange with Ollama against a local stand-in. */
@RunWith(RobolectricTestRunner::class)
class ComputerAiServiceTest {
    private val server = MockWebServer()
    private val pair = LanguagePair(target = Language("en"), native = Language("ru"))
    private val page = PageContext("Story", "He opened the door.", truncated = false)
    private var computer: Computer? = null
    private val nobody = ComputerFinder({ emptyList() })

    @Before fun start() {
        server.start()
        computer = Computer("127.0.0.1:${server.port}", "gemma")
    }

    @After fun stop() = server.close()

    private fun service(finder: ComputerFinder = nobody) =
        ComputerAiService({ computer }, onMoved = { computer = it }, finder)

    private fun answer(vararg pieces: String, done: Boolean = true) {
        val lines = pieces.map { JSONObject().put("message", JSONObject().put("content", it)).put("done", false) } +
            if (done) listOf(JSONObject("""{"message":{"content":""},"done":true}""")) else emptyList()
        server.enqueue(MockResponse(body = lines.joinToString("") { "$it\n" }))
    }

    private fun reasonOf(block: suspend () -> Unit): AiException.Reason? = try {
        runBlocking { block() }
        null
    } catch (e: AiException) {
        e.reason
    }

    @Test
    fun `word comes back with dictionary form and translation`() = runBlocking {
        answer(
            """{"translation": "напряжённый из-за", """,
            """"dictionary_form": "stressed about sth", "dictionary_translation": "напряжённый"}""",
        )
        assertEquals(
            WordMeaning("stressed about", "напряжённый из-за", "stressed about sth", "напряжённый"),
            service().translateWord("stressed", "Do you feel stressed about work?", 12, pair),
        )
        val request = server.takeRequest()
        val body = JSONObject(request.body!!.utf8())
        assertEquals("/api/chat", request.target)
        assertEquals("gemma", body.getString("model"))
        assertEquals(false, body.getBoolean("think"))
        assertTrue(body.has("format"))
        assertTrue(body.toString().contains("Do you feel [[stressed]] about work?"))
    }

    @Test
    fun `a selected phrase is translated with the text around it`() = runBlocking {
        answer("Он сдался", ".\n")
        assertEquals("Он сдался.", service().translatePhrase("He gave up.", "Then he gave up.", page, pair))
        val messages = JSONObject(server.takeRequest().body!!.utf8()).getJSONArray("messages")
        assertTrue(messages.getJSONObject(0).getString("content").contains("He opened the door."))
        assertTrue(messages.getJSONObject(1).getString("content").contains("<selected>He gave up.</selected>"))
    }

    @Test
    fun `chat streams pieces and sends history with the read text`() = runBlocking {
        answer("Он ", "ушёл.")
        val history = listOf(ChatMessage(true, "Кто это?"), ChatMessage(false, "Джон."), ChatMessage(true, "Где он?"))
        assertEquals(listOf("Он ", "ушёл."), service().chat(history, page, pair).toList())
        val body = JSONObject(server.takeRequest().body!!.utf8())
        val messages = body.getJSONArray("messages")
        assertEquals(listOf("system", "user", "assistant", "user"), List(4) { messages.getJSONObject(it).getString("role") })
        assertTrue(messages.getJSONObject(0).getString("content").contains("He opened the door."))
        assertFalse(body.has("format"))
        assertEquals(ComputerAiService.CONTEXT_TOKENS, body.getJSONObject("options").getInt("num_ctx"))
    }

    @Test
    fun `a stopped answer does not hang or fail`() = runBlocking {
        answer("Он ", "ушёл.")
        assertEquals("Он ", service().explain("a", "a", page, emptyList(), pair).first())
    }

    @Test
    fun `problems get their own reasons`() {
        suspend fun ask() { service().explain("a", "a", page, emptyList(), pair).toList() }
        server.enqueue(MockResponse(code = 404, body = """{"error":"model 'gemma' not found"}"""))
        assertEquals(AiException.Reason.NO_MODEL, reasonOf { ask() })
        server.enqueue(MockResponse(code = 500, body = """{"error":"model requires more system memory (9 GiB) than is available"}"""))
        assertEquals(AiException.Reason.NOT_ENOUGH_MEMORY, reasonOf { ask() })
        server.enqueue(MockResponse(body = "{\"error\":\"something broke\"}\n"))
        assertEquals(AiException.Reason.OTHER, reasonOf { ask() })
        answer("Он ", done = false)
        assertEquals(AiException.Reason.COMPUTER_OFF, reasonOf { ask() })
        server.close()
        assertEquals(AiException.Reason.COMPUTER_OFF, reasonOf { ask() })
        computer = null
        assertEquals(AiException.Reason.NOT_SET_UP, reasonOf { ask() })
    }

    @Test
    fun `computer with a new address is found again`() = runBlocking {
        // The computer used to be at .9; now only .1 of the same network answers.
        computer = Computer("127.0.0.9:${server.port}", "gemma")
        val finder = ComputerFinder({ listOf(InetAddress.getByName("127.0.0.200")) }, server.port)
        server.close()
        val moved = MockWebServer()
        moved.start(InetAddress.getByName("127.0.0.1"), server.port)
        try {
            moved.enqueue(MockResponse(body = """{"models":[{"name":"gemma"}]}"""))
            moved.enqueue(MockResponse(body = "{\"message\":{\"content\":\"Да\"},\"done\":true}\n"))
            assertEquals(listOf("Да"), service(finder).explain("a", "a", page, emptyList(), pair).toList())
            assertEquals("127.0.0.1:${moved.port}", computer?.address)
        } finally {
            moved.close()
        }
    }

    @Test
    fun `a stranger's computer without the chosen model is not used`() = runBlocking {
        server.close()
        val other = MockWebServer()
        other.start(InetAddress.getByName("127.0.0.1"), 0)
        other.enqueue(MockResponse(body = """{"models":[{"name":"another"}]}"""))
        val finder = ComputerFinder({ listOf(InetAddress.getByName("127.0.0.200")) }, other.port)
        assertNull(service(finder).find("gemma"))
        other.close()
    }

    @Test
    fun `typed addresses are understood`() {
        assertEquals("192.168.0.5:11434", ComputerAiService.normalizeAddress(" 192.168.0.5 "))
        assertEquals("192.168.0.5:8080", ComputerAiService.normalizeAddress("http://192.168.0.5:8080/"))
        assertEquals("dima-pc:11434", ComputerAiService.normalizeAddress("dima-pc"))
        assertNull(ComputerAiService.normalizeAddress("not an address"))
        assertNull(ComputerAiService.normalizeAddress(""))
    }

    @Test
    fun `answers in another shape are not shown as a translation`() {
        assertNull(ComputerAiService.parseMeaning("I am not sure.", "a", "a", 0))
        assertNull(ComputerAiService.parseMeaning("""{"dictionary_form":"a","translation":""}""", "a", "a", 0))
    }

    @Test
    fun `the word stays as it is in the text`() {
        fun shown(form: String, sentence: String): Pair<String, String> {
            val at = sentence.indexOf("[[")
            val word = sentence.substringAfter("[[").substringBefore("]]")
            return ComputerAiService.parseMeaning(
                JSONObject().put("translation", "x").put("dictionary_translation", "base").put("dictionary_form", form).toString(),
                word, sentence.replace("[[", "").replace("]]", ""), at,
            )!!.let { it.inText to it.translation }
        }
        assertEquals("readers" to "x", shown("reader", "The [[readers]] unite."))
        assertEquals("went" to "x", shown("go", "He [[went]] home."))
        assertEquals("figured it out" to "x", shown("figure out", "He finally figured it [[out]] at midnight."))
        assertEquals("gave up" to "x", shown("give up", "She [[gave]] up after that."))
        assertEquals("In the end" to "x", shown("in the end", "[[In]] the end, nobody came."))
        assertEquals("had to" to "x", shown("have to do sth", "You had [[to]] go to bed."))
        assertEquals("looked at" to "x", shown("look at", "She looked [[at]] him."))
        assertEquals("stressed about" to "x", shown("stressed about sth", "Are you [[stressed]] about work?"))
        assertEquals("a phrase that is not in the text stays in its dictionary form", "make up one's mind" to "base", shown("make up one's mind", "He [[decided]]."))
    }

    @Test
    fun `the part of speech is always written in the same way`() = runBlocking {
        fun kind(sentence: String, part: String, form: String, base: String, basePart: String, languages: LanguagePair = pair): WordKind? {
            val answer = JSONObject().put("part_of_speech", part).put("part_of_speech_name", "Rzeczownik").put("form", form).put("form_name", "Forma")
                .put("base", base).put("base_part_of_speech", basePart).put("base_part_of_speech_name", "Czasownik").put("base_translation", "перевод")
            return ComputerAiService.parseKind(answer.toString(), sentence.substringAfter("[[").substringBefore("]]"), sentence.replace(Regex("[\\[\\]]"), ""), languages)
        }
        assertEquals(
            WordKind("altering", "прилагательное", within = "life-altering", base = BaseForm("to alter", "глагол", "перевод")),
            kind("A life-[[altering]] decision.", "adjective", "present participle", "alter", "verb"),
        )
        assertEquals(
            WordKind("united", "глагол", "прошедшее время", base = BaseForm("to unite", "глагол", "перевод")),
            kind("They [[united]] the lands.", "verb", "past tense", "to unite", "verb"),
        )
        assertEquals(WordKind("to unite", "глагол"), kind("Readers [[unite]] here.", "verb", "base form", "unite", "verb"))
        // The model may keep the word as an entry of its own; then only what it is here counts.
        assertEquals(WordKind("united", "прилагательное"), kind("A [[united]] land.", "adjective", "past participle", "united", "verb"))
        assertEquals(WordKind("must", "модальный глагол"), kind("You [[must]] go.", "verb", "base form", "must", "verb"))
        assertEquals(
            WordKind("could", "модальный глагол", "прошедшее время", base = BaseForm("can", "модальный глагол", "перевод")),
            kind("He [[could]] go.", "modal verb", "past tense", "can", "verb"),
        )
        assertEquals(
            WordKind("ging", "глагол", "прошедшее время", base = BaseForm("gehen", "глагол", "перевод")),
            kind("Er [[ging]].", "verb", "past tense", "gehen", "verb", LanguagePair(Language("de"), Language("ru"))),
        )
        assertEquals(
            WordKind("cats", "rzeczownik", "forma", base = BaseForm("cat", "czasownik", "перевод")),
            kind("The [[cats]].", "noun", "plural", "cat", "noun", LanguagePair(Language("en"), Language("pl"))),
        )
        assertNull(ComputerAiService.parseKind("no idea", "a", "a", pair))
        answer("""{"part_of_speech":"verb","form":"base form","base":"unite","base_part_of_speech":"verb"}""")
        assertEquals(WordKind("to unite", "глагол"), service().wordKind("unite", "Readers unite here.", pair))
        assertTrue(server.takeRequest().body!!.utf8().contains("Readers [[unite]] here."))
    }

    private val internet = MockWebServer()
    private var away: Away? = null

    /** The phone is away from home: [server] is the computer as seen from the internet. */
    private fun awayService(finder: ComputerFinder): ComputerAiService {
        computer = Computer("127.0.0.1:1", "gemma")
        away = Away("http://127.0.0.1:${server.port}", "secret")
        return ComputerAiService({ computer }, onMoved = { computer = it }, finder, away = { away }, onAway = { away = it })
    }
    private val strangeWifi = ComputerFinder({ listOf(InetAddress.getByName("127.0.0.1")) }, port = 1)
    private fun ComputerAiService.ask() = runBlocking { chat(listOf(ChatMessage(true, "Кто?")), page, pair).toList().joinToString("") }

    @Test
    fun `away from home the question goes over the internet with the key`() {
        for (finder in listOf(nobody, strangeWifi)) {
            answer("Джон.")
            assertEquals("Джон.", awayService(finder).ask())
            assertEquals("Bearer secret", server.takeRequest().headers["Authorization"])
        }
    }

    @Test
    fun `at home the internet is not used and the key is not sent`() {
        val known = Computer("127.0.0.1:${server.port}", "gemma")
        internet.start()
        answer("Дома.")
        val service = ComputerAiService(
            { known }, {}, ComputerFinder({ listOf(InetAddress.getByName("127.0.0.1")) }, port = 1),
            away = { Away("http://127.0.0.1:${internet.port}", "secret") },
        )
        assertEquals("Дома.", service.ask())
        assertNull(server.takeRequest().headers["Authorization"])
        assertEquals(0, internet.requestCount)
        internet.close()
    }

    @Test
    fun `the computer is on only when it answers now`() = runBlocking {
        fun tags() = server.enqueue(MockResponse(body = """{"models":[{"name":"gemma"}]}"""))
        val distant = awayService(nobody)
        tags()
        assertEquals(Presence.AWAY to listOf("gemma"), distant.presence(search = true))
        assertEquals("Bearer secret", server.takeRequest().headers["Authorization"])
        server.enqueue(MockResponse(code = 502))
        assertEquals("the way to it works, but nobody answers", Presence.OFF, distant.presence(search = true).first)
        away = null
        assertEquals(Presence.OFF, distant.presence(search = true).first)

        val home = ComputerAiService({ Computer("127.0.0.1:${server.port}", "gemma") }, {}, nobody)
        tags()
        assertEquals(Presence.HOME, home.presence(search = false).first)
        server.close()
        assertEquals(Presence.OFF, home.presence(search = true).first)
    }

    @Test
    fun `the reasons of a refusal over the internet are told apart`() {
        val service = awayService(nobody)
        server.enqueue(MockResponse(code = 401))
        assertEquals(AiException.Reason.KEY_REFUSED, reasonOf { service.ask() })
        server.enqueue(MockResponse(code = 502))
        assertEquals(AiException.Reason.COMPUTER_OFF, reasonOf { service.ask() })
    }

    @Test
    fun `the key is taken at home, and only with a protected address`() = runBlocking {
        val service = ComputerAiService(
            { computer }, {}, nobody, away = { away }, onAway = { away = it }, phoneId = { "phone-1" }, pairPort = server.port,
        )
        server.enqueue(MockResponse(code = 403))
        service.pair("127.0.0.1:11434")
        server.enqueue(MockResponse(body = """{"address":"http://reader.example.ts.net","key":"k"}"""))
        service.pair("127.0.0.1:11434")
        assertNull(away)
        server.enqueue(MockResponse(body = """{"address":"https://reader.example.ts.net","key":"k"}"""))
        service.pair("127.0.0.1:11434")
        assertEquals(Away("https://reader.example.ts.net", "k"), away)
        val request = server.takeRequest()
        assertEquals("/pair", request.target)
        assertEquals("phone-1", request.headers["X-LLB-Phone"])
    }

    @Test
    fun `the internet address of the computer is recognised`() {
        for (it in listOf("reader.example.ts.net", "https://reader.example.ts.net/", " HTTPS://Reader.Example.TS.net:443/x")) {
            assertTrue(it, ComputerAiService.isInternetAddress(it))
        }
        for (it in listOf("192.168.1.20", "192.168.1.20:11434", "pc.local", "ts.net.example.com")) {
            assertFalse(it, ComputerAiService.isInternetAddress(it))
        }
    }

    @Test
    fun `without wifi there is no home network`() {
        assertFalse(service(nobody).isInWifi())
        assertTrue(service(strangeWifi).isInWifi())
    }
}
