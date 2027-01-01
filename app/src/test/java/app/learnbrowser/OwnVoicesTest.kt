package app.learnbrowser

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.aloud.OwnAloudVoice
import app.learnbrowser.aloud.OwnProblem
import app.learnbrowser.aloud.OwnVoices
import app.learnbrowser.data.Language
import app.learnbrowser.data.Languages
import app.learnbrowser.data.SamplePhrases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OwnVoicesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val uk = Language("uk")
    private var tried = 0
    private var sounds = true
    private fun voices() = OwnVoices(app, Dispatchers.Unconfined) { _, _ -> tried++; sounds }

    private fun field(number: Int, bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun varint(value: Int) { var left = value; while (left > 127) { out.write(left and 127 or 128); left = left shr 7 }; out.write(left) }
        varint(number shl 3 or 2); varint(bytes.size); out.write(bytes)
        return out.toByteArray()
    }

    private val coqui = mapOf("model_type" to "vits", "comment" to "coqui", "language" to "Ukrainian", "sample_rate" to "22050", "n_speakers" to "1", "frontend" to "characters")
    private fun model(notes: Map<String, String> = coqui) = byteArrayOf(8, 7) + field(7, ByteArray(300) { 14 }) +
        notes.map { field(14, field(1, it.key.toByteArray()) + field(2, it.value.toByteArray())) }.reduceOrNull(ByteArray::plus).let { it ?: ByteArray(0) }
    private val tokens = "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя".withIndex().joinToString("\n") { "${it.value} ${it.index}" }.toByteArray()

    private fun archive(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(out)).use { tar ->
            for ((name, bytes) in files) { tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() }); tar.write(bytes); tar.closeArchiveEntry() }
        }
        return out.toByteArray()
    }

    private fun file(name: String, bytes: ByteArray): Uri = Uri.parse("content://files/$name").also { uri ->
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
    }

    @Test fun `an archive becomes a voice that stays until it is removed`() = runTest {
        val voices = voices()
        val added = voices.add(listOf(file("vits-coqui-uk-mai.tar.bz2", archive("../x/model.onnx" to model(), "x/tokens.txt" to tokens, "x/README" to tokens))), uk)!!
        assertEquals("vits-coqui-uk-mai", added.title)
        assertEquals(listOf(added), voices().all)
        assertEquals(setOf("model.onnx", "tokens.txt", "about.txt"), voices.folderOf(added.id).list()!!.toSet())
        voices.remove(added)
        assertFalse(voices.folderOf(added.id).exists())
        assertEquals(emptyList<Any>(), voices().all)
        val next = voices.add(listOf(file("uk.onnx", model()), file("tokens (1).txt", tokens)), uk)!!
        assertEquals("coqui Ukrainian", next.title)
        assertTrue(next.id > added.id)
    }

    private suspend fun problemOf(language: Language, vararg files: Uri): OwnProblem? {
        val voices = voices()
        assertNull(voices.add(files.toList(), language))
        assertFalse(voices.isAdding)
        assertEquals(emptyList<Any>(), app.noBackupFilesDir.resolve("voices-own").list().orEmpty().toList())
        return voices.problem
    }

    @Test fun `files that would close the app are refused before they are opened`() = runTest {
        val letters = file("tokens.txt", tokens)
        assertEquals(OwnProblem.PIPER, problemOf(uk, file("a.onnx", model(coqui + ("has_espeak" to "1"))), letters))
        assertEquals(OwnProblem.NOT_A_VOICE, problemOf(uk, file("a.onnx", model(emptyMap())), letters))
        assertEquals(OwnProblem.NOT_A_VOICE, problemOf(uk, file("a.onnx", "<html>".toByteArray()), letters))
        assertEquals(OwnProblem.NOT_A_VOICE, problemOf(uk, file("photo.jpg", ByteArray(50))))
        assertEquals(OwnProblem.NOT_A_VOICE, problemOf(uk, file("a.onnx", model())))
        assertEquals(OwnProblem.OTHER_LANGUAGE, problemOf(Language("ar"), file("a.onnx", model()), letters))
        assertEquals(OwnProblem.BROKEN, problemOf(uk, file("cut.tar.bz2", archive("model.onnx" to model(), "tokens.txt" to tokens).let { it.copyOf(it.size / 2) })))
        assertEquals(0, tried)
        sounds = false
        assertEquals(OwnProblem.BROKEN, problemOf(uk, file("a.onnx", model()), letters))
    }

    @Test fun `a voice that closed the app is gone after the restart`() = runTest {
        val added = voices().add(listOf(file("a.onnx", model()), file("tokens.txt", tokens)), uk)!!
        app.getSharedPreferences("voices-own", 0).edit().putInt("trying", added.id).commit()
        assertEquals(emptyList<Any>(), voices().all)
        assertFalse(voices().folderOf(added.id).exists())
    }

    @Test fun `numbers are spelled and every language has a phrase`() {
        assertEquals("I have twenty-one books", OwnAloudVoice.spellNumbers("I have 21 books", Language("en")))
        val hello = SamplePhrases.of(Language("en"))
        assertEquals(listOf("en"), Languages.all().filter { SamplePhrases.of(it) == hello }.map { it.code })
    }
}
