package app.learnbrowser

import app.learnbrowser.data.Language
import app.learnbrowser.data.PhoneVoice
import app.learnbrowser.data.Progress
import app.learnbrowser.data.Recall
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressTest {
    @Test
    fun `pauses grow while the word is remembered and start over when it is not`() {
        var progress = Progress()
        var today = 100L
        val pauses = List(8) {
            progress = progress.after(Recall.GOOD, today)
            (progress.due - today).also { pause -> today += pause }
        }
        assertEquals(listOf<Long>(1, 3, 7, 16, 35, 90, 90, 90), pauses)
        progress = progress.after(Recall.AGAIN, today)
        assertEquals(Progress(0, today), progress)
        assertEquals(today + 1, progress.after(Recall.GOOD, today).due)
        assertEquals(today + 3, progress.after(Recall.EASY, today).due)
        assertEquals(7, progress.after(Recall.EASY, today).daysAfter(Recall.GOOD))
    }

    @Test
    fun `the voice gets full words and the language codes Android knows`() {
        assertEquals("stressed about something", PhoneVoice.spoken("stressed about sth", Language("en")))
        assertEquals("sb", PhoneVoice.spoken("sb", Language("de")))
        assertEquals("nb", PhoneVoice.localeOf(Language("no")).language)
    }
}
