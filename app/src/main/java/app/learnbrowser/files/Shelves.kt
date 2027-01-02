package app.learnbrowser.files

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.core.content.edit
import java.io.File
import java.io.IOException

/** One place where files lie. All of it reads and writes the disk, so nothing here belongs on the main thread. */
internal interface Shelf {
    fun list(path: String): List<Entry>

    /** Moves something out to [to], which does not exist yet. When it throws, the original is still there. */
    fun take(entry: Entry, to: File)

    /** Moves a file or a folder in and gives the name that it has there. When it throws, the original is still there. */
    fun put(from: File, path: String, name: String): String

    fun delete(entry: Entry): Boolean
}

/** Null on phones that keep the files of apps in some unusual place. */
internal fun addressOf(context: Context, file: File): Uri? = try {
    FileProvider.getUriForFile(context, context.packageName + ".files", file)
} catch (_: IllegalArgumentException) {
    null
}

/** Moves also between different disks. The original goes only when the copy is complete. */
internal fun move(from: File, to: File) {
    to.parentFile?.mkdirs()
    if (to.exists()) throw IOException("exists")
    if (from.renameTo(to)) return
    val part = File(to.parentFile, PART + System.nanoTime())
    try {
        if (!from.copyRecursively(part) || sizeOf(part) != sizeOf(from) || !part.renameTo(to)) throw IOException("not copied")
    } catch (e: IOException) {
        part.deleteRecursively()
        throw e
    }
    from.deleteRecursively()
}

private const val PART = ".part-"

private fun sizeOf(file: File) = file.walk().filter { it.isFile }.sumOf { it.length() }

/** "Story.epub", or "Story (2).epub" when there is one already. */
internal fun freeName(name: String, isTaken: (String) -> Boolean): String {
    if (!isTaken(name)) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 && name.length - it <= 9 } ?: name.length
    return generateSequence(2) { it + 1 }.map { "${name.take(dot)} ($it)${name.drop(dot)}" }.first { !isTaken(it) }
}

/** Folders of the app itself. */
internal class DiskShelf(private val context: Context, private val area: Area, val root: File) : Shelf {
    fun file(folder: Folder) = if (folder.path.isEmpty()) root else File(root, folder.path)

    private fun seen(folder: File) = folder.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()

    override fun list(path: String) = seen(file(Folder(area, path))).map { entry(it, Folder(area, path)) }

    private fun entry(file: File, folder: Folder, withInside: Boolean = true): Entry {
        if (!file.isDirectory) return Entry(folder, file.name, false, file.length(), file.lastModified(), Entry.typeOf(file.name), address = addressOf(context, file))
        val inside = if (withInside) seen(file) else emptyList()
        return Entry(
            folder, file.name, true, time = file.lastModified(), count = inside.size,
            inside = Sorting.DATE.sort(inside.map { entry(it, folder / file.name, withInside = false) }).preview(),
        )
    }

    /** What an app that was closed in the middle of a copy has left behind; the original is still in its place. */
    fun cleanUp() {
        root.walk().filter { it.name.startsWith(PART) }.toList().forEach { it.deleteRecursively() }
    }

    override fun take(entry: Entry, to: File) = move(file(entry.place), to)

    override fun put(from: File, path: String, name: String): String {
        val folder = file(Folder(area, path)).apply { mkdirs() }
        return freeName(name) { File(folder, it).exists() }.also { move(from, File(folder, it)) }
    }

    override fun delete(entry: Entry) = file(entry.place).deleteRecursively()
}

/** Pictures say more than icons. */
internal fun List<Entry>.preview() = sortedByDescending { it.isPicture || it.isVideo }.take(3)

/** Turns a flat list of files with their paths into the content of one folder. */
internal fun inFolder(all: List<Pair<String, Entry>>, path: String): List<Entry> {
    val files = all.filter { it.first == path }.map { it.second }
    val start = if (path.isEmpty()) "" else "$path/"
    val folders = all.filter { it.first.startsWith(start) && it.first != path && it.first.isNotEmpty() }
        .groupBy { it.first.removePrefix(start).substringBefore('/') }
        .map { (name, _) ->
            val deep = all.filter { it.first == start + name || it.first.startsWith("$start$name/") }
            val direct = deep.filter { it.first == start + name }.map { it.second }
            val folders = deep.mapNotNull { (at, _) -> at.removePrefix(start + name).trim('/').substringBefore('/').ifEmpty { null } }.distinct()
            val folder = Folder(Area.DEVICE, path)
            Entry(
                folder, name, true, time = deep.maxOf { it.second.time }, isOwn = deep.all { it.second.isOwn }, count = direct.size + folders.size,
                inside = (Sorting.DATE.sort(direct).preview() + folders.map { Entry(folder / name, it, true) }).take(3),
            )
        }
    return folders + files
}

/** The Download folder since Android 10. An app may touch only what it has put there itself, and sees the rest only with a permission. */
@RequiresApi(Build.VERSION_CODES.Q)
internal class MediaShelf(private val context: Context, private val downloads: () -> List<Entry>, private val forget: (Long) -> Unit) : Shelf {
    private val table = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val top = Environment.DIRECTORY_DOWNLOADS + "/"

