package app.learnbrowser.files

import android.net.Uri
import android.webkit.MimeTypeMap

enum class Area {
    /** Kept by the app; folders are made here. */
    MAIN,

    /** Inside the app, where no other app and no cable reaches it. */
    PRIVATE,

    /** The common Download folder of the phone. */
    DEVICE,
    TRASH,
}

/** [path] is counted from the area: "Books/English"; it is empty for the area itself. */
data class Folder(val area: Area, val path: String = "") {
    val name get() = path.substringAfterLast('/')
    val parent get() = if (path.isEmpty()) null else Folder(area, path.substringBeforeLast('/', ""))

    operator fun div(name: String) = Folder(area, if (path.isEmpty()) name else "$path/$name")

    /** Whether this is [other] or lies somewhere in it. */
    fun isIn(other: Folder) = area == other.area && (path == other.path || other.path.isEmpty() || path.startsWith(other.path + "/"))

    override fun toString() = "$area/$path"

    companion object {
        val MAIN = Folder(Area.MAIN)
        val PRIVATE = Folder(Area.PRIVATE)
        val DEVICE = Folder(Area.DEVICE)
        val TRASH = Folder(Area.TRASH)

        fun parse(text: String): Folder? =
            Area.entries.firstOrNull { it.name == text.substringBefore('/') }?.let { Folder(it, text.substringAfter('/', "")) }
    }
}

/**
 * A file or a folder.
 * @param isOwn false for what other apps have put into the Download folder: it can be opened, but not moved or deleted
 * @param count how many things are in the folder, and [inside] are the first of them
 * @param downloadId set while the system still keeps the file in its list of downloads
 */
data class Entry(
    val folder: Folder, val name: String, val isFolder: Boolean, val size: Long = 0, val time: Long = 0, val type: String = "",
    val isOwn: Boolean = true, val address: Uri? = null, val count: Int = 0, val inside: List<Entry> = emptyList(), val downloadId: Long? = null,
) {
    val place get() = folder / name
    val key get() = place.toString()
    val isBook get() = !isFolder && isBook(name, type)
    val isPicture get() = type.startsWith("image/") && type != "image/svg+xml"
    val isSound get() = !isVideo && (type.startsWith("audio/") || type == "application/ogg" || ending in SOUNDS)
    val isVideo get() = type.startsWith("video/") || ending in VIDEOS
    private val ending get() = if (isFolder) "" else name.substringAfterLast('.', "").lowercase()
    val isApp get() = type == APP_TYPE || name.endsWith(".apk", ignoreCase = true)

    companion object {
        /** Phones do not know the types of all of them. */
        private val VIDEOS = "mp4 m4v mkv webm avi mov 3gp 3g2 ts m2ts mts mpg mpeg vob flv f4v ogv wmv asf divx".split(' ').toSet()
        private val SOUNDS = "mp3 m4a m4b aac ogg oga opus flac wav wma amr ac3 eac3 dts aif aiff mka mid midi ape".split(' ').toSet()
        private const val APP_TYPE = "application/vnd.android.package-archive"
        private val BOOK_NAME = Regex("\\.(epub|fb2|fb2\\.zip)$", RegexOption.IGNORE_CASE)

        fun isBook(name: String, type: String) = BOOK_NAME.containsMatchIn(name) || type == "application/epub+zip"

        fun typeOf(name: String): String {
            val ending = name.substringAfterLast('.', "").lowercase()
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ending)
                ?: if (ending == "epub") "application/epub+zip" else "application/octet-stream"
        }

        /** A typed name for a file that was called [old]. Without its ending no app would know how to open it. */
        fun fileName(typed: String, old: String): String {
            val name = cleanName(typed) ?: return old
            val ending = Regex("\\.[A-Za-z0-9]{1,8}$")
            return if (ending.containsMatchIn(name)) name else name.trimEnd('.') + ending.find(old)?.value.orEmpty()
        }

        /** What is left of a typed name when all that has a meaning in paths is removed. Null when nothing is left. */
        fun cleanName(typed: String) = typed.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().trimStart('.').trim().take(100).trim().ifEmpty { null }
    }
}

enum class Sorting {
    DATE, NAME, SIZE;

    /** Folders first. */
    fun sort(entries: List<Entry>): List<Entry> {
        val byName = compareBy<Entry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        val order = when (this) {
            DATE -> compareByDescending<Entry> { it.time }.then(byName)
            NAME -> byName
            SIZE -> compareByDescending<Entry> { if (it.isFolder) it.count.toLong() else it.size }.then(byName)
        }
        return entries.sortedWith(compareByDescending<Entry> { it.isFolder }.then(order))
    }
}
