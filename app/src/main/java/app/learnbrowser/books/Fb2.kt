package app.learnbrowser.books

import android.util.Base64
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Turns an FB2 file, which is one long XML document, into pages the browser can show.
 * The result goes into a zip, so that afterwards it is read the same way as EPUB.
 */
internal class Fb2(input: InputStream, private val out: ZipOutputStream) {
    private class Page(val path: String, val html: String, val title: String?)

    private val xml = parserOf(input)
    private val pages = mutableListOf<Page>()

    /** Where the element with this id ended up. */
    private val pageOfId = mutableMapOf<String, String>()
    private val images = mutableMapOf<String, String>()

    private var html = StringBuilder()
    private var letters = 0
    private var titles = mutableListOf<String>()
    private var hasBody = false
    private var inNotes = false

    private var bookTitle = ""
    private var author = ""
    private var cover: String? = null

    fun convert(): BookInfo {
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG) continue
            when (xml.tag) {
                "title-info" -> readTitleInfo()
                "body" -> if (xml.attribute("name") in NOTES) readNotes() else readBody()
                "binary" -> readImage()
            }
        }
        if (pages.none { it.path != NOTES_PAGE }) throw BookException(BookException.Reason.BROKEN)
        pages.forEach { page ->
            out.putNextEntry(ZipEntry(page.path))
            out.write(withLinks(page).toByteArray())
            out.closeEntry()
        }
        return BookInfo(bookTitle, author, pages.filter { it.path != NOTES_PAGE }.map { Chapter(it.path, it.title) })
    }

    private fun readTitleInfo() = inside { tag ->
        when (tag) {
            "book-title" -> bookTitle = oneLine(text())
            "author" -> {
                val names = mutableMapOf<String, String>()
                inside { names[it] = oneLine(text()) }
                val name = listOfNotNull(names["first-name"], names["middle-name"], names["last-name"])
                    .filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { names["nickname"].orEmpty() }
                if (name.isNotEmpty()) author = if (author.isEmpty()) name else "$author, $name"
            }
            "coverpage" -> inside { if (it == "image") cover = cover ?: xml.attribute("href") }
        }
    }

    private fun readBody() {
        if (pages.none { it.path != NOTES_PAGE }) cover?.let(::image)
        section(level = 0)
        finishPage()
    }

    /**
     * A chapter is a section without sections in it. The title of a part goes with its first chapter,
     * and scenes too short for a page of their own stay together.
     */
    private fun section(level: Int) {
        var hasSections = false
        inside { tag ->
            if (tag == "section") {
                hasSections = true
                remember(xml.attribute("id"))
                section(level + 1)
            } else {
                block(tag)
                // This is the title of the whole book.
                if (level == 0) titles.clear()
                // Text without chapters is only divided: the next page has no title of its own.
                if (letters > LONG_PAGE) finishPage()
            }
        }
        if (hasSections || level == 1 || letters >= SHORT_PAGE) finishPage()
    }

    private fun finishPage() {
        if (html.isBlank() || (letters == 0 && "<img" !in html)) return
        pages += Page(path(), html.toString(), titles.joinToString(". ").ifEmpty { null })
        html = StringBuilder()
        letters = 0
        titles = mutableListOf()
        hasBody = false
    }

    /** The file that is being written now. */
    private fun path() = if (inNotes) NOTES_PAGE else "page${pages.size + 1}.html"

    private fun readNotes() {
        val chapter = html
        val before = letters
        html = StringBuilder()
        inNotes = true
        // Their titles are numbers, not names of chapters.
        hasBody = true
        inside { tag ->
            if (tag == "section") {
                remember(xml.attribute("id"))
                inside { if (it == "section") inside(::block) else block(it) }
                html.append("<hr>")
            } else {
                block(tag)
            }
        }
        val old = pages.indexOfFirst { it.path == NOTES_PAGE }
        if (old >= 0) pages[old] = Page(NOTES_PAGE, pages[old].html + html, null) else pages += Page(NOTES_PAGE, html.toString(), null)
        html = chapter
        letters = before
        inNotes = false
        hasBody = false
    }

    private fun remember(id: String?) {
        if (id == null) return
        pageOfId[id] = path()
        html.append("<a id=\"").append(escape(id)).append("\"></a>")
    }

    private fun block(tag: String) {
        if (tag != "title" && tag != "p") remember(xml.attribute("id"))
        when (tag) {
            "title" -> {
                val lines = mutableListOf<String>()
                html.append("<h2>")
                inside {
                    if (it == "empty-line") return@inside
                    if (lines.isNotEmpty()) html.append("<br>")
                    val from = html.length
                    content()
                    lines += oneLine(html.substring(from).replace(Regex("<a [^>]*type=\"note\".*?</a>|<[^>]*>"), ""))
                }
                html.append("</h2>\n")
                val title = lines.filter { it.isNotEmpty() }.joinToString(" ")
                if (!hasBody && title.isNotEmpty()) titles += unescape(title)
            }
            "p", "date" -> {
                hasBody = true
                html.append("<p")
                xml.attribute("id")?.let { pageOfId[it] = path(); html.append(" id=\"").append(escape(it)).append('"') }
                html.append('>')
                content()
                html.append("</p>\n")
            }
            "v", "text-author" -> wrap("p class=\"$tag\"", "p") { content() }
            "subtitle" -> wrap("h3") { content() }
            "epigraph", "cite", "annotation" -> wrap("blockquote") { inside(::block) }
            "poem", "stanza" -> wrap("div class=\"$tag\"", "div") { inside(::block) }
            "empty-line" -> html.append("<div class=\"gap\"></div>")
            "image" -> xml.attribute("href")?.let(::image)
            "table" -> wrap("table") {
                inside { row ->
                    if (row == "tr") wrap("tr") { inside { if (it == "th" || it == "td") wrap(it) { content() } } }
                }
            }
            "section" -> inside(::block)
            else -> wrap("p") { content() }
        }
    }

    /** Text of the current element with what stands inside the line. */
    private fun content() {
        val end = xml.depth
        while (xml.next() != XmlPullParser.END_DOCUMENT && !(xml.eventType == XmlPullParser.END_TAG && xml.depth <= end)) {
            if (xml.eventType == XmlPullParser.TEXT) {
                html.append(escape(xml.text))
                letters += xml.text.length
            } else if (xml.eventType == XmlPullParser.START_TAG) {
                val inline = INLINE[xml.tag]
                when {
                    inline != null -> wrap(inline) { content() }
                    xml.tag == "image" -> xml.attribute("href")?.let(::image)
                    xml.tag == "a" -> {
                        val type = if (xml.attribute("type") == "note") " type=\"note\"" else ""
                        wrap("a$type href=\"${escape(xml.attribute("href").orEmpty())}\"", "a") { content() }
                    }
                    else -> content()
                }
            }
        }
    }

    private fun image(href: String) {
        html.append("<img src=\"").append(escape(href)).append("\" alt=\"\">")
    }

    private fun wrap(open: String, close: String = open, write: () -> Unit) {
        html.append('<').append(open).append('>')
        write()
        html.append("</").append(close).append('>')
    }

    private fun readImage() {
        val id = xml.attribute("id") ?: return
        val type = xml.attribute("content-type").orEmpty()
        val name = "images/${images.size + 1}." + if ("png" in type) "png" else if ("gif" in type) "gif" else "jpg"
        val data = runCatching { Base64.decode(text(), Base64.DEFAULT) }.getOrNull() ?: return
        out.putNextEntry(ZipEntry(name))
        out.write(data)
        out.closeEntry()
        images[id] = name
    }

    /** Only now is it known where the links inside the book lead. */
    private fun withLinks(page: Page): String = page.html
        .replace(Regex("<img src=\"#([^\"]*)\"")) { m ->
            images[unescape(m.groupValues[1])]?.let { "<img src=\"$it\"" } ?: "<img hidden"
        }
        .replace(Regex(" href=\"#([^\"]*)\"")) { m ->
            val target = pageOfId[unescape(m.groupValues[1])]
            if (target == null) "" else " href=\"$target#${m.groupValues[1]}\""
        }

    /** Calls [visit] for every child of the current element; what it does not read is skipped. */
    private fun inside(visit: (String) -> Unit) {
        val end = xml.depth
        while (xml.next() != XmlPullParser.END_DOCUMENT && !(xml.eventType == XmlPullParser.END_TAG && xml.depth <= end)) {
            if (xml.eventType == XmlPullParser.START_TAG && xml.depth == end + 1) visit(xml.tag)
        }
    }

    private fun text(): String = buildString {
        val end = xml.depth
        while (xml.next() != XmlPullParser.END_DOCUMENT && !(xml.eventType == XmlPullParser.END_TAG && xml.depth <= end)) {
            if (xml.eventType == XmlPullParser.TEXT) append(xml.text)
        }
    }

    private fun unescape(text: String) =
        text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

    internal companion object {
        const val NOTES_PAGE = "notes.html"
        private val NOTES = setOf("notes", "comments", "footnotes")
        private val INLINE = mapOf(
            "emphasis" to "em", "strong" to "strong", "strikethrough" to "s", "sub" to "sub", "sup" to "sup", "code" to "code",
        )

        /** In letters. A shorter page is joined with the next one, a longer one is divided. */
        const val SHORT_PAGE = 4_000
        const val LONG_PAGE = 60_000
    }
}
