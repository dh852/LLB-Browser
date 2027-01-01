package app.learnbrowser.ai

import app.learnbrowser.data.Language
import kotlinx.coroutines.flow.Flow

data class LanguagePair(val target: Language, val native: Language)

/** Text of the page the user has already seen. Never holds text below the screen. */
data class PageContext(val title: String, val text: String, val truncated: Boolean)

/**
 * @param inText the word as it stands in the text, or the whole phrase it belongs to; [translation] is in the same form
 * @param dictionaryForm what is learned and shown on cards, with its own translation
 */
data class WordMeaning(
    val inText: String, val translation: String, val dictionaryForm: String = inText, val dictionaryTranslation: String = translation,
)

/**
 * What stands under the word in the explanation. The word of the text and the one it comes from can be different
 * parts of speech, so each has its own.
 * @param word as in the text; a verb that is in its dictionary form gets "to"
 * @param form the grammatical form, such as "прошедшее время"
 * @param within the longer word it is a part of: "life-altering"
 * @param base null when the word is in its dictionary form already
 */
data class WordKind(
    val word: String, val partOfSpeech: String, val form: String? = null, val within: String? = null, val base: BaseForm? = null,
)

/** "to alter", "глагол" and "изменять". */
data class BaseForm(val word: String, val partOfSpeech: String, val translation: String)

data class ChatMessage(val fromUser: Boolean, val text: String)

/**
 * Everything the app needs from AI. Answers come from a model on the
 * user's own computer; a server, if there is one later, would be a second implementation.
 */
interface AiService {
    /** [at] is where the word starts in the sentence. */
    suspend fun translateWord(word: String, sentence: String, at: Int, languages: LanguagePair): WordMeaning

    /** A selected phrase, or several sentences, with the meaning it has in this place of the page. */
    suspend fun translatePhrase(phrase: String, sentence: String, page: PageContext, languages: LanguagePair): String

    /** Null when the model gives no usable answer. */
    suspend fun wordKind(phrase: String, sentence: String, languages: LanguagePair): WordKind?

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
