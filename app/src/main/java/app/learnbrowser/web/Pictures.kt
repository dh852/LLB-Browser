package app.learnbrowser.web

import android.content.Context
import android.util.Base64
import android.webkit.MimeTypeMap
import app.learnbrowser.data.Downloads
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/** A picture that the reader holds a finger on. The page's own rights go with it, because some sites give pictures only to their pages. */
data class PagePicture(val url: String, val page: String?, val userAgent: String, val cookies: String?) {
    /** Some pages carry small pictures inside themselves, without an address. */
    val isInside get() = url.startsWith("data:")
}

/** Gets pictures of pages as files that can be kept, copied and shared. */
class Pictures(private val context: Context, private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build()) {
    private val folder = File(context.cacheDir, "pictures")

    /** Blocks. */
    @Throws(IOException::class)
    fun load(picture: PagePicture): File {
        folder.mkdirs()
        // What was copied yesterday is hardly pasted today.
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > DAY }?.forEach { it.deleteRecursively() }
        return if (picture.isInside) unpack(picture.url) else download(picture)
    }

    private fun unpack(url: String): File {
        val head = url.substringBefore(',')
        val body = url.substringAfter(',', "")
        val bytes = try {
            // Inside of addresses a plus sign is no space, but the decoder thinks so.
            val plain = if ('%' in body) URLDecoder.decode(body.replace("+", "%2B"), "UTF-8") else body
            if (head.endsWith(";base64", ignoreCase = true)) Base64.decode(plain, Base64.DEFAULT) else plain.toByteArray()
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        }
        val type = typeOf(bytes, head.removePrefix("data:").substringBefore(';')) ?: throw IOException("no picture")
        return newFile("picture", type).apply { writeBytes(bytes) }
    }

    private fun download(picture: PagePicture): File {
        val request = try {
            Request.Builder().url(picture.url).header("User-Agent", picture.userAgent).header("Accept", "image/avif,image/webp,image/*,*/*;q=0.8").apply {
                picture.page?.takeIf { it.startsWith("http") }?.let { header("Referer", refererFor(it, picture.url)) }
                picture.cookies?.let { header("Cookie", it) }
            }.build()
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        }
        return http.newCall(request).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("answer ${answer.code}")
            val source = answer.body.source()
            source.request(HEAD)
            val head = source.buffer.snapshot(minOf(source.buffer.size, HEAD).toInt()).toByteArray()
            val said = answer.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
            val type = typeOf(head, said) ?: throw IOException("no picture")
            val file = newFile(Downloads.fileName(picture.url, answer.header("Content-Disposition"), type), type)
            try {
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > MAX_SIZE) throw IOException("too big")
                        out.write(buffer, 0, count)
                    }
                }
            } catch (e: IOException) {
                file.delete()
                throw e
            }
            file
        }
    }

    /** Each file has a folder of its own, so that it keeps its name. */
    private fun newFile(name: String, type: String): File {
        val ending = ENDINGS[type] ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "jpg"
        val now = name.substringAfterLast('.', "").lowercase()
        val isRight = now == ending || now == "jpeg" && ending == "jpg"
        // "photo.jpg" that is really a WebP picture would not open in some apps.
        val base = if (now in ENDINGS.values || now == "jpeg") name.substringBeforeLast('.') else name
        val place = File(folder, System.nanoTime().toString()).apply { mkdirs() }
        return File(place, if (isRight) name else "$base.$ending")
    }

    companion object {
        private const val DAY = 24 * 3600 * 1000L
        private const val HEAD = 512L
        private const val MAX_SIZE = 100L * 1024 * 1024
        private val ENDINGS = mapOf(
            "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "image/avif" to "avif",
            "image/svg+xml" to "svg", "image/bmp" to "bmp", "image/heic" to "heic",
        )

        /** Other sites learn only from which site the picture was asked for, as browsers do it. */
        internal fun refererFor(page: String, picture: String): String {
            fun origin(url: String) = Regex("^https?://[^/?#]+").find(url)?.value.orEmpty()
            return if (origin(page) == origin(picture)) page.substringBefore('#') else origin(page) + "/"
        }

        /** What the first bytes say counts more than what the site says. Null when it is no picture, for example a page with an error. */
        internal fun typeOf(head: ByteArray, said: String): String? {
            val text = String(head, 0, minOf(head.size, HEAD.toInt()), Charsets.ISO_8859_1)
            return when {
                text.startsWith("\u00ff\u00d8\u00ff") -> "image/jpeg"
                text.startsWith("\u0089PNG") -> "image/png"
                text.startsWith("GIF8") -> "image/gif"
                text.startsWith("RIFF") && text.startsWith("WEBP", 8) -> "image/webp"
                text.startsWith("ftypavi", 4) -> "image/avif"
                text.startsWith("ftyphei", 4) || text.startsWith("ftypmif1", 4) -> "image/heic"
                text.startsWith("BM") && said.startsWith("image/") -> "image/bmp"
                "<svg" in text && "<html" !in text.lowercase() -> "image/svg+xml"
                said.startsWith("image/") && !text.trimStart().startsWith("<") -> said
                else -> null
            }
        }
    }
}
