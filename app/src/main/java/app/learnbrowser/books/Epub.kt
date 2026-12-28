package app.learnbrowser.books

import android.net.Uri
import org.xmlpull.v1.XmlPullParser
import java.util.zip.ZipFile

/** Reads what an EPUB file says about itself. Its pages stay in the file as they are. */
internal class Epub(private val zip: ZipFile) {
    private class Item(val path: String, val type: String, val properties: String)

    fun read(): BookInfo {
        val opf = packagePath() ?: broken()
        val folder = opf.substringBeforeLast('/', "")
        val items = mutableMapOf<String, Item>()
        val spine = mutableListOf<String>()
        var title = ""
        var author = ""
        var ncxId: String? = null
        parse(opf) { xml ->
            when (xml.tag) {
                "title" -> if (title.isEmpty()) title = oneLine(xml.text())
                "creator" -> if (author.isEmpty()) author = oneLine(xml.text())
                "item" -> {
                    val id = xml.attribute("id")
                    val href = xml.attribute("href")
                    if (id != null && href != null) {
                        items[id] = Item(resolve(folder, href), xml.attribute("media-type").orEmpty(), xml.attribute("properties").orEmpty())
                    }
                }
                "spine" -> ncxId = xml.attribute("toc")
                "itemref" -> xml.attribute("idref")?.let(spine::add)
            }
        }
        val pages = spine.mapNotNull { items[it]?.path }.distinct().filter { zip.getEntry(it) != null }
        if (pages.isEmpty()) broken()
        checkNotProtected(pages.toSet())

        val nav = items.values.firstOrNull { "nav" in it.properties.split(' ') }
        val ncx = items[ncxId] ?: items.values.firstOrNull { it.type == "application/x-dtbncx+xml" }
        // The contents are a convenience: a book with broken ones still opens.
        val titles = nav?.let { runCatching { navTitles(it.path) }.getOrNull() }?.ifEmpty { null }
            ?: ncx?.let { runCatching { ncxTitles(it.path) }.getOrNull() }.orEmpty()
        return BookInfo(title, author, pages.map { Chapter(it, titles[it]) })
    }

    private fun packagePath(): String? {
        var path: String? = null
        parse("META-INF/container.xml") { if (it.tag == "rootfile" && path == null) path = it.attribute("full-path") }
        return path
    }

    /** Shops encrypt the pages. Many free books encrypt only their fonts, and those can be read. */
    private fun checkNotProtected(pages: Set<String>) {
        if (zip.getEntry("META-INF/encryption.xml") == null) return
        var isProtected = false
        parse("META-INF/encryption.xml") {
            if (it.tag == "cipherreference" && resolve("", it.attribute("URI").orEmpty()) in pages) isProtected = true
        }
        if (isProtected) throw BookException(BookException.Reason.PROTECTED)
    }

    private fun navTitles(path: String): Map<String, String> {
        val folder = path.substringBeforeLast('/', "")
        val titles = linkedMapOf<String, String>()
        var inContents = false
        open(path).use { input ->
            val xml = parserOf(input)
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.tag == "nav") {
                    inContents = xml.attribute("type").let { it == null || it == "toc" }
                } else if (xml.eventType == XmlPullParser.END_TAG && xml.tag == "nav") {
                    inContents = false
                } else if (xml.eventType == XmlPullParser.START_TAG && xml.tag == "a" && inContents) {
                    val target = xml.attribute("href")?.let { resolve(folder, it) } ?: continue
                    val title = oneLine(xml.text())
                    if (title.isNotEmpty()) titles.putIfAbsent(target, title)
                }
            }
        }
        return titles
    }

    private fun ncxTitles(path: String): Map<String, String> {
        val folder = path.substringBeforeLast('/', "")
        val titles = linkedMapOf<String, String>()
        var label = ""
        var inMap = false
        parse(path) { xml ->
            when (xml.tag) {
                "navmap" -> inMap = true
                "pagelist", "navlist" -> inMap = false
                "text" -> if (inMap) label = oneLine(xml.text())
                "content" -> if (inMap && label.isNotEmpty()) {
                    xml.attribute("src")?.let { titles.putIfAbsent(resolve(folder, it), label) }
                }
            }
        }
        return titles
    }

    /** Calls [visit] at every opening tag. */
    private fun parse(path: String, visit: (XmlPullParser) -> Unit) = open(path).use { input ->
        val xml = parserOf(input)
        while (xml.next() != XmlPullParser.END_DOCUMENT) if (xml.eventType == XmlPullParser.START_TAG) visit(xml)
    }

    /** All text inside the current element, which is then finished. */
    private fun XmlPullParser.text(): String = buildString {
        val end = depth
        while (next() != XmlPullParser.END_DOCUMENT && !(eventType == XmlPullParser.END_TAG && depth <= end)) {
            if (eventType == XmlPullParser.TEXT) append(this@text.text)
        }
    }

    private fun open(path: String) = zip.getInputStream(zip.getEntry(path) ?: broken())

    private fun broken(): Nothing = throw BookException(BookException.Reason.BROKEN)

    internal companion object {
        /** Path inside the book of a link that stands in [folder]. */
        fun resolve(folder: String, href: String): String {
            val path = Uri.decode(href.substringBefore('#'))
            val parts = mutableListOf<String>()
            for (part in (if (path.startsWith('/')) path else "$folder/$path").split('/')) {
                when (part) {
                    "", "." -> Unit
                    ".." -> parts.removeLastOrNull()
                    else -> parts += part
                }
            }
            return parts.joinToString("/")
        }
    }
}
