package app.learnbrowser.web

import android.content.Context
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Gives one video or sound of the phone to the player, part by part, as sites do: only so can it be wound.
 * Nobody outside the phone can reach it, and other apps do not know the address.
 */
class MediaServer(private val context: Context, private val address: Uri, private val title: String, private val type: String) : Closeable {
    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val secret = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    val page = "http://127.0.0.1:${socket.localPort}/$secret/"

    init {
        thread(isDaemon = true, name = "media") {
            while (!socket.isClosed) {
                val visitor = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                thread(isDaemon = true, name = "media part") {
                    try {
                        visitor.use(::answer)
                    } catch (_: IOException) {
                        // The player has jumped to another place and does not want the rest.
                    }
                }
            }
        }
    }

    override fun close() = socket.close()

    private fun answer(visitor: Socket) {
        visitor.soTimeout = 10_000
        val lines = visitor.getInputStream().bufferedReader(Charsets.ISO_8859_1).let { reader -> generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.take(100).toList() }
        val out = BufferedOutputStream(visitor.getOutputStream())
        when (lines.firstOrNull()?.split(' ')?.getOrNull(1)) {
            "/$secret/" -> out.head("200 OK", "text/html; charset=utf-8", html().size.toLong()).write(html())
            "/$secret/file" -> file(out, lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) })
            else -> out.head("404 Not Found", "text/plain", 0)
        }
        out.flush()
    }

    private fun OutputStream.head(status: String, type: String, length: Long, more: String = ""): OutputStream {
        write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: $length\r\nAccept-Ranges: bytes\r\n${more}Cache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        return this
    }

    private fun html(): ByteArray {
        val name = title.replace("&", "&amp;").replace("<", "&lt;")
        val tag = if (type.startsWith("audio/")) "audio" else "video"
        return """<!doctype html><meta name=viewport content="width=device-width"><title>$name</title>
<style>body{margin:0;background:#000;color:#ddd;font:20px sans-serif}p{position:fixed;inset:30% 24px auto;text-align:center;overflow-wrap:anywhere}video{position:fixed;inset:0;width:100%;height:100%}</style>
${if (tag == "audio") "<p>$name</p>" else ""}<$tag src=file autoplay controls></$tag>""".toByteArray()
    }

    private fun file(out: OutputStream, range: String?) {
        val file = try {
            context.contentResolver.openFileDescriptor(address, "r")
        } catch (_: Exception) {
            null
        } ?: return Unit.also { out.head("404 Not Found", "text/plain", 0) }
        file.use {
            val size = it.statSize
            val asked = range?.let(RANGE::find)?.destructured
            val from = asked?.component1()?.toLongOrNull() ?: 0
            val to = (asked?.component2()?.toLongOrNull() ?: Long.MAX_VALUE).coerceAtMost(size - 1)
            if (asked != null && (from >= size || to < from)) return Unit.also { out.head("416 Range Not Satisfiable", "text/plain", 0, "Content-Range: bytes */$size\r\n") }
            if (asked == null) out.head("200 OK", type, size) else out.head("206 Partial Content", type, to - from + 1, "Content-Range: bytes $from-$to/$size\r\n")
            val source = FileInputStream(it.fileDescriptor)
            source.channel.position(from)
            var left = to - from + 1
            val buffer = ByteArray(64 * 1024)
            while (left > 0) {
                val count = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (count < 0) break
                out.write(buffer, 0, count)
                left -= count
            }
        }
    }

    private companion object {
        val RANGE = Regex("bytes=(\\d+)-(\\d*)")
    }
}
