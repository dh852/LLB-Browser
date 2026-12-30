package app.learnbrowser.aloud

import android.content.Context
import android.icu.text.MessageFormat
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.learnbrowser.data.Language
import app.learnbrowser.data.SamplePhrases
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/** A voice that the reader has added from a file. */
data class OwnVoice(val id: Int, val title: String, val language: Language)

/** Why a file did not become a voice. */
enum class OwnProblem { NOT_A_VOICE, PIPER, OTHER_LANGUAGE, NO_SPACE, BROKEN }

/**
 * Voices for sherpa-onnx that the reader has added: one VITS model that reads letters or has a word list.
 * [works] tells whether a voice in this folder makes any sound of the text.
 */
class OwnVoices(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val works: (File, Language) -> Boolean = { folder, language ->
        val voice = OwnAloudVoice(folder, 2)
        try { voice.speak(SamplePhrases.of(language), language) != null } finally { voice.close() }
    },
) {
    private class Refused(val problem: OwnProblem) : IOException()

    private val folder = File(context.noBackupFilesDir, "voices-own")
    private val prefs = context.getSharedPreferences("voices-own", Context.MODE_PRIVATE)

    var all by mutableStateOf(emptyList<OwnVoice>())
        private set
    var isAdding by mutableStateOf(false)
        private set
    var problem by mutableStateOf<OwnProblem?>(null)
        private set

    init {
        // The engine closes the whole app when it dislikes a file, so the voice that was open then is not tried again.
        val last = prefs.getInt(TRYING, -1)
        if (last >= 0) {
            folderOf(last).deleteRecursively()
            prefs.edit { remove(TRYING) }
        }
        all = folder.listFiles().orEmpty().mapNotNull { one ->
            val id = one.name.toIntOrNull() ?: return@mapNotNull null
            val lines = File(one, INFO).takeIf { it.exists() }?.readLines().orEmpty()
            if (lines.size < 2) null else OwnVoice(id, lines[1], Language(lines[0]))
        }.sortedBy { it.id }
    }

    fun folderOf(id: Int) = File(folder, id.toString())

    /** Runs [work], which opens the voice for the first time. */
    private fun <T> guarded(id: Int, work: () -> T): T {
        prefs.edit(commit = true) { putInt(TRYING, id) }
        try {
            return work()
        } finally {
            prefs.edit(commit = true) { remove(TRYING) }
        }
    }

    /** [files] are one archive or the separate files of a voice. Gives the new voice or null, then [problem] says why. */
    suspend fun add(files: List<Uri>, language: Language): OwnVoice? {
        if (isAdding || files.isEmpty()) return null
        isAdding = true
        problem = null
        try {
            val added = withContext(io) { take(files, language) }
            all = all + added
            return added
        } catch (e: Refused) {
            problem = e.problem
        } catch (e: IOException) {
            Log.w("OwnVoices", e)
            problem = if (context.noBackupFilesDir.usableSpace < MIN_FREE) OwnProblem.NO_SPACE else OwnProblem.BROKEN
        } catch (e: RuntimeException) {
            Log.w("OwnVoices", e)
            problem = OwnProblem.BROKEN
        } catch (e: LinkageError) {
            Log.w("OwnVoices", e)
            problem = OwnProblem.BROKEN
        } finally {
            isAdding = false
        }
        return null
    }

    fun forgetProblem() {
        problem = null
    }

    suspend fun remove(voice: OwnVoice) {
        all = all - voice
        withContext(io) { folderOf(voice.id).deleteRecursively() }
    }

    private fun take(files: List<Uri>, language: Language): OwnVoice {
        val id = prefs.getInt(NEXT, 0)
        prefs.edit { putInt(NEXT, id + 1) }
        val place = folderOf(id).apply { deleteRecursively(); mkdirs() }
        try {
            var title: String? = null
            for (file in files) {
                val name = nameOf(file)
                val input = context.contentResolver.openInputStream(file) ?: throw IOException("no $file")
                input.buffered(BUFFER).use {
                    if (partOf(name) != null) save(it, partOf(name)!!, place)
                    else if (unpack(it, place)) title = name.replace(ARCHIVE, "")
                }
            }
            val about = check(place, language)
            if (!guarded(id) { works(place, language) }) throw Refused(OwnProblem.BROKEN)
            val voice = OwnVoice(id, title?.takeIf { it.isNotBlank() } ?: listOfNotNull(about["comment"], about["language"]).joinToString(" "), language)
            File(place, INFO).writeText("${language.code}\n${voice.title.replace('\n', ' ')}")
            return voice
        } catch (e: Throwable) {
            place.deleteRecursively()
            throw e
        }
    }

    private fun nameOf(file: Uri): String = context.contentResolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: file.lastPathSegment.orEmpty().substringAfterLast('/')

    /** A second download of the same file is called "tokens (1).txt". */
    private fun partOf(name: String) = when {
        name.endsWith(".onnx") -> MODEL
        name.startsWith("tokens") && name.endsWith(".txt") -> TOKENS
        name.startsWith("lexicon") && name.endsWith(".txt") -> LEXICON
        else -> null
    }

    private fun save(input: InputStream, name: String, place: File) {
        val target = File(place, name)
        // A voice of several models is of another kind.
        if (target.exists()) throw Refused(OwnProblem.NOT_A_VOICE)
        target.outputStream().use { input.copyTo(it, BUFFER) }
    }

    /** False when it is not an archive. */
    private fun unpack(input: BufferedInputStream, place: File): Boolean {
        input.mark(4)
        val start = ByteArray(3).also { input.read(it) }
        input.reset()
        val archive: ArchiveInputStream<*> = when {
            String(start, Charsets.ISO_8859_1) == "BZh" -> TarArchiveInputStream(BZip2CompressorInputStream(input, true).buffered(BUFFER))
            start[0] == 0x1f.toByte() && start[1] == 0x8b.toByte() -> TarArchiveInputStream(GzipCompressorInputStream(input, true).buffered(BUFFER))
            String(start, 0, 2, Charsets.ISO_8859_1) == "PK" -> ZipArchiveInputStream(input)
            else -> return false
        }
        while (true) {
            val entry = archive.nextEntry ?: return true
            if (entry.isDirectory) continue
            partOf(entry.name.substringAfterLast('/'))?.let { save(archive, it, place) }
        }
    }

    /** What the model says about itself. Without the right words the engine would close the app. */
    private fun check(place: File, language: Language): Map<String, String> {
        val model = File(place, MODEL)
        val tokens = File(place, TOKENS)
        if (!model.exists() || !tokens.exists()) throw Refused(OwnProblem.NOT_A_VOICE)
        val about = metadataOf(model)
        if (about["has_espeak"] == "1" || about["comment"].orEmpty().contains("piper")) throw Refused(OwnProblem.PIPER)
        if (about["model_type"] !in TYPES || "sample_rate" !in about || "n_speakers" !in about) throw Refused(OwnProblem.NOT_A_VOICE)
        if (File(place, LEXICON).exists()) return about
        if (about["frontend"] != "characters") throw Refused(OwnProblem.NOT_A_VOICE)
        val known = tokens.useLines { lines -> lines.mapTo(HashSet()) { it.substringBeforeLast(' ').lowercase() } }
        val letters = SamplePhrases.of(language).lowercase().filter { it.isLetter() }.toSet()
        if (letters.count { it.toString() in known } < letters.size * 0.7f) throw Refused(OwnProblem.OTHER_LANGUAGE)
        return about
    }

    companion object {
        const val MODEL = "model.onnx"
        const val TOKENS = "tokens.txt"
        const val LEXICON = "lexicon.txt"
        private const val INFO = "about.txt"
        private const val NEXT = "next"
        private const val TRYING = "trying"
        private const val BUFFER = 1 shl 16
        private const val MIN_FREE = 20_000_000L
        private val TYPES = setOf("vits", "melo-vits")
        private val ARCHIVE = Regex("""( ?\(\d+\))?\.(tar\.bz2|tar\.gz|tgz|tbz2|tar|zip)$""")

        /** The notes at the end of an ONNX file, which is a message of protobuf. Empty for other files. */
        internal fun metadataOf(file: File): Map<String, String> {
            val found = HashMap<String, String>()
            try {
                DataInputStream(file.inputStream().buffered(BUFFER)).use { input ->
                    while (true) {
                        val key = input.varint() ?: break
                        when ((key and 7).toInt()) {
                            0 -> input.varint()
                            1 -> input.skipFully(8)
                            5 -> input.skipFully(4)
                            2 -> {
                                val size = input.varint() ?: break
                                if (key shr 3 != METADATA) { input.skipFully(size); continue }
                                if (size !in 0..MAX_NOTE) return emptyMap()
                                val note = DataInputStream(ByteArray(size.toInt()).also(input::readFully).inputStream())
                                val pair = HashMap<Long, String>()
                                while (true) {
                                    val part = note.varint() ?: break
                                    val length = note.varint() ?: break
                                    if (part and 7 != 2L || length !in 0..note.available()) return emptyMap()
                                    pair[part shr 3] = String(ByteArray(length.toInt()).also(note::readFully))
                                }
                                found[pair[1L].orEmpty()] = pair[2L].orEmpty()
                            }
                            else -> return emptyMap()
                        }
                    }
                }
            } catch (_: EOFException) {
                return emptyMap()
            }
            return found
        }

        private const val METADATA = 14L
        private const val MAX_NOTE = 100_000L

        private fun DataInputStream.varint(): Long? {
            var value = 0L
            for (shift in 0..63 step 7) {
                val byte = read()
                if (byte < 0) return null
                value = value or ((byte and 127).toLong() shl shift)
                if (byte < 128) return value
            }
            throw EOFException()
        }

        private fun DataInputStream.skipFully(size: Long) {
            if (size < 0) throw EOFException()
            var left = size
            while (left > 0) {
                val done = skip(left)
                if (done > 0) left -= done else if (read() >= 0) left-- else throw EOFException()
            }
        }
    }
}

