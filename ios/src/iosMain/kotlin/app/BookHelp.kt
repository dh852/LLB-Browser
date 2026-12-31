package app.learnbrowser.books

import org.xmlpull.v1.XmlPullParser

/** An answer to the browser about a page or a file of a book. */
class WebResourceResponse(val type: String, val encoding: String?, val status: Int, @Suppress("UNUSED_PARAMETER") reason: String, val headers: Map<String, String>, input: java.io.InputStream) {
    val data = input.readBytes()
}

private val BLOCKS = Regex("</?(p|div|h[1-6]|li|tr|blockquote|section|br)\\b[^>]*>", RegexOption.IGNORE_CASE)

/** The text of a page without its tags, line by line. */
internal fun plainText(html: String): String = html.replace(Regex("\\s+"), " ").replace(BLOCKS, "\n").replace(Regex("<[^>]*>"), "").let(XmlPullParser::plain)
    .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
