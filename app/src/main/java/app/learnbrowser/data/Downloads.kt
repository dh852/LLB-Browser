package app.learnbrowser.data

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.net.toUri

/** A file that a page offers to save. */
data class FileOffer(val url: String, val name: String, val size: Long, val type: String, val userAgent: String, val page: String?) {
    /** Files that a page makes by itself have no address to load them from. */
    val canBeSaved get() = url.startsWith("https://") || url.startsWith("http://")
}

data class SavedFile(val id: Long, val name: String, val state: State, val done: Long, val size: Long, val type: String) {
    enum class State { RUNNING, WAITING, DONE, FAILED }

    val isBook get() = BOOK_NAME.containsMatchIn(name) || type == "application/epub+zip"

    private companion object {
        val BOOK_NAME = Regex("\\.(epub|fb2|fb2\\.zip)$", RegexOption.IGNORE_CASE)
    }
}

/** Files saved from pages. The system loads them, so that they go on when the app is closed, and keeps their list. */
class Downloads(private val context: Context) {
    private val manager get() = context.getSystemService(DownloadManager::class.java)

    fun start(offer: FileOffer) {
        val request = DownloadManager.Request(offer.url.toUri())
            .setTitle(offer.name)
            .setMimeType(offer.type)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .addRequestHeader("User-Agent", offer.userAgent)
        CookieManager.getInstance().getCookie(offer.url)?.let { request.addRequestHeader("Cookie", it) }
        offer.page?.let { request.addRequestHeader("Referer", it) }
        // Before Android 10 the common folder needs a permission of its own.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, offer.name)
        } else {
            request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, offer.name)
        }
        manager.enqueue(request)
    }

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
                    ),
                )
            }
        }.sortedByDescending { it.id }
    }.orEmpty()

    /** Also stops the file that is still being loaded. */
    fun remove(file: SavedFile) {
        manager.remove(file.id)
    }

    fun addressOf(file: SavedFile): Uri? = manager.getUriForDownloadedFile(file.id)

    /** Shows the file in another app, or the system's list of files when no app takes it. */
    fun open(file: SavedFile): Boolean {
        val address = addressOf(file) ?: return false
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(address, file.type.ifEmpty { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Only the system may offer to install an app.
        val isApp = file.type == APP_TYPE || file.name.endsWith(".apk", ignoreCase = true)
        return (!isApp && start(view)) || start(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
    }

    private fun start(intent: Intent) = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    companion object {
        /** Marks what the app loads for itself. */
        const val OWN_PART = "app-part"
        private const val APP_TYPE = "application/vnd.android.package-archive"

        fun offer(url: String, disposition: String?, type: String?, size: Long, userAgent: String, page: String?): FileOffer {
            val clean = type.orEmpty().substringBefore(';').trim().lowercase()
            val name = fileName(url, disposition, clean)
            val known = clean.takeUnless { it.isEmpty() || it == "application/octet-stream" }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: if (name.endsWith(".epub", ignoreCase = true)) "application/epub+zip" else "application/octet-stream"
            return FileOffer(url, name, size, known, userAgent, page)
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
