package app.learnbrowser

import app.learnbrowser.aloud.AloudPlace
import app.learnbrowser.aloud.AloudText
import app.learnbrowser.aloud.Output
import app.learnbrowser.aloud.ReadAloud
import app.learnbrowser.aloud.Sound
import app.learnbrowser.aloud.guessMarks
import app.learnbrowser.aloud.languageOf
import app.learnbrowser.aloud.readWav
import app.learnbrowser.data.Language
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
class ReadAloudTest {
    private val rate = 100
    private val made = mutableListOf<String>()
    /** Piece, start in seconds and speed of everything that was played. */
    private val played = mutableListOf<Triple<Int, Float, Float>>()
    private val places = mutableListOf<AloudPlace>()

    /** Every piece sounds for ten seconds. */
    private fun TestScope.reader(more: suspend () -> AloudText? = { null }, make: (String) -> Boolean = { true }) = ReadAloud(
        backgroundScope, StandardTestDispatcher(testScheduler),
        Output { sound, from, speed, onPosition ->
            played += Triple(sound.marks.single().at.let { sound.samples[0].toInt() }, from / rate.toFloat(), speed)
            var at = from
            while (at < sound.samples.size) {
                onPosition(at)
                delay((100 / speed).toLong())
                at += rate / 10
            }
        },
        make = { text, _ ->
            made += text
            delay(100)
            if (make(text)) Sound(ShortArray(10 * rate) { text.last().digitToInt().toShort() }, rate, guessMarks("word", 10 * rate)) else null
        },
        onPlace = { places += it }, more = more,
    )

    private fun text(count: Int, first: Int = 0) =
        AloudText("Book", List(count) { "Piece number $it" }, setOf(count - 1), first, Language("en"))

    @Test
    fun readsToTheEndAndMakesTheNextPiecesInAdvance() = runTest {
        val reader = reader()
        reader.start(text(3, first = 1), 1f)
        advanceTimeBy(1_000)
        assertEquals(listOf("Piece number 1", "Piece number 2"), made)
        assertTrue(places.any { it.piece == 1 && it.end == 4 })
        advanceTimeBy(30_000)
        assertEquals(listOf(1, 2), played.map { it.first })
        assertEquals(false, reader.state.value?.isPlaying)
    }

    @Test
    fun aWordInTheMiddleOfAPieceIsReadFromItsVeryStart() = runTest {
        val reader = reader()
        reader.start(text(4), 1f)
        advanceTimeBy(5_000)
        reader.pause()
        played.clear()
        places.clear()
        reader.goToWord(2, 6)
        advanceTimeBy(1_000)
        assertEquals("number 2", made.last { it.endsWith("2") })
        assertEquals(2 to 0f, played.single().let { it.first to it.second })
        // The mark of the first word of the rest, counted in the whole piece.
        assertEquals(AloudPlace(2, 6, 10), places.last())
        val at = reader.state.value!!.position
        assertTrue("at $at", at > 20f)
        // A pause goes on inside the same sound, and the next piece is whole again.
        reader.pause()
        reader.play()
        advanceTimeBy(500)
        assertTrue(played.last().second > 0.5f)
        advanceTimeBy(11_000)
        assertEquals(3, played.last().first)
        // The start of a piece needs no other sound.
        made.clear()
        reader.goToWord(3, 0)
        advanceTimeBy(500)
        assertEquals(emptyList<String>(), made)
        assertEquals(3 to 0f, played.last().let { it.first to it.second })
    }

    @Test
    fun pauseKeepsThePlaceAndSkippingGoesByListeningTime() = runTest {
        val reader = reader()
        reader.start(text(6), 1f)
        advanceTimeBy(33_000)
        reader.pause()
        val at = reader.state.value!!.position
        advanceTimeBy(60_000)
        assertEquals(at, reader.state.value!!.position, 0.01f)
        played.clear()
        reader.play()
        advanceTimeBy(500)
        assertEquals(3, played.single().first)
        reader.skip(-15f)
        advanceTimeBy(500)
        assertEquals(1, played.last().first)
        assertEquals(at - 15, reader.state.value!!.position, 1f)
        // At half speed 30 seconds of listening are 15 seconds of the text.
        reader.changeSpeed(0.5f)
        val slow = reader.state.value!!.position
        reader.skip(30f)
        assertEquals(slow + 30, reader.state.value!!.position, 0.1f)
        advanceTimeBy(500)
        assertEquals(3, played.last().first)
        assertEquals(0.5f, played.last().third)
    }

    @Test
    fun goesOnWithTheNextChapter() = runTest {
        var left = 1
        val reader = reader(more = { if (left-- > 0) text(1).copy(title = "Two") else null })
        reader.start(text(2), 1f)
        advanceTimeBy(40_000)
        assertEquals(listOf(0, 1, 0), played.map { it.first })
        assertEquals("Two", reader.state.value?.title)
        assertEquals(false, reader.state.value?.isPlaying)
    }

    @Test
    fun leavesOutOnePieceButStopsWhenTheVoiceIsSilent() = runTest {
        val reader = reader(make = { !it.endsWith("1") })
        reader.start(text(3), 1f)
        advanceTimeBy(30_000)
        assertEquals(listOf(0, 2), played.map { it.first })
        val broken = reader(make = { false })
        broken.start(text(9), 1f)
        advanceTimeBy(5_000)
        assertEquals(true, broken.state.value?.failed)
        assertEquals(false, broken.state.value?.isPlaying)
    }

    @Test
    fun stoppingWhileTheSoundIsMadeIsQuiet() = runTest {
        val reader = reader()
        reader.start(text(3), 1f)
        advanceTimeBy(50)
        reader.stop()
        advanceUntilIdle()
        assertNull(reader.state.value)
        assertTrue(played.isEmpty())
    }

    @Test
    fun findsTheLanguageByTheLetters() {
        val likely = listOf(Language("en"), Language("ru"))
        fun of(text: String, page: String? = null) = languageOf(text, page?.let(::Language), likely).code
        assertEquals("ru", of("Он сказал: hello.", "en"))
        assertEquals("en", of("He said hello.", "ru"))
        assertEquals("uk", of("Це їхній дім.", "ru"))
        assertEquals("de", of("Guten Tag", "de"))
        assertEquals("bg", of("Добър ден", "bg"))
        assertEquals("en", of("1984", null))
    }

    @Test
    fun guessesWhenWordsSound() {
        val marks = guessMarks("One, two. Three", 1_000)
        assertEquals(listOf(0 to 3, 5 to 8, 10 to 15), marks.map { it.start to it.end })
        assertEquals(0, marks[0].at)
        assertTrue(marks[2].at - marks[1].at > marks[1].at - marks[0].at)
        assertTrue(marks[2].at < 1_000)
    }

    @Test
    fun readsSoundFilesOfThePhone() {
        val data = ByteBuffer.allocate(44 + 8 + 8).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(52).put("WAVE".toByteArray())
        data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(22_050).putInt(88_200).putShort(4).putShort(16)
        data.put("LIST".toByteArray()).putInt(0)
        // The size was not written.
        data.put("data".toByteArray()).putInt(0)
        listOf(1, 9, -2, 9).forEach { data.putShort(it.toShort()) }
        val (samples, soundRate) = readWav(data.array())!!
        assertArrayEquals(shortArrayOf(1, -2), samples)
        assertEquals(22_050, soundRate)
        assertNull(readWav("not a sound file".toByteArray()))
    }
}
