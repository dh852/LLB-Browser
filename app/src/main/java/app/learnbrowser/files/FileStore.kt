package app.learnbrowser.files

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import app.learnbrowser.data.Downloads
import app.learnbrowser.data.SavedFile
import java.io.File
import java.io.IOException

/** All files that the reader has saved: in the app, in its private folder, in the Download folder of the phone and in the trash. */
class FileStore(private val context: Context, val downloads: Downloads = Downloads(context)) {
    // On the same disk as fresh downloads, so that even big files get to their folder at once.
    private val home = context.getExternalFilesDir(null) ?: context.filesDir
    private val main = DiskShelf(context, Area.MAIN, File(home, "files"))
    private val trash = DiskShelf(context, Area.TRASH, File(home, "trash"))
    private val private = DiskShelf(context, Area.PRIVATE, File(context.filesDir, "private"))
    private val device: Shelf = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaShelf(context, ::downloadsOnDevice, downloads::remove)
    } else {
        @Suppress("DEPRECATION") OldDeviceShelf(context, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
    }

    private fun shelf(area: Area) = when (area) {
        Area.MAIN -> main
        Area.PRIVATE -> private
        Area.DEVICE -> device
        Area.TRASH -> trash
    }

    /** Older versions of Android let no app into the Download folder without a permission. */
    val deviceNeedsPermission
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    /** Whether files of other apps are missing from the list because the reader has not allowed to see them. */
    val deviceIsPartial get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()

    private fun downloadsOnDevice(): List<Entry> {
        val top = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return downloads.all().filter { it.state == SavedFile.State.DONE && it.path != null }.mapNotNull { saved ->
            val file = File(saved.path!!)
            if (file.parentFile != top) return@mapNotNull null
            Entry(
                Folder.DEVICE, file.name, false, maxOf(saved.size, saved.done), saved.time, saved.type.ifEmpty { Entry.typeOf(file.name) },
                address = downloads.addressOf(saved.id), downloadId = saved.id,
            )
        }
    }

    fun cleanUp() {
        listOf(main, trash, private).forEach { it.cleanUp() }
        // The app was closed in the middle of copying.
        File(home, "adding").listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3_600_000L }?.forEach { it.delete() }
    }

    /** Takes over what the system has loaded for older versions of the app into a place that nobody sees. */
    fun collect() {
        for (saved in downloads.all()) {
            if (saved.state != SavedFile.State.DONE) continue
            val file = File(saved.path ?: continue)
            if (!file.startsWith(home)) continue
            if (file.exists()) {
                if (!receive(file, Entry.cleanName(saved.name) ?: file.name, Folder.MAIN, isFresh = false)) continue
            }
            downloads.remove(saved.id)
        }
    }

    /** Puts a fresh file into its place. The folder may be gone meanwhile and is then made again. */
    fun receive(file: File, name: String, to: Folder, isFresh: Boolean = true) = attempt {
        val place = to.takeUnless { it.area == Area.DEVICE && deviceNeedsPermission } ?: Folder.MAIN
        val saved = shelf(place.area).put(file, place.path, name)
        if (isFresh) FreshFiles.of(context).add(place / saved)
    }

    /** Puts a copy of a file of the app among the saved ones. */
    fun add(file: File, name: String, to: Folder) = add(name, to) { file.copyTo(it) }

    /** Puts among the saved files what [write] gives. */
    fun add(name: String, to: Folder, write: (File) -> Unit) = attempt {
        // The original may still be needed, for example in the clipboard.
        val copy = File(File(home, "adding").apply { mkdirs() }, System.nanoTime().toString())
        try {
            write(copy)
            if (!receive(copy, name, to)) throw IOException("no place")
        } finally {
            copy.delete()
        }
    }

    fun list(folder: Folder): List<Entry> = when {
        folder.area == Area.DEVICE && deviceNeedsPermission -> emptyList()
        folder.area == Area.TRASH -> trash.root.listFiles()?.filter { it.isDirectory }?.flatMap { trash.list(it.name) }.orEmpty()
        else -> shelf(folder.area).list(folder.path)
    }

    /** Everything with [text] in its name, also in the folders. */
    fun find(text: String, withPrivate: Boolean): List<Entry> {
        fun search(folder: Folder): List<Entry> = list(folder).flatMap { entry ->
            listOfNotNull(entry.takeIf { it.name.contains(text, ignoreCase = true) }) + if (entry.isFolder) search(entry.place) else emptyList()
        }
        return search(Folder.MAIN) + search(Folder.DEVICE) + if (withPrivate) search(Folder.PRIVATE) else emptyList()
    }

    /** Null when there is something with this name already. */
    fun createFolder(parent: Folder, name: String): Folder? {
        val folder = parent / name
        return folder.takeIf { diskFile(it)?.mkdirs() == true }
    }

    /** Whether something can be put there without surprises. */
    fun exists(folder: Folder) = folder.path.isEmpty() || diskFile(folder)?.isDirectory == true

    private fun diskFile(folder: Folder) = (shelf(folder.area) as? DiskShelf)?.file(folder)

    fun rename(entry: Entry, name: String): Boolean {
        val from = diskFile(entry.place) ?: return false
        val to = File(from.parentFile, name)
        // On a disk that takes "a" and "A" for the same, a new spelling of the same name is no conflict.
        if (to.exists() && !name.equals(entry.name, ignoreCase = true)) return false
        return from.renameTo(to)
    }

    /** @return what could not be moved; it stays where it was */
    fun move(entries: List<Entry>, to: Folder) = entries.filterNot { entry ->
        when {
            entry.folder == to && entry.folder.area != Area.TRASH -> true
            !entry.isOwn || entry.isFolder && to.isIn(entry.place) -> false
            else -> attempt { transfer(entry, to) }
        }
    }

    private fun transfer(entry: Entry, to: Folder) {
        val from = diskFile(entry.place)
        if (from != null) {
            shelf(to.area).put(from, to.path, entry.name)
        } else {
            val folder = checkNotNull(diskFile(to)) { "within the device" }.apply { mkdirs() }
            device.take(entry, File(folder, freeName(entry.name) { File(folder, it).exists() }))
        }
    }

    private fun attempt(action: () -> Unit) = try {
        action()
        true
    } catch (_: IOException) {
        false
    } catch (_: IllegalStateException) {
        false
    }

    /** What lies in the private folder is not shown in the trash, so from there it is deleted for good. */
    fun moveToTrash(entries: List<Entry>) = entries.filterNot { entry ->
        if (entry.folder.area == Area.PRIVATE) return@filterNot private.delete(entry)
        val box = Folder(Area.TRASH, generateSequence(System.currentTimeMillis()) { it + 1 }.map(Long::toString).first { !File(trash.root, it).exists() })
        val folder = trash.file(box).apply { mkdirs() }
        val isMoved = entry.isOwn && attempt {
            File(folder, ORIGIN).writeText(entry.folder.toString())
            transfer(entry, box)
        }
        if (!isMoved) folder.deleteRecursively()
        isMoved
    }

    /** Puts things from the trash back where they were. */
    fun restore(entries: List<Entry>) = entries.filterNot { entry ->
        val box = trash.file(entry.folder)
        val origin = File(box, ORIGIN).takeIf { it.exists() }?.let { Folder.parse(it.readText()) } ?: Folder.MAIN
        val isBack = attempt { transfer(entry, if (origin.area == Area.DEVICE && deviceNeedsPermission) Folder.MAIN else origin) }
        if (isBack) box.deleteRecursively()
        isBack
    }

    /** For good. */
    fun delete(entries: List<Entry>) = entries.filterNot { entry ->
        if (entry.folder.area == Area.TRASH) trash.file(entry.folder).deleteRecursively() else entry.isOwn && shelf(entry.folder.area).delete(entry)
    }

    fun emptyTrash() = trash.root.deleteRecursively()

    fun deletePrivate() = private.root.deleteRecursively()

    private companion object {
        /** Lies next to a thing in the trash and says where it came from. */
        const val ORIGIN = ".from"
    }
}
