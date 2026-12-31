package java.util.zip

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.SourceStream
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.openZip

class ZipEntry(val name: String)

class ZipFile(file: File) : AutoCloseable {
    private val inside: FileSystem = FileSystem.SYSTEM.openZip(file.path.toPath())
    private val root = "/".toPath()
    private fun at(name: String): Path = root / name
    fun entries(): Sequence<ZipEntry> = inside.listRecursively(root).filter { inside.metadataOrNull(it)?.isRegularFile == true }.map { ZipEntry(it.toString().removePrefix("/")) }
    fun getEntry(name: String): ZipEntry? = name.ifEmpty { null }?.takeIf { runCatching { inside.metadataOrNull(at(it))?.isRegularFile }.getOrNull() == true }?.let(::ZipEntry)
    fun getInputStream(entry: ZipEntry): InputStream = SourceStream(inside.source(at(entry.name)).buffer())
    override fun close() = inside.close()
}

/** Makes an archive without compression: it stays inside of the app. */
class ZipOutputStream(private val out: OutputStream) : AutoCloseable {
    private class Written(val name: ByteArray, val crc: Int, val size: Int, val at: Int)

    private val done = mutableListOf<Written>()
    private var name = ""
    private var body = Buffer()
    private var at = 0

    fun putNextEntry(entry: ZipEntry) {
        name = entry.name
        body = Buffer()
    }

    fun write(data: ByteArray) { body.write(data) }

    fun closeEntry() {
        val data = body.readByteArray()
        val entry = Written(name.encodeToByteArray(), crc32(data), data.size, at)
        done += entry
        val head = Buffer().writeIntLe(0x04034b50).writeShortLe(20).also { it.common(entry) }.writeShortLe(0).write(entry.name).readByteArray()
        out.write(head)
        out.write(data)
        at += head.size + data.size
    }

    /** The part that both kinds of headers share: flags for UTF-8 names, no compression, the date, the check sum, sizes and the length of the name. */
    private fun Buffer.common(entry: Written) {
        writeShortLe(0x0800).writeShortLe(0).writeShortLe(0).writeShortLe(0x21)
        writeIntLe(entry.crc).writeIntLe(entry.size).writeIntLe(entry.size).writeShortLe(entry.name.size)
    }

    override fun close() {
        val list = Buffer()
        for (entry in done) {
            list.writeIntLe(0x02014b50).writeShortLe(20).writeShortLe(20)
            list.common(entry)
            list.writeShortLe(0).writeShortLe(0).writeShortLe(0).writeShortLe(0).writeIntLe(0).writeIntLe(entry.at).write(entry.name)
        }
        val size = list.size.toInt()
        list.writeIntLe(0x06054b50).writeShortLe(0).writeShortLe(0).writeShortLe(done.size).writeShortLe(done.size).writeIntLe(size).writeIntLe(at).writeShortLe(0)
        out.write(list.readByteArray())
        out.close()
    }
}

private val CRC = IntArray(256) { start -> (0 until 8).fold(start) { c, _ -> if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 } }

private fun crc32(data: ByteArray): Int {
    var c = -1
    for (byte in data) c = CRC[(c xor byte.toInt()) and 0xFF] xor (c ushr 8)
    return c.inv()
}
