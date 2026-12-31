package java.io

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.cValue
import kotlinx.cinterop.usePinned
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.FileMetadata
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.posix.R_OK
import platform.posix.access

/** The few parts of Java that the shared code uses, so that it needs no changes. */
typealias IOException = okio.IOException
typealias EOFException = okio.EOFException
typealias Closeable = AutoCloseable

abstract class InputStream : AutoCloseable {
    abstract fun read(buffer: ByteArray, offset: Int, count: Int): Int
    open fun read(buffer: ByteArray): Int = read(buffer, 0, buffer.size)
    open fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
    fun readBytes(): ByteArray = Buffer().also { all ->
        val part = ByteArray(64 * 1024)
        while (true) {
            val count = read(part)
            if (count < 0) break
            all.write(part, 0, count)
        }
    }.readByteArray()
    fun copyTo(out: OutputStream): Long {
        val part = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val count = read(part)
            if (count < 0) return size
            out.write(part, 0, count)
            size += count
        }
    }
    fun buffered(): InputStream = this
    fun bufferedReader(): TextReader = TextReader(this)
    override fun close() = Unit
}

class TextReader(private val input: InputStream) : AutoCloseable {
    fun readText() = input.readBytes().decodeToString()
    fun lineSequence() = readText().lineSequence()
    fun <T> useLines(block: (Sequence<String>) -> T): T = use { block(lineSequence()) }
    fun forEachLine(action: (String) -> Unit) = use { lineSequence().filter { line -> line.isNotEmpty() }.forEach(action) }
    override fun close() = input.close()
}

class SourceStream(private val source: BufferedSource) : InputStream() {
    override fun read(buffer: ByteArray, offset: Int, count: Int) = source.read(buffer, offset, count)
    override fun close() = source.close()
}

class ByteArrayInputStream(data: ByteArray) : InputStream() {
    private val source = Buffer().write(data)
    override fun read(buffer: ByteArray, offset: Int, count: Int) = source.read(buffer, offset, count)
}

abstract class OutputStream : AutoCloseable {
    abstract fun write(data: ByteArray, offset: Int, count: Int)
    open fun write(data: ByteArray) = write(data, 0, data.size)
    open fun flush() = Unit
    fun buffered(): OutputStream = this
    override fun close() = Unit
}

class SinkStream(private val sink: BufferedSink) : OutputStream() {
    override fun write(data: ByteArray, offset: Int, count: Int) { sink.write(data, offset, count) }
    override fun flush() = sink.flush()
    override fun close() = sink.close()
}

class ByteArrayOutputStream : OutputStream() {
    private val all = Buffer()
    override fun write(data: ByteArray, offset: Int, count: Int) { all.write(data, offset, count) }
    fun toByteArray() = all.copy().readByteArray()
    fun size() = all.size.toInt()
}

fun FileOutputStream(file: File, append: Boolean = false): OutputStream =
    SinkStream((if (append) FileSystem.SYSTEM.appendingSink(file.at) else FileSystem.SYSTEM.sink(file.at)).buffer())

class File(path: String) {
    constructor(parent: File?, name: String) : this(if (parent == null) name else parent.path + "/" + name)

    val path: String = path.trimEnd('/').ifEmpty { "/" }
    internal val at: Path get() = path.toPath()
    val name: String get() = path.substringAfterLast('/')
    val absolutePath get() = path
    val extension get() = name.substringAfterLast('.', "")
    val nameWithoutExtension get() = name.substringBeforeLast('.')
    val parentFile: File? get() = path.substringBeforeLast('/', "").ifEmpty { null }?.let(::File)

    private val meta: FileMetadata? get() = try { FileSystem.SYSTEM.metadataOrNull(at) } catch (_: IOException) { null }

    fun exists() = meta != null
    val isDirectory get() = meta?.isDirectory == true
    val isFile get() = meta?.isRegularFile == true
    fun length() = meta?.takeIf { it.isRegularFile }?.size ?: 0L
    fun lastModified() = meta?.lastModifiedAtMillis ?: 0L
    fun setLastModified(time: Long): Boolean =
        NSFileManager.defaultManager.setAttributes(mapOf<Any?, Any?>(NSFileModificationDate to NSDate.dateWithTimeIntervalSince1970(time / 1000.0)), path, null)
    fun canRead() = access(path, R_OK) == 0
    fun mkdirs(): Boolean {
        if (exists()) return false
        return attempt { FileSystem.SYSTEM.createDirectories(at) }
    }
    fun listFiles(): Array<File>? = try {
        FileSystem.SYSTEM.listOrNull(at)?.map { File(it.toString()) }?.toTypedArray()
    } catch (_: IOException) {
        null
    }
    fun listFiles(filter: (File) -> Boolean): Array<File>? = listFiles()?.filter(filter)?.toTypedArray()
    fun renameTo(to: File) = attempt { FileSystem.SYSTEM.atomicMove(at, to.at) }
    fun delete() = exists() && attempt { FileSystem.SYSTEM.delete(at) }
    fun deleteRecursively() = attempt { FileSystem.SYSTEM.deleteRecursively(at) }
    fun walk(): Sequence<File> = sequence {
        if (!exists()) return@sequence
        yield(this@File)
        if (isDirectory) listFiles().orEmpty().forEach { yieldAll(it.walk()) }
    }
    fun relativeTo(base: File) = File(path.removePrefix(base.path).trimStart('/')).let { if (path == base.path) File(".") else it }
    fun startsWith(other: File) = path == other.path || path.startsWith(other.path + "/")
    fun copyTo(to: File, overwrite: Boolean = false): File {
        if (to.exists() && !overwrite) throw IOException("exists")
        to.parentFile?.mkdirs()
        FileSystem.SYSTEM.copy(at, to.at)
        return to
    }
    fun copyRecursively(to: File): Boolean = attempt {
        for (file in walk()) {
            val copy = if (file == this) to else File(to, file.path.removePrefix("$path/"))
            if (file.isDirectory) copy.mkdirs() else file.copyTo(copy)
        }
    }
    fun readBytes(): ByteArray = FileSystem.SYSTEM.read(at) { readByteArray() }
    fun writeBytes(data: ByteArray) { FileSystem.SYSTEM.write(at) { write(data) } }
    fun readText() = readBytes().decodeToString()
    fun writeText(text: String) = writeBytes(text.encodeToByteArray())
    fun inputStream(): InputStream = SourceStream(FileSystem.SYSTEM.source(at).buffer())
    fun outputStream(): OutputStream = FileOutputStream(this)
    fun <T> useLines(block: (Sequence<String>) -> T): T = inputStream().bufferedReader().useLines(block)
    fun forEachLine(action: (String) -> Unit) = inputStream().bufferedReader().forEachLine(action)

    private inline fun attempt(action: () -> Unit) = try { action(); true } catch (_: IOException) { false }

    override fun equals(other: Any?) = other is File && other.path == path
    override fun hashCode() = path.hashCode()
    override fun toString() = path

    companion object {
        private var count = 0
        fun createTempFile(prefix: String, suffix: String?, folder: File): File {
            folder.mkdirs()
            while (true) {
                val file = File(folder, prefix + shim.System.nanoTime() + "-" + count++ + (suffix ?: ".tmp"))
                if (!file.exists()) return file.apply { writeBytes(ByteArray(0)) }
            }
        }
    }
}
