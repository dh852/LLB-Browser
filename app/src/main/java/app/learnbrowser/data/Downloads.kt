package app.learnbrowser.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import java.io.File

/** A file that a page offers to save. */
data class FileOffer(
    val url: String, val name: String, val size: Long, val type: String, val userAgent: String, val page: String?,
    /** The file when it has been loaded already. */
    val ready: File? = null,
    /** Set in private tabs, whose cookies are not among the common ones. */
    val cookies: String? = null,
) {
    /** Files that a page makes by itself have no address to load them from. */
    val canBeSaved get() = ready != null || url.startsWith("https://") || url.startsWith("http://")
}

/** A file on its way, or a line in the system's list of downloads. [path] is known when the file is there. */
data class SavedFile(
    val id: Long, val name: String, val state: State, val done: Long, val size: Long, val type: String, val path: String? = null, val time: Long = 0,
    /** Loaded by the system, as all files were before 0.14.0. */
    val isOld: Boolean = false,
) {
    enum class State { RUNNING, WAITING, DONE, FAILED }
}

/** The system's list of files that this app has asked it to load. New ones are loaded by [app.learnbrowser.files.Loader]. */
class Downloads(private val context: Context) {
    private val manager get() = context.getSystemService(DownloadManager::class.java)

    /** Newest first. Knows only about files saved by this app. */
    fun all(): List<SavedFile> = manager.query(DownloadManager.Query())?.use { rows ->
        fun column(name: String) = rows.getColumnIndexOrThrow(name)
        buildList {
            while (rows.moveToNext()) {
                // Parts of the app itself, such as the voice, are not the reader's files.
                if (rows.getString(column(DownloadManager.COLUMN_DESCRIPTION)) == OWN_PART) continue
                add(
                    SavedFile(
                        rows.getLong(column(DownloadManager.COLUMN_ID)),
                        rows.getString(column(DownloadManager.COLUMN_TITLE)).orEmpty(),
                        when (rows.getInt(column(DownloadManager.COLUMN_STATUS))) {
                            DownloadManager.STATUS_SUCCESSFUL -> SavedFile.State.DONE
                            DownloadManager.STATUS_FAILED -> SavedFile.State.FAILED
                            DownloadManager.STATUS_RUNNING -> SavedFile.State.RUNNING
                            else -> SavedFile.State.WAITING
                        },
                        rows.getLong(column(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        rows.getLong(column(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                        rows.getString(column(DownloadManager.COLUMN_MEDIA_TYPE)).orEmpty(),
                        rows.getString(column(DownloadManager.COLUMN_LOCAL_URI))?.toUri()?.takeIf { it.scheme == "file" }?.path,
                        rows.getColumnIndex(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP).let { if (it < 0) 0 else rows.getLong(it) },
                        isOld = true,
                    ),
                )
            }
        }.sortedByDescending { it.id }
    }.orEmpty()

    /** Also stops a file that is still being loaded, and deletes one that is still in its place. */
    fun remove(id: Long) {
        manager.remove(id)
    }

    fun addressOf(id: Long): Uri? = manager.getUriForDownloadedFile(id)

    companion object {
        /** Marks what the app loads for itself. */
        const val OWN_PART = "app-part"

        fun offer(url: String, disposition: String?, type: String?, size: Long, userAgent: String, page: String?, cookies: String? = null): FileOffer {
            val clean = type.orEmpty().substringBefore(';').trim().lowercase()
            val name = fileName(url, disposition, clean)
            val known = clean.takeUnless { it.isEmpty() || it == "application/octet-stream" }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: if (name.endsWith(".epub", ignoreCase = true)) "application/epub+zip" else "application/octet-stream"
            return FileOffer(url, name, size, known, userAgent, page, cookies = cookies)
        }

        /** The system's own guess turns "book.epub" into "book.bin" on phones that do not know this type. */
        fun fileName(url: String, disposition: String?, type: String): String {
            val header = disposition.orEmpty()
            val given = Regex("filename\\*\\s*=\\s*([\\w-]*)'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(header)
                ?.let { Uri.decode(it.groupValues[2].trim().trim('"')) }
                ?: Regex("filename\\s*=\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^;]+))", RegexOption.IGNORE_CASE).find(header)
                    ?.let { it.groupValues[1].replace("\\\"", "\"").ifEmpty { it.groupValues[2].trim() } }
            val name = (given?.takeIf { it.isNotBlank() } ?: Uri.parse(url).lastPathSegment.orEmpty())
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.')
                .let { if (it.length > MAX_NAME) shorten(it) else it }.ifEmpty { "file" }
            if (Regex("\\.[A-Za-z0-9]{1,8}$").containsMatchIn(name)) return name
            val ending = if (type == "application/epub+zip") "epub" else MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
            return if (ending == null) name else "$name.$ending"
        }

        private fun shorten(name: String): String {
            val ending = name.substringAfterLast('.', "").takeIf { it.length in 1..8 }?.let { ".$it" }.orEmpty()
            return name.take(MAX_NAME - ending.length) + ending
        }

        private const val MAX_NAME = 120
    }
}
