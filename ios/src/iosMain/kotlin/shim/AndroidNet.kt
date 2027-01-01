package android.net

import java.net.percent
import java.net.unpercent

/** An address, read the forgiving way Android does it. */
class Uri private constructor(private val text: String) {
    val scheme: String? = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(text)?.groupValues?.get(1)
    private val rest = if (scheme == null) text else text.substring(scheme.length + 1)
    private val plain = rest.substringBefore('#').substringBefore('?')
    val authority: String? = if (plain.startsWith("//")) plain.substring(2).substringBefore('/') else null
    val host: String? get() = authority?.substringAfterLast('@')?.let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
    val path: String? get() = (if (authority != null) plain.substring(2 + authority.length) else plain.takeIf { scheme == null || it.startsWith("/") })?.let { decode(it) }
    val query: String? get() = rest.substringBefore('#').substringAfter('?', "").ifEmpty { null }
    val pathSegments: List<String> get() = (if (authority != null) plain.substring(2 + authority.length) else plain).split('/').filter { it.isNotEmpty() }.map(::decode)
    val lastPathSegment: String? get() = pathSegments.lastOrNull()
    override fun equals(other: Any?) = other is Uri && other.text == text
    override fun hashCode() = text.hashCode()
    override fun toString() = text

    companion object {
        fun parse(text: String) = Uri(text)
        fun fromFile(file: java.io.File) = Uri("file://" + percent(file.path, "/-._~!$&'()*,="))
        fun encode(text: String): String = percent(text, "-._~!'()*")
        fun decode(text: String): String = unpercent(text, isStrict = false)
    }
}
