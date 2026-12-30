package app.learnbrowser.data

import android.util.Log
import app.learnbrowser.aloud.CYRILLIC
import app.learnbrowser.aloud.OWN_LETTERS
import app.learnbrowser.aloud.languageOf
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** [confidence] is from 0 to 1. */
data class LanguageGuess(val language: Language, val confidence: Float)

/** [isSure] when the text itself shows the language, not what is around it. */
data class FoundLanguage(val language: Language, val isSure: Boolean)

/** Tells the language of a text by its words. Short texts are often alike in many languages, so there the neighbours count. */
class LanguageFinder(private val guess: suspend (String) -> List<LanguageGuess> = MlKitGuesses()::of) {
    /**
     * @param page what the page says about itself, which can be wrong
     * @param around the languages of the texts nearby, the closest first
     */
    suspend fun find(text: String, page: Language?, likely: List<Language>, around: List<Language> = emptyList()): FoundLanguage {
        val letters = text.count { it.isLetter() }
        val cyrillic = text.count { it in '\u0400'..'\u04FF' }
        val latin = text.count { it.isLetter() && (it < '\u0250' || it in '\u1E00'..'\u1EFF') }
        fun fits(language: Language) = when (maxOf(cyrillic, latin, letters - cyrillic - latin)) {
            cyrillic -> language.code in CYRILLIC
            latin -> language.code !in CYRILLIC && language.code !in OWN_LETTERS
            else -> language.code in OWN_LETTERS
        }
        val guesses = if (letters == 0) emptyList() else guesses(text).filter { fits(it.language) }.sortedByDescending { it.confidence }
        val best = guesses.firstOrNull()
        // Letters that few languages have, such as Japanese ones, say enough in a short text too.
        val isEnough = letters >= LONG || best != null && best.language.code in OWN_LETTERS
        if (best != null && (isEnough && best.confidence >= 0.5f || letters >= MIDDLE && best.confidence >= 0.9f)) return FoundLanguage(best.language, true)
        val near = (around + listOfNotNull(page) + likely).filter(::fits)
        val language = guesses.firstOrNull { it.language in near && it.confidence >= 0.1f }?.language
            ?: around.firstOrNull(::fits) ?: best?.takeIf { letters >= SHORT && it.confidence >= 0.5f }?.language ?: languageOf(text, page, likely)
        return FoundLanguage(language, false)
    }

    private suspend fun guesses(text: String) = try {
        guess(text)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("LanguageFinder", e)
        emptyList()
    }

    private companion object {
        const val LONG = 40
        const val MIDDLE = 20
        const val SHORT = 12
    }
}

/** Works on the phone, without a connection. */
private class MlKitGuesses {
    private val client by lazy {
        LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.05f).build())
    }

    suspend fun of(text: String): List<LanguageGuess> = client.identifyPossibleLanguages(text).await().mapNotNull { one ->
        Languages.ofTag(one.languageTag)?.let { LanguageGuess(it, one.confidence) }
    }
}
