package app.learnbrowser

import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.data.Grade
import app.learnbrowser.data.PhoneEar
import app.learnbrowser.data.SoundMatch
import app.learnbrowser.data.SpeechCut
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SoundMatchTest {
    private val ear = PhoneEar(ApplicationProvider.getApplicationContext())
    private fun grade(phrase: String, heard: String) = SoundMatch.grade(ear.soundsOf(phrase), heard.split(' '))

    /** What the model heard in recordings. */
    @Test
    fun `words get the colour they deserve`() {
        assertEquals(Grade.GOOD, grade("compassion", "K AH0 M P AE1 SH AH0 N"))
        assertEquals(Grade.GOOD, grade("vengeance", "V EH1 N JH AH0 N Z"))
        assertEquals(Grade.FAIR, grade("thought", "S AO1 T"))
        assertEquals(Grade.FAIR, grade("world", "V AO1 L D"))
        assertEquals(Grade.POOR, grade("compassion", "K AH1 M B AY1 T IH1 W AA1 NG"))
        assertEquals(Grade.POOR, grade("physique", "P AH0 HH IH1 S IH0 K V EH1"))
        assertEquals(Grade.POOR, grade("night", "N IH1 G HH T"))
    }

    @Test
    fun `all ways to say a word count`() {
        assertEquals(Grade.GOOD, grade("read", "R IY1 D"))
        assertEquals(Grade.GOOD, grade("read", "R EH1 D"))
        assertEquals("British", Grade.GOOD, grade("heart", "HH AA1 T"))
        assertEquals(Grade.GOOD, grade("gave up", "G EY1 V AH1 P"))
        assertEquals("a name that is in no dictionary", listOf("Z", "AE1", "D", "AH0", "N"), ear.soundsOf("Xaden").single())
        assertEquals("Z", ear.soundsOf("Xaden’s").single().last())
    }

    @Test
    fun `the recording ends after the word, or when nobody speaks`() {
        fun SpeechCut.add(ms: Int, loud: Float) = repeat(ms / 50) { add(FloatArray(800) { i -> loud * sin(i * 0.3f) }, 800) }
        val word = SpeechCut(16_000)
        word.add(600, 0.002f)
        word.add(50, 0.2f)
        assertFalse("a click", word.hasSpeech)
        word.add(500, 0.002f)
        word.add(500, 0.1f)
        assertTrue(word.hasSpeech && !word.isOver)
        word.add(900, 0.002f)
        assertTrue(word.isOver)
        val silence = SpeechCut(16_000)
        silence.add(4_900, 0.002f)
        assertFalse(silence.isOver)
        silence.add(300, 0.002f)
        assertTrue(silence.isOver && !silence.hasSpeech)
        assertFalse(silence.isDead)
    }

    @Test
    fun `a word said at once and a quiet word are heard too`() {
        fun SpeechCut.add(ms: Int, loud: Float) = repeat(ms / 50) { add(FloatArray(800) { i -> loud * sin(i * 0.3f) }, 800) }
        for (loud in listOf(0.1f, 0.004f)) {
            val cut = SpeechCut(16_000)
            cut.add(350, loud)
            cut.add(900, loud / 15)
            assertTrue("$cut", cut.hasSpeech && cut.isOver)
            assertEquals("the word and 0.3 s after it", 800 * 13, cut.cut(FloatArray(800 * 25)).size)
        }
        val off = SpeechCut(16_000)
        off.add(1_000, 0f)
        assertTrue(off.isDead)
    }
}
