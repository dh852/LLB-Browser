package app.learnbrowser.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.fold
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Which computer and model to use. The address is empty until a computer is found. */
data class Computer(val address: String, val model: String)

/** How to reach the same computer over the internet. Only a phone with the [key] is let in. */
data class Away(val address: String, val key: String)

/**
 * Talks to Ollama, the program that runs the language model on the user's own computer.
 * API: https://github.com/ollama/ollama/blob/main/docs/api.md
 */
class ComputerAiService(
    private val computer: () -> Computer?,
    private val onMoved: (Computer) -> Unit,
    private val finder: ComputerFinder = ComputerFinder(),
    private val away: () -> Away? = { null },
    private val onAway: (Away) -> Unit = {},
    private val phoneId: () -> String = { "" },
    private val pairPort: Int = PAIR_PORT,
    private val background: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AiService {
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        // The first answer waits until the model is loaded from disk into memory.
        .readTimeout(3, TimeUnit.MINUTES)
        .build()
    private val quick = http.newBuilder().readTimeout(3, TimeUnit.SECONDS).build()
    private val distant = http.newBuilder().connectTimeout(10, TimeUnit.SECONDS).build()

    /** The Wi-Fi network in which the computer was not found but answered over the internet. */
    private var foreignNetwork: List<String>? = null
    private var lastPairing = 0L

    /** Names of the models on that computer, or null when there is no Ollama at this address. */
    suspend fun models(address: String): List<String>? = withContext(Dispatchers.IO) {
        val url = url(address, "api/tags") ?: return@withContext null
        try {
            quick.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val models = JSONObject(response.body.string()).getJSONArray("models")
                List(models.length()) { models.getJSONObject(it).getString("name") }
            }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    /** Searches the Wi-Fi network. With [model], only a computer that has this model counts. */
    suspend fun find(model: String? = null): Pair<String, List<String>>? {
        for (address in finder.candidates()) {
            val models = models(address) ?: continue
            if (model == null || model in models) return address to models
        }
        return null
    }

    override suspend fun translateWord(word: String, sentence: String, at: Int, languages: LanguagePair): WordMeaning {
        val messages = JSONArray().system(Prompts.word(languages)).user(Prompts.wordRequest(word, sentence, at))
        val answer = askAnywhere(messages, WORD_FORMAT, search = false)
            .fold("") { all, piece -> all + piece }
        return parseMeaning(answer) ?: throw AiException(AiException.Reason.OTHER)
    }

    override fun explain(
        phrase: String, sentence: String, page: PageContext, talk: List<ChatMessage>, languages: LanguagePair,
    ): Flow<String> {
        val messages = JSONArray().system(Prompts.explain(languages) + "\n\n" + Prompts.page(page))
            .user(Prompts.explainRequest(phrase, sentence))
        // The explanation always stays: the questions are about it.
        (talk.take(1) + talk.drop(1).takeLast(MAX_HISTORY).dropWhile { !it.fromUser }).forEach { messages.add(it) }
        return askOrFind(messages)
    }

    override fun chat(history: List<ChatMessage>, page: PageContext, languages: LanguagePair): Flow<String> {
        val messages = JSONArray().system(Prompts.chat(languages) + "\n\n" + Prompts.page(page))
        history.takeLast(MAX_HISTORY).dropWhile { !it.fromUser }.forEach { messages.add(it) }
        return askOrFind(messages)
    }

    private fun current() = computer() ?: throw AiException(AiException.Reason.NOT_SET_UP)

    private fun askOrFind(messages: JSONArray) = askAnywhere(messages, null, search = true)

    /**
     * At home the computer is asked directly, elsewhere over the internet. Routers give out new addresses
     * now and then, so a silent computer is searched for once.
     */
    private fun askAnywhere(messages: JSONArray, format: JSONObject?, search: Boolean): Flow<String> = flow {
        val known = current()
        val away = away()
        val network = finder.network()
        var started = false

        /** False when the computer did not answer, so that another way can be tried. */
        suspend fun answered(pieces: Flow<String>): Boolean = try {
            pieces.collect { started = true; emit(it) }
            true
        } catch (e: AiException) {
            if (started || e.reason != AiException.Reason.COMPUTER_OFF) throw e
            false
        }

        val off = AiException(AiException.Reason.COMPUTER_OFF)
        if (away != null && (network.isEmpty() || network == foreignNetwork)) {
            if (answered(ask(known, messages, format, away))) return@flow
            if (network.isEmpty()) throw off
            foreignNetwork = null
        }
        if (answered(ask(known, messages, format))) return@flow pairSoon(known.address)
        if (search || away != null) {
            val address = find(known.model)?.first
            if (address != null && address != known.address) {
                val moved = known.copy(address = address)
                onMoved(moved)
                if (answered(ask(moved, messages, format))) return@flow pairSoon(address)
            }
        }
        if (away == null || !answered(ask(known, messages, format, away))) throw off
        foreignNetwork = network
    }

    private fun pairSoon(address: String) {
        val now = System.nanoTime()
        if (lastPairing != 0L && now - lastPairing < TimeUnit.MINUTES.toNanos(1)) return
        lastPairing = now
        background.launch { pair(address) }
    }

    /**
     * Asks the computer at home for its address on the internet and the key. It gives them only in the home network
     * and only to a phone it expects. Nothing happens when the computer is not set up for this.
     */
    suspend fun pair(address: String): Unit = withContext(Dispatchers.IO) {
        val host = url(address, "")?.host ?: return@withContext
        val url = HttpUrl.Builder().scheme("http").host(host).port(pairPort).addPathSegment("pair").build()
        try {
            quick.newCall(Request.Builder().url(url).header("X-LLB-Phone", phoneId()).build()).execute().use { response ->
                if (!response.isSuccessful) return@use
                val answer = JSONObject(response.body.string())
                val given = Away(answer.getString("address").trimEnd('/'), answer.getString("key"))
                if (given.address.toHttpUrlOrNull()?.isHttps == true && given.key.isNotEmpty() && given != away()) onAway(given)
            }
        } catch (_: IOException) {
        } catch (_: JSONException) {
        }
    }

    /** With [away] the question goes over the internet. */
    private fun ask(
        computer: Computer, messages: JSONArray, format: JSONObject? = null, away: Away? = null,
    ): Flow<String> = callbackFlow {
        val url = (if (away != null) "${away.address}/api/chat".toHttpUrlOrNull() else url(computer.address, "api/chat"))
            ?: throw AiException(AiException.Reason.NOT_SET_UP)
        val body = JSONObject()
            .put("model", computer.model)
            .put("messages", messages)
            .put("think", false)
            .put("keep_alive", "2h")
            // The same size in every request: a different one makes Ollama load the model again.
            .put("options", JSONObject().put("num_ctx", CONTEXT_TOKENS).put("temperature", 0.3))
        if (format != null) body.put("format", format)
        val request = Request.Builder().url(url).post(body.toString().toRequestBody(JSON))
        if (away != null) request.header("Authorization", "Bearer ${away.key}")
        val call = (if (away != null) distant else http).newCall(request.build())
        launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw failure(response.code, response.body.string())
                    val source = response.body.source()
                    while (true) {
                        val line = JSONObject(source.readUtf8Line() ?: throw IOException("Answer cut off"))
                        if (line.has("error")) throw failure(500, line.toString())
                        val piece = line.optJSONObject("message")?.optString("content").orEmpty()
                        if (piece.isNotEmpty()) trySendBlocking(piece)
                        if (line.optBoolean("done")) break
                    }
                }
                close()
            } catch (e: IOException) {
                close(AiException(AiException.Reason.COMPUTER_OFF, e))
            } catch (e: JSONException) {
                close(AiException(AiException.Reason.OTHER, e))
            } catch (e: AiException) {
                close(e)
            }
        }
        // Closing the pop-up or the sheet also stops the work on the computer.
        awaitClose { call.cancel() }
    }

    private fun failure(code: Int, body: String) = AiException(
        when {
            code == 404 -> AiException.Reason.NO_MODEL
            code == 401 -> AiException.Reason.KEY_REFUSED
            // The way to the computer is open, but the model is not running on it.
            code == 502 -> AiException.Reason.COMPUTER_OFF
            "memory" in body.lowercase() -> AiException.Reason.NOT_ENOUGH_MEMORY
            else -> AiException.Reason.OTHER
        },
    )

    private fun JSONArray.add(role: String, text: String) = put(JSONObject().put("role", role).put("content", text))
    private fun JSONArray.system(text: String) = add("system", text)
    private fun JSONArray.user(text: String) = add("user", text)
    private fun JSONArray.add(message: ChatMessage) = add(if (message.fromUser) "user" else "assistant", message.text)

    companion object {
        /** Size of the model's working memory. Page text limits in the app are chosen to fit into it. */
        const val CONTEXT_TOKENS = 16_384
        private const val MAX_HISTORY = 10

        /** The same as homePort in pc/gate/main.go. */
        const val PAIR_PORT = 11435
        private val JSON = "application/json".toMediaType()

        private val WORD_FORMAT = JSONObject(
            """{"type":"object","properties":{"dictionary_form":{"type":"string"},"translation":{"type":"string"}},
                "required":["dictionary_form","translation"]}""",
        )

        /** Accepts what a person may type: "192.168.0.5", with a port, or a whole URL. */
        fun normalizeAddress(input: String): String? {
            val text = input.trim().removePrefix("http://").trimEnd('/')
            if (text.isEmpty() || '/' in text) return null
            val withPort = if (Regex(":\\d+$").containsMatchIn(text)) text else "$text:${ComputerFinder.DEFAULT_PORT}"
            return withPort.takeIf { url(it, "") != null }
        }

        private fun url(address: String, path: String): HttpUrl? = "http://$address/$path".toHttpUrlOrNull()

        fun parseMeaning(answer: String): WordMeaning? = try {
            val json = JSONObject(answer)
            WordMeaning(json.getString("dictionary_form").trim(), json.getString("translation").trim())
                .takeIf { it.dictionaryForm.isNotEmpty() && it.translation.isNotEmpty() }
        } catch (_: JSONException) {
            null
        }
    }
}
