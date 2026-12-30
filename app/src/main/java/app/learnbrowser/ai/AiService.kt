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
 * Everything the app needs from AI. Answers come from a model on the
 * user's own computer; a server, if there is one later, would be a second implementation.
 */
interface AiService {
    /** [at] is where the word starts in the sentence. */
    suspend fun translateWord(word: String, sentence: String, at: Int, languages: LanguagePair): WordMeaning

    /**
     * Emits the growing answer piece by piece. [talk] is empty for the explanation itself; later it
     * holds that explanation and what followed, and the answer is to its last message.
     */
    fun explain(
        phrase: String, sentence: String, page: PageContext, talk: List<ChatMessage>, languages: LanguagePair,
    ): Flow<String>

    /** Emits the growing answer to the last message of [history] piece by piece. */
    fun chat(history: List<ChatMessage>, page: PageContext, languages: LanguagePair): Flow<String>
}

class AiException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { NOT_SET_UP, COMPUTER_OFF, NO_MODEL, NOT_ENOUGH_MEMORY, KEY_REFUSED, OTHER }
}
