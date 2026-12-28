package app.learnbrowser

import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.ChatMessage
import app.learnbrowser.ai.ClaudeAiService
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.ai.PageContext
import app.learnbrowser.ai.WordMeaning
import app.learnbrowser.data.Language
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Checks the requests and the reading of answers against a local stand-in for the Claude API. */
class ClaudeAiServiceTest {
    private val server = MockWebServer()
    private val pair = LanguagePair(target = Language("en"), native = Language("ru"))
    private val page = PageContext("Story", "He opened the door.", truncated = false)

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun service(key: String = "test-key", model: String = "claude-opus-5-6") =
        ClaudeAiService({ key }, { model }, server.url("/").toString())

    private fun answer(vararg pieces: String, stop: String = "end_turn") {
        val events = buildList {
            add("message_start" to """{"type":"message_start","message":{"id":"m","type":"message","role":"assistant","model":"claude-opus-5-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1}}}""")
            add("content_block_start" to """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
            pieces.forEach { add("content_block_delta" to """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$it"}}""") }
            add("content_block_stop" to """{"type":"content_block_stop","index":0}""")
            add("message_delta" to """{"type":"message_delta","delta":{"stop_reason":"$stop","stop_sequence":null},"usage":{"output_tokens":5}}""")
            add("message_stop" to """{"type":"message_stop"}""")
        }
        server.enqueue(
            MockResponse.Builder().setHeader("content-type", "text/event-stream")
                .body(events.joinToString("") { (name, data) -> "event: $name\ndata: $data\n\n" }).build(),
        )
    }

    private fun reasonOf(block: suspend () -> Unit): AiException.Reason? = try {
        runBlocking { block() }
        null
    } catch (e: AiException) {
        e.reason
    }

    @Test
    fun `word comes back with dictionary form and translation`() = runBlocking {
        answer("stressed about sth", "\\nнапряжённый")
        val meaning = service().translateWord("stressed", "Do you feel stressed about work?", pair)
        assertEquals(WordMeaning("stressed about sth", "напряжённый"), meaning)
        val request = server.takeRequest()
        val body = request.body!!.utf8()
        assertTrue(request.target.startsWith("/v1/messages"))
        assertTrue(body.contains("Do you feel stressed about work?"))
        assertTrue(body.contains("Russian"))
    }

    @Test
    fun `chat streams pieces and sends history with the read text`() = runBlocking {
        answer("Он ", "ушёл.")
        val history = listOf(ChatMessage(true, "Кто это?"), ChatMessage(false, "Джон."), ChatMessage(true, "Где он?"))
        assertEquals(listOf("Он ", "ушёл."), service().chat(history, page, pair).toList())
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("He opened the door."))
        assertTrue(body.contains("Джон."))
        assertTrue(body.contains("\"fallbacks\":\"default\""))
        assertTrue(body.contains("cache_control"))
    }

    @Test
    fun `Haiku requests carry no fallbacks`() = runBlocking {
        answer("ok")
        service(model = "claude-haiku-5-5").explain("door", "He opened the door.", page, pair).toList()
        assertFalse(server.takeRequest().body!!.utf8().contains("fallbacks"))
    }

    @Test
    fun `problems get their own reasons`() {
        assertEquals(AiException.Reason.NO_KEY, reasonOf { service(key = "").explain("a", "a", page, pair).toList() })
        server.enqueue(MockResponse(code = 401, body = """{"type":"error","error":{"type":"authentication_error","message":"bad"}}"""))
        assertEquals(AiException.Reason.BAD_KEY, reasonOf { service().explain("a", "a", page, pair).toList() })
        answer(stop = "refusal")
        assertEquals(AiException.Reason.REFUSED, reasonOf { service().explain("a", "a", page, pair).toList() })
        server.close()
        assertEquals(AiException.Reason.OFFLINE, reasonOf { service().explain("a", "a", page, pair).toList() })
    }

    @Test
    fun `answers in another shape are not shown as a translation`() {
        assertEquals(WordMeaning("give up", "сдаться"), ClaudeAiService.parseMeaning("1. give up\n2. сдаться\n"))
        assertNull(ClaudeAiService.parseMeaning("I am not sure."))
    }
}
