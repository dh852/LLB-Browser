package app.learnbrowser

import app.learnbrowser.data.VoicePack
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Runs without Robolectric: its copy of Android has an old version of the unpacking library in it. */
class VoicePackTest {
    @get:Rule val temp = TemporaryFolder()

    private fun archive(vararg names: String) = ByteArrayOutputStream().also { bytes ->
        TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
            names.forEach {
                tar.putArchiveEntry(TarArchiveEntry(it).apply { size = it.length.toLong() })
                tar.write(it.toByteArray())
                tar.closeArchiveEntry()
            }
        }
    }.toByteArray()

    private fun unpack(bytes: ByteArray, target: File) = runBlocking { VoicePack.unpack(bytes.inputStream(), bytes.size.toLong(), target) {} }

    @Test
    fun `only the needed files are taken from the archive`() {
        val target = File(temp.root, "voice")
        unpack(
            archive("k/espeak-ng-data/model.onnx", "k/lexicon-zh.txt", "k/../evil", "k/model.onnx", "k/voices.bin", "k/tokens.txt", "k/lexicon-us-en.txt"),
            target,
        )
        assertEquals(setOf("model.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt"), target.list()!!.toSet())
        assertEquals("k/model.onnx", File(target, "model.onnx").readText())
        assertThrows(IOException::class.java) { unpack(archive("k/model.onnx"), File(temp.root, "other")) }
    }
}
