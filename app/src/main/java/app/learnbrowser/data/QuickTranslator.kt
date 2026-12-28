package app.learnbrowser.data

import app.learnbrowser.ai.LanguagePair
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

/**
 * Instant word translation on the phone: free, works offline, needs no key.
 * It translates the word on its own, without looking at the sentence.
 */
interface QuickTranslator {
    /** Downloads the language packs if they are not on the phone yet (about 30 MB each). */
    suspend fun prepare(languages: LanguagePair)
    suspend fun translate(text: String, languages: LanguagePair): String
}

class MlKitTranslator : QuickTranslator {
    private var current: Pair<LanguagePair, Translator>? = null

    override suspend fun prepare(languages: LanguagePair) {
        translator(languages).downloadModelIfNeeded().await()
    }

    override suspend fun translate(text: String, languages: LanguagePair): String {
        if (languages.target == languages.native) return text
        val translator = translator(languages)
        translator.downloadModelIfNeeded().await()
        return translator.translate(text).await()
    }

    @Synchronized
    private fun translator(languages: LanguagePair): Translator {
        current?.let { (pair, translator) ->
            if (pair == languages) return translator
            translator.close()
        }
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(requireNotNull(TranslateLanguage.fromLanguageTag(languages.target.code)))
            .setTargetLanguage(requireNotNull(TranslateLanguage.fromLanguageTag(languages.native.code)))
            .build()
        return Translation.getClient(options).also { current = languages to it }
    }
}