/** One added voice through sherpa-onnx. */
class OwnAloudVoice(folder: File, threads: Int) : AloudVoice {
    private val engine: OfflineTts

    init {
        fun file(name: String) = File(folder, name)
        val lexicon = file(OwnVoices.LEXICON).takeIf { it.exists() }?.path.orEmpty()
        val vits = OfflineTtsVitsModelConfig(model = file(OwnVoices.MODEL).path, tokens = file(OwnVoices.TOKENS).path, lexicon = lexicon)
        engine = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(vits = vits, numThreads = threads)))
    }

    override suspend fun make(text: String, language: Language, voice: Int): Sound? = speak(text, language)

    fun speak(text: String, language: Language): Sound? {
        val audio = engine.generate(spellNumbers(text, language), 0, 1f)
        if (audio.samples.isEmpty()) return null
        val samples = ShortArray(audio.samples.size) { (audio.samples[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        return Sound(samples, audio.sampleRate, guessMarks(text, samples.size))
    }

    override fun close() = engine.release()

    companion object {
        private val NUMBER = Regex("""\d{1,15}""")

        /** Such voices know only letters and would leave numbers out. */
        internal fun spellNumbers(text: String, language: Language): String {
            if (text.none { it.isDigit() }) return text
            val speller = MessageFormat("{0,spellout}", Locale.forLanguageTag(language.code))
            return NUMBER.replace(text) { speller.format(arrayOf<Any>(it.value.toLong())) }
        }
    }
}
