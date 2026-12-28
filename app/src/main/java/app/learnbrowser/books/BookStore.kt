package app.learnbrowser.books

import android.content.Context
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Where the reader stopped: the page and how far down it, from 0 to 1. */
data class Place(val chapter: Int = 0, val part: Float = 0f)

/** The user's books. The app keeps its own copy, so a book stays when the file is moved or deleted. */
class BookStore(context: Context) {
    private val folder = File(context.filesDir, "books").apply { mkdirs() }
    private val places = context.getSharedPreferences("book_places", Context.MODE_PRIVATE)

    fun all(): List<Book> = folder.listFiles { f -> f.name.endsWith(INFO) }.orEmpty()
        .mapNotNull { find(it.name.removeSuffix(INFO)) }
        .sortedByDescending { places.getLong("${it.id}.opened", it.added) }

    fun find(id: String): Book? {
        if (!ID.matches(id)) return null
        val info = File(folder, id + INFO)
        return if (!info.exists()) null else runCatching { Book.fromJson(id, info.readText()) }.getOrNull()
    }

    /** Copies a book from outside. [fileName] is the title for books that do not tell theirs. */
    fun add(input: InputStream, fileName: String): Book {
        val copy = File.createTempFile("new", null, folder)
        val converted = File.createTempFile("new", null, folder)
        try {
            val id = copy(input, copy)
            find(id)?.let { return it }
            var pages = copy
            val info = try {
                if (isZip(copy)) {
                    ZipFile(copy).use { zip ->
                        val fb2 = zip.entries().asSequence().firstOrNull { it.name.endsWith(".fb2", ignoreCase = true) }
                        when {
                            zip.getEntry("META-INF/container.xml") != null -> Epub(zip).read()
                            fb2 != null -> zip.getInputStream(fb2).use { convert(it, converted) }.also { pages = converted }
                            else -> throw BookException(BookException.Reason.UNKNOWN_FORMAT)
                        }
                    }
                } else {
                    if (!looksLikeFb2(copy)) throw BookException(BookException.Reason.UNKNOWN_FORMAT)
                    copy.inputStream().use { convert(it, converted) }.also { pages = converted }
                }
            } catch (e: BookException) {
                throw e
            } catch (e: Exception) {
                throw BookException(BookException.Reason.BROKEN, e)
            }
            val title = info.title.ifBlank { fileName.replace(Regex("\\.(epub|fb2|zip)", RegexOption.IGNORE_CASE), "") }
            val book = Book(id, info.copy(title = title), System.currentTimeMillis())
            if (!pages.renameTo(file(id))) throw IOException("cannot keep the book")
            File(folder, id + INFO).writeText(book.toJson())
            return book
        } finally {
            copy.delete()
            converted.delete()
        }
    }

    fun remove(id: String) {
        file(id).delete()
        File(folder, id + INFO).delete()
        places.edit { remove("$id.chapter"); remove("$id.part"); remove("$id.opened") }
    }

    /** A file inside the book, or null. */
    fun read(id: String, path: String): ByteArray? {
        val file = file(id)
        if (!file.exists()) return null
        return ZipFile(file).use { zip -> zip.getEntry(path)?.let { entry -> zip.getInputStream(entry).use { it.readBytes() } } }
    }

    fun place(id: String) = Place(places.getInt("$id.chapter", 0), places.getFloat("$id.part", 0f))

    fun savePlace(id: String, place: Place) = places.edit {
        putInt("$id.chapter", place.chapter)
        putFloat("$id.part", place.part)
        putLong("$id.opened", System.currentTimeMillis())
    }

    private fun file(id: String) = File(folder, "$id.zip")

    private fun convert(input: InputStream, to: File): BookInfo =
        ZipOutputStream(to.outputStream().buffered()).use { Fb2(input.buffered(), it).convert() }

    /** The id comes from the content, so the same book is not added twice. */
    private fun copy(input: InputStream, to: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        to.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                if (size > MAX_SIZE) throw BookException(BookException.Reason.TOO_BIG)
                digest.update(buffer, 0, count)
                out.write(buffer, 0, count)
            }
        }
        return digest.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    private fun isZip(file: File) = start(file).startsWith("PK")

    private fun looksLikeFb2(file: File) = "<FictionBook" in start(file).replace("\u0000", "")

    private fun start(file: File): String {
        val buffer = ByteArray(4096)
        val count = file.inputStream().use { it.read(buffer) }
        return String(buffer, 0, count.coerceAtLeast(0), Charsets.ISO_8859_1)
    }

    private companion object {
        const val INFO = ".json"
        const val MAX_SIZE = 300L * 1024 * 1024
        val ID = Regex("[0-9a-f]{16}")
    }
}