    private fun all(): List<Pair<String, Entry>> {
        val loaded = downloads()
        val known = loaded.associateBy { it.key }
        val media = context.contentResolver.query(
            table,
            arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
                @Suppress("DEPRECATION") MediaStore.MediaColumns.DATA,
            ),
            null, null, null,
        )?.use { rows -> buildList { while (rows.moveToNext()) entry(rows, known)?.let(::add) } }.orEmpty()
        val seen = media.mapTo(HashSet()) { it.second.key }
        return media + loaded.filter { it.key !in seen }.map { it.folder.path to it }
    }

    private fun entry(rows: Cursor, known: Map<String, Entry>): Pair<String, Entry>? {
        val path = rows.getString(2)?.takeIf { it.startsWith(top) }?.removePrefix(top)?.trim('/') ?: return null
        val name = rows.getString(1) ?: return null
        // The system lists folders too, as if they were files without a type.
        if (rows.isNull(5) && rows.getString(7)?.let { File(it).isDirectory } != false) return null
        val plain = Entry(
            Folder(Area.DEVICE, path), name, false, rows.getLong(3), rows.getLong(4) * 1000,
            rows.getString(5)?.takeIf { it != "application/octet-stream" } ?: Entry.typeOf(name),
            isOwn = rows.getString(6) == context.packageName, address = Uri.withAppendedPath(table, rows.getLong(0).toString()),
        )
        val download = known[plain.key] ?: return path to plain
        return path to plain.copy(isOwn = true, downloadId = download.downloadId, address = download.address ?: plain.address)
    }

    override fun list(path: String) = inFolder(all(), path)

    /** The files of a folder that may be moved, with their paths inside it. */
    private fun ownIn(folder: Folder) = all().filter { (path, entry) -> entry.isOwn && Folder(Area.DEVICE, path).isIn(folder) }
        .map { (path, entry) -> path.removePrefix(folder.path).trim('/') to entry }

    override fun take(entry: Entry, to: File) {
        val files = if (entry.isFolder) ownIn(entry.place).map { (path, file) -> file to File(File(to, path), file.name) } else listOf(entry to to)
        try {
            for ((file, copy) in files) {
                copy.parentFile?.mkdirs()
                val source = context.contentResolver.openInputStream(file.address ?: throw IOException("no address")) ?: throw IOException("not opened")
                val size = source.use { from -> copy.outputStream().use { from.copyTo(it) } }
                if (file.size > 0 && size != file.size) throw IOException("not copied")
            }
        } catch (e: Exception) {
            to.deleteRecursively()
            throw if (e is IOException) e else IOException(e)
        }
        files.forEach { deleteFile(it.first) }
    }

    override fun put(from: File, path: String, name: String): String {
        if (!from.isDirectory) {
            // The system gives another name if this one is taken.
            return save(from, path, name).let { address ->
                context.contentResolver.query(address, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            } ?: name
        } else {
            val saved = ArrayList<Uri>()
            try {
                for (file in from.walk().filter { it.isFile }) {
                    val inner = file.parentFile!!.relativeTo(from).path
                    saved += save(file, listOf(path, name, inner).filter { it.isNotEmpty() }.joinToString("/"), file.name, keep = true)
                }
            } catch (e: IOException) {
                saved.forEach { context.contentResolver.delete(it, null, null) }
                throw e
            }
            from.deleteRecursively()
            return name
        }
    }

    private fun save(from: File, path: String, name: String, keep: Boolean = false): Uri {
        val resolver = context.contentResolver
        // The type is left to the system: with one that it does not know it would add an ending of its own to the name.
        val address = try {
            resolver.insert(table, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, top + path)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })
        } catch (e: RuntimeException) {
            throw IOException(e)
        } ?: throw IOException("not made")
        try {
            val size = (resolver.openOutputStream(address) ?: throw IOException("not opened")).use { to -> from.inputStream().use { it.copyTo(to) } }
            if (size != from.length()) throw IOException("not copied")
            resolver.update(address, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(address, null, null)
            throw if (e is IOException) e else IOException(e)
        }
        if (!keep) from.delete()
        return address
    }

    private fun deleteFile(entry: Entry): Boolean {
        if (!entry.isOwn) return false
        // The system deletes the file together with its line in the list of downloads.
        entry.downloadId?.let { forget(it); return true }
        return try {
            context.contentResolver.delete(entry.address ?: return false, null, null) > 0
        } catch (_: SecurityException) {
            false
        }
    }

    override fun delete(entry: Entry) = if (entry.isFolder) ownIn(entry.place).map { deleteFile(it.second) }.all { it } else deleteFile(entry)
}

/** The Download folder before Android 10: a plain folder, so the app itself has to remember what it has put there. */
internal class OldDeviceShelf(private val context: Context, private val root: File) : Shelf {
    private val prefs = context.getSharedPreferences("files", Context.MODE_PRIVATE)
    private var own: Set<String>
        get() = prefs.getStringSet("own", null).orEmpty()
        set(value) = prefs.edit { putStringSet("own", value) }

    private fun all(): List<Pair<String, Entry>> {
        val own = own
        return root.walk().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }.map { file ->
            val path = file.parentFile!!.relativeTo(root).path
            path to Entry(
                Folder(Area.DEVICE, path), file.name, false, file.length(), file.lastModified(), Entry.typeOf(file.name),
                isOwn = file.relativeTo(root).path in own, address = addressOf(context, file),
            )
        }.toList()
    }

    override fun list(path: String) = inFolder(all(), path)

    override fun take(entry: Entry, to: File) {
        if (!entry.isOwn) throw IOException("not own")
        move(File(root, entry.place.path), to)
        own = own.filterTo(HashSet()) { !Folder(Area.DEVICE, it).isIn(entry.place) }
    }

    override fun put(from: File, path: String, name: String): String {
        val folder = if (path.isEmpty()) root else File(root, path)
        val to = File(folder, freeName(name) { File(folder, it).exists() })
        move(from, to)
        own = own + to.walk().filter { it.isFile }.map { it.relativeTo(root).path }
        return to.name
    }

    override fun delete(entry: Entry): Boolean {
        if (!entry.isOwn || !File(root, entry.place.path).deleteRecursively()) return false
        own = own.filterTo(HashSet()) { !Folder(Area.DEVICE, it).isIn(entry.place) }
        return true
    }
}
