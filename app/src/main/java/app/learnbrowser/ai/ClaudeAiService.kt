package app.learnbrowser.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.helpers.BetaMessageAccumulator
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.fold

/** Calls Claude with the key from the settings. */
class ClaudeAiService(
    private val apiKey: () -> String,
    private val model: () -> String,
    private val baseUrl: String? = null,
) : AiService {
    private var cached: Pair<String, AnthropicClient>? = null

    @Synchronized
    private fun client(): AnthropicClient {
        val key = apiKey()
        if (key.isBlank()) throw AiException(AiException.Reason.NO_KEY)
        cached?.let { (usedKey, client) -> if (usedKey == key) return client }
        return AnthropicOkHttpClient.builder().apiKey(key)
            .apply { baseUrl?.let(::baseUrl) }
            .build().also { cached = key to it }
    }

    override suspend fun translateWord(word: String, sentence: String, languages: LanguagePair): WordMeaning {
        val answer = answer(
            request(Prompts.word(languages), BetaOutputConfig.Effort.LOW)
                .addUserMessage(Prompts.wordRequest(word, sentence)),
        ).fold("") { all, piece -> all + piece }
        return parseMeaning(answer) ?: throw AiException(AiException.Reason.OTHER)
    }

    override fun explain(phrase: String, sentence: String, page: PageContext, languages: LanguagePair) = answer(
        request(Prompts.explain(languages), BetaOutputConfig.Effort.LOW, page)
            .addUserMessage(Prompts.explainRequest(phrase, sentence)),
    )

    override fun chat(history: List<ChatMessage>, page: PageContext, languages: LanguagePair): Flow<String> {
        val request = request(Prompts.chat(languages), BetaOutputConfig.Effort.MEDIUM, page)
        for (message in history) {
            if (message.fromUser) request.addUserMessage(message.text) else request.addAssistantMessage(message.text)
        }
        return answer(request)
    }

    private fun request(
        instructions: String,
        effort: BetaOutputConfig.Effort,
        page: PageContext? = null,
    ): MessageCreateParams.Builder {
        val system = buildList {
            add(BetaTextBlockParam.builder().text(instructions).build())
            // Cached, so follow-up questions about the same text are cheaper and faster.
            page?.let {
                add(
                    BetaTextBlockParam.builder().text(Prompts.page(it))
                        .cacheControl(BetaCacheControlEphemeral.builder().build()).build(),
                )
            }
        }
        val model = model()
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(MAX_TOKENS)
            .outputConfig(BetaOutputConfig.builder().effort(effort).build())
            .systemOfBetaTextBlockParams(system)
        // If safety filters stop an answer by mistake, the API retries it on another model.
        if (!model.startsWith("claude-haiku")) {
            builder.fallbacksDefault().addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
        }
        return builder
    }

    private fun answer(request: MessageCreateParams.Builder): Flow<String> = flow {
        val accumulator = BetaMessageAccumulator.create()
        client().beta().messages().createStreaming(request.build()).use { response ->
            for (event in response.stream()) {
                accumulator.accumulate(event)
                val text = event.contentBlockDelta().flatMap { it.delta().text() }
                if (text.isPresent) emit(text.get().text())
            }
        }
        if (accumulator.message().stopReason().orElse(null) == BetaStopReason.REFUSAL) {
            throw AiException(AiException.Reason.REFUSED)
        }
    }.catch { throw if (it is AnthropicException) AiException(reasonOf(it), it) else it }
        .flowOn(Dispatchers.IO)

    private fun reasonOf(e: AnthropicException) = when (e) {
        is UnauthorizedException, is PermissionDeniedException -> AiException.Reason.BAD_KEY
        is RateLimitException -> AiException.Reason.NO_CREDIT_OR_LIMIT
        is AnthropicIoException -> AiException.Reason.OFFLINE
        else -> AiException.Reason.OTHER
    }

    companion object {
        private const val MAX_TOKENS = 16_000L

        fun parseMeaning(answer: String): WordMeaning? {
            val lines = answer.lines()
                .map { it.trim().removePrefix("1.").removePrefix("2.").trim() }
                .filter { it.isNotEmpty() }
            return if (lines.size == 2) WordMeaning(lines[0], lines[1]) else null
        }
    }
}
