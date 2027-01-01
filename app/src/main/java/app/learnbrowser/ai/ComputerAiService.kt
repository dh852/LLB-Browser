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

/** Where the computer answers from. */
enum class Presence { HOME, AWAY, OFF }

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
    private val quickDistant = distant.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    /** The Wi-Fi network in which the computer was not found but answered over the internet. */
    private var foreignNetwork: List<String>? = null
    private var lastPairing = 0L

    /** Names of the models on that computer, or null when there is no Ollama at this address. */
    suspend fun models(address: String): List<String>? = url(address, "api/tags")?.let { models(quick, Request.Builder().url(it)) }

    private suspend fun models(client: OkHttpClient, request: Request.Builder): List<String>? = withContext(Dispatchers.IO) {
        try {
            client.newCall(request.build()).execute().use { response ->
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

    /** Whether the computer answers right now, and with which models. [search] also looks for it at other addresses. */
    suspend fun presence(search: Boolean): Pair<Presence, List<String>> {
        val known = computer() ?: return Presence.OFF to emptyList()
        // Asked without Wi-Fi too: a VPN or the phone's own hotspot can hide the home network from the app.
        models(known.address)?.let { return Presence.HOME to it }
        if (search) find(known.model)?.let { (address, models) ->
            onMoved(known.copy(address = address))
            return Presence.HOME to models
        }
        val away = away() ?: return Presence.OFF to emptyList()
        val url = "${away.address}/api/tags".toHttpUrlOrNull() ?: return Presence.OFF to emptyList()
        val models = models(quickDistant, Request.Builder().url(url).header("Authorization", "Bearer ${away.key}"))
        return if (models == null) Presence.OFF to emptyList() else Presence.AWAY to models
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
        return parseMeaning(answer, word, sentence, at) ?: throw AiException(AiException.Reason.OTHER)
    }

    override suspend fun translatePhrase(phrase: String, sentence: String, page: PageContext, languages: LanguagePair): String {
        val messages = JSONArray().system(Prompts.phrase(languages) + "\n\n" + Prompts.page(page))
            .user(Prompts.explainRequest(phrase, sentence))
        return askOrFind(messages).fold("") { all, piece -> all + piece }.trim().ifEmpty { throw AiException(AiException.Reason.OTHER) }
    }

    override suspend fun wordKind(phrase: String, sentence: String, languages: LanguagePair): WordKind? {
        val messages = JSONArray().system(Prompts.kind(languages))
            .user(Prompts.wordRequest(phrase, sentence, sentence.indexOf(phrase)))
        val answer = askAnywhere(messages, kindFormat(named = !PartOfSpeech.hasNames(languages.native)), search = true).fold("") { all, piece -> all + piece }
        return parseKind(answer, phrase, sentence, languages)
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

    fun isInWifi() = finder.network().isNotEmpty()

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
            """{"type":"object","properties":{"dictionary_form":{"type":"string"},
                "dictionary_translation":{"type":"string"},"translation":{"type":"string"}},
                "required":["dictionary_form","dictionary_translation","translation"]}""",
        )

        private val PARTS = PartOfSpeech.entries.joinToString { "\"${it.code}\"" }
        private val FORMS = WordForm.entries.joinToString { "\"${it.code}\"" }

        private fun kindFormat(named: Boolean): JSONObject {
            val fields = listOf(
                "part_of_speech" to """{"type":"string","enum":[$PARTS]}""", "part_of_speech_name" to TEXT,
                "form" to """{"type":"string","enum":[$FORMS]}""", "form_name" to TEXT, "base" to TEXT,
                "base_part_of_speech" to """{"type":"string","enum":[$PARTS]}""", "base_part_of_speech_name" to TEXT, "base_translation" to TEXT,
            ).filter { named || !it.first.endsWith("_name") }
            return JSONObject(
                """{"type":"object","properties":{${fields.joinToString { "\"${it.first}\":${it.second}" }}},
                    "required":[${fields.joinToString { "\"${it.first}\"" }}]}""",
            )
        }
        private const val TEXT = """{"type":"string"}"""

        private val ENGLISH_MODALS = setOf("can", "could", "may", "might", "must", "shall", "should", "will", "would", "ought")

        /** Accepts what a person may type: "192.168.0.5", with a port, or a whole URL. */
        fun normalizeAddress(input: String): String? {
            val text = input.trim().removePrefix("http://").trimEnd('/')
            if (text.isEmpty() || '/' in text) return null
            val withPort = if (Regex(":\\d+$").containsMatchIn(text)) text else "$text:${ComputerFinder.DEFAULT_PORT}"
            return withPort.takeIf { url(it, "") != null }
        }

        /** The address that Tailscale gives to the computer. */
        fun isInternetAddress(input: String) =
            input.trim().lowercase().substringAfter("://").substringBefore('/').substringBefore(':').trimEnd('.').endsWith(".ts.net")

        private val PLACEHOLDERS = setOf("sth", "sb", "something", "somebody", "someone", "do", "one's", "oneself")

        /**
         * The phrase [form] as it stands around the tapped word: "figured it out" for "figure out". One of its words may
         * be in another form, and up to two other words may stand inside. Null when it is not found.
         */
        fun phraseInText(form: String, sentence: String, at: Int): String? {
            val parts = form.lowercase().split(Regex("\\s+")).let { all -> all.filter { it !in PLACEHOLDERS }.ifEmpty { all } }
            val words = Regex("[\\p{L}\\p{M}\\p{N}'’-]+").findAll(sentence).toList()
            val tapped = words.indexOfFirst { at in it.range }
            if (tapped < 0) return null
            var best: IntRange? = null
            var bestScore = Int.MAX_VALUE
            for (first in (tapped - parts.size - 1).coerceAtLeast(0)..tapped) {
                for (last in maxOf(tapped, first + parts.size - 1)..minOf(first + parts.size + 1, words.lastIndex)) {
                    val inside = words.subList(first, last + 1).map { it.value.lowercase() }
                    val changed = parts.count { it !in inside }
                    // The changed word must be there too: "gave up", not just "up", and next to nothing else.
                    val edges = listOf(parts.first() == inside.first(), parts.last() == inside.last()).count { !it }
                    if (changed > 1 || edges > changed) continue
                    // "figured" looks like "figure", "it" does not. Not required, because of "went" and "was".
                    val missing = parts.firstOrNull { it !in inside }
                    val alike = missing == null || inside.any { it !in parts && it.first() == missing.first() }
                    val score = changed * 10 + inside.size + if (alike) 0 else 5
                    if (score < bestScore) { best = first..last; bestScore = score }
                }
            }
            return best?.let { sentence.substring(words[it.first].range.first, words[it.last].range.last + 1) }
        }

        private fun url(address: String, path: String): HttpUrl? = "http://$address/$path".toHttpUrlOrNull()

        fun parseKind(answer: String, phrase: String, sentence: String, languages: LanguagePair): WordKind? = try {
            val json = JSONObject(answer)
            fun text(name: String) = json.optString(name).replace("[[", "").replace("]]", "").trim()
            val isEnglish = languages.target.code == "en"
            val base = text("base").let { if (isEnglish) it.removePrefix("to ") else it }
            // The model calls "must" a verb, but there is no "to must".
            val isModal = isEnglish && base.lowercase() in ENGLISH_MODALS

            /** The part of speech and its name. */
            fun part(field: String): Pair<PartOfSpeech?, String> {
                val part = PartOfSpeech.entries.firstOrNull { it.code == text(field) }.let { if (isModal && it == PartOfSpeech.VERB) PartOfSpeech.MODAL_VERB else it }
                return part to (part?.name(languages.native) ?: text("${field}_name").lowercase())
            }

            /** English dictionaries for learners write "to unite", but "can" has no such form. */
            fun head(word: String, part: PartOfSpeech?) =
                if (isEnglish && (part == PartOfSpeech.VERB || part == PartOfSpeech.PHRASAL_VERB)) "to $word" else word

            val (here, name) = part("part_of_speech")
            val (basePart, baseName) = part("base_part_of_speech")
            val form = WordForm.entries.firstOrNull { it.code == text("form") }
            val isBase = base.isEmpty() || base.equals(phrase, ignoreCase = true) || baseName.isEmpty()
            // An adjective like "united" is not a tense, and in English the list has every form.
            val isVerbForm = form in VERB_FORMS
            val formName = when {
                form == null || form == WordForm.BASE || isBase && isVerbForm || isVerbForm && here == PartOfSpeech.ADJECTIVE -> null
                form == WordForm.OTHER -> text("form_name").lowercase().takeUnless { isEnglish || isBase }
                else -> form.name(languages.native) ?: text("form_name").lowercase()
            }?.ifEmpty { null }
            if (name.isEmpty()) null else WordKind(
                if (isBase && formName == null) head(phrase, here) else phrase, name, formName, longerWord(phrase, sentence),
                if (isBase) null else BaseForm(head(base, basePart), baseName, text("base_translation")),
            )
        } catch (_: JSONException) {
            null
        }

        private val VERB_FORMS = setOf(WordForm.PAST, WordForm.PAST_PARTICIPLE, WordForm.PRESENT_PARTICIPLE, WordForm.GERUND, WordForm.THIRD_PERSON)

        /** "life-altering" for "altering", or null when the word stands by itself. */
        private fun longerWord(phrase: String, sentence: String): String? = Regex("[\\p{L}\\p{M}\\p{N}'’]+(?:-[\\p{L}\\p{M}\\p{N}'’]+)+").findAll(sentence)
            .map { it.value }.firstOrNull { whole -> !whole.equals(phrase, ignoreCase = true) && whole.split('-').any { it.equals(phrase, ignoreCase = true) } }

        /** [at] is where the tapped word starts in the sentence. */
        fun parseMeaning(answer: String, word: String, sentence: String, at: Int): WordMeaning? = try {
            val json = JSONObject(answer)
            fun text(name: String) = json.optString(name).replace("[[", "").replace("]]", "").trim()
            val form = text("dictionary_form")
            val base = text("dictionary_translation")
            val inText = if (form.any { it.isWhitespace() }) phraseInText(form, sentence, at) else word
            val translation = text("translation").ifEmpty { base }
            WordMeaning(inText ?: form, if (inText == null) base.ifEmpty { translation } else translation, form, base.ifEmpty { translation })
                .takeIf { form.isNotEmpty() && translation.isNotEmpty() }
        } catch (_: JSONException) {
            null
        }
    }
}
