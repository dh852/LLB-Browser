package java.net

import platform.Foundation.NSURLComponents

class URISyntaxException : Exception()

private const val PLAIN = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

internal fun percent(text: String, kept: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val c = (byte.toInt() and 0xFF).toChar()
        if (c in PLAIN || c in kept) append(c) else append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
    }
}

internal fun unpercent(text: String, isStrict: Boolean): String {
    if ('%' !in text) return text
    val out = okio.Buffer()
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '%') {
            val code = if (i + 3 <= text.length) text.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) { out.writeByte(code); i += 3; continue }
            if (isStrict) throw IllegalArgumentException("bad code")
        }
        // Pairs of characters must stay together.
        val end = if (c.isHighSurrogate() && i + 1 < text.length) i + 2 else i + 1
        out.writeUtf8(text.substring(i, end))
        i = end
    }
    return out.readUtf8()
}

object URLEncoder { fun encode(text: String, charset: String) = percent(text, "-_.* ").replace(' ', '+') }
object URLDecoder { fun decode(text: String, charset: String) = unpercent(text.replace('+', ' '), isStrict = true) }

/** Strict about broken addresses, like Java's. */
class URI(text: String) {
    private val parts = NSURLComponents.componentsWithString(text) ?: throw IllegalArgumentException(text)
    val scheme: String? = parts.scheme
    val host: String? = parts.host
    val path: String? = parts.path
    val port: Int = parts.port?.intValue ?: -1
    val authority: String? get() = host?.let { if (port < 0) it else "$it:$port" }
}
