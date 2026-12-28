package app.learnbrowser

import app.learnbrowser.data.Language
import app.learnbrowser.data.Languages
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LanguagesTest {
    @Test
    fun `native language comes from the system`() {
        assertEquals("uk", Languages.ofSystem(Locale.forLanguageTag("uk-UA")).code)
        assertEquals("ru", Languages.ofSystem(Locale.forLanguageTag("ru-RU")).code)
        assertEquals("he", Languages.ofSystem(Locale.forLanguageTag("iw-IL")).code)
        assertEquals("en", Languages.ofSystem(Locale.forLanguageTag("zu-ZA")).code)
    }

    @Test
    fun `suggested target differs from native`() {
        assertEquals("en", Languages.suggestedTarget(Language("ru")).code)
        assertEquals("es", Languages.suggestedTarget(Language("en")).code)
    }
}
