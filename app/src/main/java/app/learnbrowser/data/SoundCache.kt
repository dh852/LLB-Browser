package app.learnbrowser.data

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Keeps the sound of words on the disk, because making it takes seconds. The longest unused goes first. */
class SoundCache(private val folder: File, private val maxFiles: Int = 600) {
    operator fun get(text: String, speaker: Speaker): Speech? = try {
        val file = fileOf(text, speaker)
        if (!file.exists()) null else {
            val data = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val rate = data.getInt()
            file.setLastModified(System.currentTimeMillis())
            Speech(FloatArray(data.remaining() / 2) { data.getShort() / 32767f }, rate).takeIf { it.samples.isNotEmpty() && rate > 0 }
        }
    } catch (_: IOException) {
        null
    } catch (_: java.nio.BufferUnderflowException) {
        null
    }

    fun put(text: String, speaker: Speaker, speech: Speech) {
        // Whole paragraphs would take the place of many words.
        if (speech.samples.size > speech.rate * MAX_SECONDS) return
        try {
            folder.mkdirs()
            val data = ByteBuffer.allocate(4 + speech.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).putInt(speech.rate)
            speech.samples.forEach { data.putShort((it.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
            val file = fileOf(text, speaker)
            val part = File(folder, file.name + ".part")
            part.writeBytes(data.array())
            part.renameTo(file)
            val all = folder.listFiles().orEmpty()
            if (all.size > maxFiles) all.sortedBy { it.lastModified() }.take(all.size - maxFiles).forEach { it.delete() }
        } catch (_: IOException) {
            // No space: the word is made again next time.
        }
    }

    private fun fileOf(text: String, speaker: Speaker): File {
        val hash = MessageDigest.getInstance("SHA-256").digest("$VERSION ${speaker.name} $text".toByteArray())
        return File(folder, hash.take(16).joinToString("") { "%02x".format(it) })
    }

    private companion object {
        /** To be raised when the same words begin to sound differently. */
        const val VERSION = 1
        const val MAX_SECONDS = 15
    }
}
