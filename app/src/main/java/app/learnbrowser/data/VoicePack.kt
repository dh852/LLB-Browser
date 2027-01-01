package app.learnbrowser.data

import android.app.DownloadManager
import android.content.Context
import android.os.Build
import androidx.annotation.RawRes
import androidx.core.content.edit
import androidx.core.net.toUri
import app.learnbrowser.R
import app.learnbrowser.aloud.SupertonicVoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.currentCoroutineContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * The speakers of the voice pack that suit American English. [id] is their number inside the pack,
 * [sample] is a recording that can be heard without the pack.
 */
enum class Speaker(val id: Int, val title: String, val isWoman: Boolean, @RawRes val sample: Int) {
    HEART(3, "Heart", true, R.raw.voice_heart),
    BELLA(2, "Bella", true, R.raw.voice_bella),
    MICHAEL(16, "Michael", false, R.raw.voice_michael),
    FENRIR(14, "Fenrir", false, R.raw.voice_fenrir),
}

sealed interface PackState {
    /** This phone cannot run it. */
    data object Unsupported : PackState
    data object Missing : PackState
    data class Loading(val percent: Int) : PackState
    data class Unpacking(val percent: Int) : PackState
    data object Ready : PackState
    data class Failed(val noSpace: Boolean) : PackState
}

/**
 * The files of a free neural voice. They are too big to be a part of the app,
 * so they are loaded once from the page of sherpa-onnx, the program that runs it.
 */
class VoicePack(private val context: Context, private val kind: Kind = WORDS) {
    /** @param space for the archive and the unpacked files together, with something to spare */
    class Kind(val key: String, val address: String, val folder: String, val files: Set<String>, val space: Long)

    private val prefs = context.getSharedPreferences(kind.key, Context.MODE_PRIVATE)
    private val manager get() = context.getSystemService(DownloadManager::class.java)
    private val archive get() = File(context.getExternalFilesDir(null), "${kind.key}.tar.bz2")
    val folder = File(context.noBackupFilesDir, kind.folder)

    private var downloadId: Long
        get() = prefs.getLong("download", -1)
        set(value) = prefs.edit { putLong("download", value) }

    val isReady get() = folder.isDirectory
    val isLoading get() = downloadId >= 0

    fun currentState(): PackState = when {
        Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a" -> PackState.Unsupported
        isReady -> PackState.Ready
        isLoading -> PackState.Loading(0)
        else -> PackState.Missing
    }

    /** Loads and unpacks the voice, or goes on after a restart of the app. */
    fun install(): Flow<PackState> = flow {
        if (isReady) return@flow emit(PackState.Ready)
        if (!isLoading) {
            if ((context.getExternalFilesDir(null)?.usableSpace ?: 0) < kind.space) return@flow emit(PackState.Failed(noSpace = true))
            archive.delete()
            downloadId = manager.enqueue(
                DownloadManager.Request(kind.address.toUri()).setTitle(context.getString(R.string.voice_download))
                    .setDescription(Downloads.OWN_PART)
                    .setDestinationInExternalFilesDir(context, null, archive.name),
            )
        }
        while (true) {
            val (status, percent) = progress()
            if (status == DownloadManager.STATUS_SUCCESSFUL) break
            if (status == null || status == DownloadManager.STATUS_FAILED) {
                clearDownload()
                return@flow emit(PackState.Failed(noSpace = false))
            }
            emit(PackState.Loading(percent))
            delay(700)
        }
        emit(PackState.Unpacking(0))
        val part = File(folder.path + ".part")
        try {
            part.deleteRecursively()
            unpack(archive.inputStream(), archive.length(), part, kind.files) { emit(PackState.Unpacking(it)) }
            if (!part.renameTo(folder)) throw IOException("rename")
            clearDownload()
            emit(PackState.Ready)
        } catch (e: CancellationException) {
            // The archive stays, so the next start of the app only has to unpack it.
            throw e
        } catch (_: IOException) {
            part.deleteRecursively()
            clearDownload()
            emit(PackState.Failed(noSpace = context.noBackupFilesDir.usableSpace < MIN_FREE))
        }
    }.flowOn(Dispatchers.IO)

    private fun progress(): Pair<Int?, Int> = manager.query(DownloadManager.Query().setFilterById(downloadId))?.use {
        if (!it.moveToFirst()) return@use null
        val done = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        val size = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
        it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) to (if (size > 0) (100 * done / size).toInt() else 0)
    } ?: (null to 0)

    /** Stops the download or removes the voice. */
    fun remove() {
        clearDownload()
        folder.deleteRecursively()
    }

    private fun clearDownload() {
        if (isLoading) manager.remove(downloadId)
        downloadId = -1
        archive.delete()
    }

    companion object {
        const val MODEL = "model.onnx"
        const val VOICES = "voices.bin"
        const val TOKENS = "tokens.txt"
        const val LEXICON = "lexicon-us-en.txt"
        private const val SITE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"

        /** Kokoro (Apache 2.0) reads single words best, but is too slow for long texts on most phones. */
        val WORDS = Kind(
            "voice", "$SITE/kokoro-multi-lang-v1_0.tar.bz2", "voice-kokoro-1.0", setOf(MODEL, VOICES, TOKENS, LEXICON), 850_000_000L,
        )

        /** Supertonic 3 (OpenRAIL-M) reads pages and books. */
        val ALOUD = Kind(
            "voice-aloud", "$SITE/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2", "voice-supertonic-3", SupertonicVoice.FILES, 320_000_000L,
        )
        private const val MIN_FREE = 20_000_000L

        /** Takes from the archive only the [needed] files. */
        suspend fun unpack(
            input: InputStream, size: Long, target: File, needed: Set<String> = WORDS.files, onPercent: suspend (Int) -> Unit,
        ) {
            target.mkdirs()
            var read = 0L
            val counted = object : FilterInputStream(input) {
                override fun read(): Int = super.read().also { if (it >= 0) read++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }
            }
            val missing = needed.toMutableSet()
            TarArchiveInputStream(BZip2CompressorInputStream(counted.buffered(1 shl 16), true)).use { tar ->
                var shown = 0
                val buffer = ByteArray(1 shl 16)
                while (missing.isNotEmpty()) {
                    val entry = tar.nextEntry ?: break
                    val name = entry.name.removePrefix("./").substringAfter('/')
                    if (!entry.isFile || name !in missing) continue
                    File(target, name).outputStream().use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = tar.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                            val percent = if (size > 0) (100 * read / size).toInt().coerceAtMost(100) else 0
                            if (percent != shown) {
                                shown = percent
                                onPercent(percent)
                            }
                        }
                    }
                    missing -= name
                }
            }
            if (missing.isNotEmpty()) throw IOException("No $missing in the archive")
        }
    }
}
