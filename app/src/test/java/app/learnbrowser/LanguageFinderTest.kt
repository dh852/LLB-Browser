package app.learnbrowser

import app.learnbrowser.data.Language
import app.learnbrowser.data.LanguageFinder
import app.learnbrowser.data.LanguageGuess
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LanguageFinderTest {
    private val likely = listOf(Language("en"), Language("ru"))

    private suspend fun find(text: String, vararg guesses: Pair<String, Float>, around: String? = null) =
        LanguageFinder { guesses.map { LanguageGuess(Language(it.first), it.second) } }
            .find(text, Language("en"), likely, listOfNotNull(around?.let(::Language))).run { language.code + if (isSure) "!" else "" }

    @Test
    fun `the words count more than what the page says, and neighbours help short texts`() = runTest {
        assertEquals("es!", find("Katara mantuvo su sonrisa y abrazo a la mujer de su lado", "es" to 0.8f, "en" to 0.1f))
        assertEquals("es", find("Está rió un poco antes de contestar.", "es" to 0.7f))
        assertEquals("es", find("¿Qué haré?", "gl" to 0.6f, "es" to 0.3f, around = "es"))
        assertEquals("en", find("Community", "en" to 0.6f, "it" to 0.3f, around = "es"))
        assertEquals("es", find("Tenzin", around = "es"))
        assertEquals("en", find("Tenzin", "tr" to 0.9f))
        assertEquals("ja!", find("彼は道を見た。", "ja" to 0.9f))
        // Letters of another kind than the guess.
        assertEquals("ru", find("Привет", "el" to 0.9f, around = "es"))
    }

    @Test
    fun `without the detector the letters are left`() = runTest {
        val broken = LanguageFinder { throw IllegalStateException() }
        assertEquals(Language("uk"), broken.find("Це їхній дім.", Language("ru"), likely).language)
    }
}
