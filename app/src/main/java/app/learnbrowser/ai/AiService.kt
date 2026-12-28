package app.learnbrowser.ai

import app.learnbrowser.data.Language
import kotlinx.coroutines.flow.Flow

data class LanguagePair(val target: Language, val native: Language)

/** Text of the page the user has already seen. Never holds text below the screen. */
data class PageContext(val title: String, val text: String, val truncated: Boolean)

/** Dictionary form of the tapped word or its set phrase, and its meaning in this sentence. */
data class WordMeaning(val dictionaryForm: String, val translation: String)

data class ChatMessage(val fromUser: Boolean, val text: String)

/**
 * Everything the app needs from AI. Now it talks to Claude directly with the user's key;
 * when the project has a server, a second implementation of this interface replaces that.
 */
interface AiService {
    suspend fun translateWord(word: String, sentence: String, languages: LanguagePair): WordMeaning

    /** Emits the growing answer piece by piece. */
    fun explain(phrase: String, sentence: String, page: PageContext, languages: LanguagePair): Flow<String>

    /** Emits the growing answer to the last message of [history] piece by piece. */
    fun chat(history: List<ChatMessage>, page: PageContext, languages: LanguagePair): Flow<String>
}

class AiException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { NO_KEY, BAD_KEY, NO_CREDIT_OR_LIMIT, OFFLINE, REFUSED, OTHER }
}
