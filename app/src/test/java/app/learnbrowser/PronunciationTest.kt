package app.learnbrowser

import app.learnbrowser.data.LetterSounds
import app.learnbrowser.data.Pronunciation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PronunciationTest {
    private val letters = LetterSounds(File("src/main/assets/voice/letters.bin").inputStream())
    private val dictionary = mapOf(
        "phone" to "fˈOn", "she" to "ʃi", "you" to "ju", "tube" to "tˈub", "were" to "wɜɹ", "wolf" to "wˈʊlf", "a" to "ə", "don't" to "dˈOnt",
        "forty" to "fˈɔɹɾi", "two" to "tˈu", "cats" to "kˈæts",
    )
    private val voice = Pronunciation(dictionary::containsKey, { asked -> dictionary.filterKeys { it in asked } }, letters)

    @Test
    fun `words of the dictionary go to the engine as they are`() {
        assertTrue(voice.isAllKnown("She don’t phone!"))
        assertFalse(voice.isAllKnown("iPhone"))
        assertFalse(voice.isAllKnown("42 cats"))
    }

    @Test
    fun `names made of known words and letters`() {
        assertEquals("ˈIfˌOn", voice.soundsOf("iPhone"))
        assertEquals("ʃi fˈOn, ə ˈIfˌOn.", voice.soundsOf("She phone, a iPhone."))
        assertEquals("ˈIfˌOnz", voice.soundsOf("iPhone’s"))
        assertEquals("wɜɹwˌʊlf", voice.soundsOf("werewolf"))
        assertEquals("ˈAʧtˌisˌi", voice.soundsOf("HTC"))
        assertEquals("fˈɔɹɾi tˈu kˈæts", voice.soundsOf("42 cats"))
    }

    @Test
    fun `unknown words are read by their letters`() {
        for (word in listOf("Xaden", "Daenerys", "Hermione", "Katniss", "Chloé", "XADEN", "T'Challa", "Rhysand")) {
            val sounds = voice.soundsOf(word)
            assertNotNull(word, sounds)
            assertTrue("$word $sounds", 'ˈ' in sounds!!)
        }
        assertEquals("dˈɛnəɹiz", letters.read("daenerys"))
        assertEquals("kˈætnɪs", letters.read("katniss"))
        assertEquals("tˈɪɹiən", letters.read("tyrion"))
    }

    @Test
    fun `other alphabets and empty texts are left to the phone`() {
        for (text in listOf("кот", "猫", "...", "", "2nd", "'")) assertNull(text, voice.soundsOf(text))
    }

    @Test
    fun `numbers in words`() {
        assertEquals("one thousand nine hundred eighty four", Pronunciation.number(1984).joinToString(" "))
        assertEquals("zero", Pronunciation.number(0).joinToString(" "))
    }
}
