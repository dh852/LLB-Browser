package app.learnbrowser.books

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.text.Html
import android.webkit.WebResourceResponse
import app.learnbrowser.R
import java.io.ByteArrayInputStream

/**
 * Shows books as pages of a site that exists only inside the app, so everything that works on
 * sites works on books. The site has no scripts and no way out to the internet: a book cannot
 * tell anyone that it is being read.
 */
class BookPages(private val context: Context, val store: BookStore) {
    /** The page to continue a book from. */
    fun urlOf(book: Book): String = urlOf(book, store.place(book.id).chapter.coerceIn(book.info.chapters.indices))

    fun contentsUrl(id: String) = "https://$HOST/$id/"

    private fun urlOf(book: Book, chapter: Int) =
        contentsUrl(book.id) + book.info.chapters[chapter].path.split('/').joinToString("/") { Uri.encode(it) }

    /** Called by the browser from its own thread. */
    fun respond(url: Uri): WebResourceResponse {
        val id = idOf(url)
        val book = id?.let(store::find) ?: return page(404, context.getString(R.string.book_gone), "")
        val path = url.path.orEmpty().removePrefix("/$id").removePrefix("/")
        if (path.isEmpty()) return page(200, book.info.title, contents(book))
        val data = store.read(book.id, path) ?: return page(404, context.getString(R.string.book_gone), "")
        val chapter = book.info.chapters.indexOfFirst { it.path == path }
        val type = typeOf(path)
        if (chapter < 0 && type != HTML) return response(200, type, data)
        return response(200, HTML, chapterPage(book, chapter, decode(data)).toByteArray())
    }

    /** The end of what comes before this page, for the AI: it was read, although it is not on the page. */
    fun textBefore(url: String, max: Int): String {
        val (book, chapter) = chapterAt(url) ?: return ""
        val parts = ArrayDeque<String>()
        var size = 0
        for (i in chapter - 1 downTo 0) {
            if (size >= max) break
            val html = store.read(book.id, book.info.chapters[i].path)?.let(::decode) ?: continue
            val text = Html.fromHtml(html.replace(NOT_TEXT, ""), Html.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").trim()
            if (text.isEmpty()) continue
            parts.addFirst(text)
            size += text.length + 1
        }
        val text = parts.joinToString("\n")
        if (text.length <= max) return text
        val cut = text.takeLast(max)
        return cut.substring(cut.indexOfFirst { it.isWhitespace() } + 1)
    }

    /** The book and the number of its page at this address, or null if this is not a page to read. */
    fun chapterAt(url: String): Pair<Book, Int>? {
        val uri = Uri.parse(url)
        val book = idOf(uri)?.let(store::find) ?: return null
        val path = uri.path.orEmpty().removePrefix("/${book.id}/")
        val chapter = book.info.chapters.indexOfFirst { it.path == path }
        return if (chapter < 0) null else book to chapter
    }

    private fun chapterPage(book: Book, chapter: Int, source: String): String {
        val name = book.info.chapters.getOrNull(chapter)?.title
        val title = if (name == null || name == book.info.title) book.info.title else "${book.info.title} · $name"
        val html = source
            .replace(XML_DECLARATION, "")
            // In HTML a tag such as <title/> would stay open and swallow the page.
            .replace(SELF_CLOSED) { m ->
                if (m.groupValues[1].lowercase() in VOID) m.value else "<${m.groupValues[1]}${m.groupValues[2]}></${m.groupValues[1]}>"
            }
            .replace(TITLE, "")
        val head = head(title)
        val headTag = HEAD.find(html)
        val withHead = if (headTag != null) html.replaceRange(headTag.range, headTag.value + head)
        else "<!doctype html><head>$head</head>$html"
        val end = withHead.lastIndexOf("</body", ignoreCase = true).let { if (it < 0) withHead.length else it }
        return withHead.substring(0, end) + navigation(book, chapter) + withHead.substring(end)
    }

    private fun navigation(book: Book, chapter: Int) = buildString {
        append("<nav class=\"reader-links\">")
        if (chapter > 0) append(link(urlOf(book, chapter - 1), "‹ " + context.getString(R.string.previous_chapter)))
        append(link(contentsUrl(book.id), context.getString(R.string.contents)))
        if (chapter in 0 until book.info.chapters.lastIndex) {
            append(link(urlOf(book, chapter + 1), context.getString(R.string.next_chapter) + " ›").replaceFirst("<a", "<a rel=\"next\""))
        }
        append("</nav>")
    }

    /** The app opens these links even while taps translate words. */
    private fun link(url: String, text: String) = "<a data-reader-link href=\"${escape(url)}\">${escape(text)}</a>"

    private fun contents(book: Book): String {
        val now = store.place(book.id).chapter
        val chapters = book.info.chapters.withIndex()
        val named = chapters.filter { it.value.title != null }
        // The page being read may have no name of its own; then it belongs to the last named one before it.
        val current = named.lastOrNull { it.index <= now }?.index
        return buildString {
            append("<h1>").append(escape(book.info.title)).append("</h1>")
            if (book.info.author.isNotEmpty()) append("<p>").append(escape(book.info.author)).append("</p>")
            append("<nav class=\"reader-contents\">")
            for ((i, chapter) in named.ifEmpty { chapters.toList() }) {
                val name = chapter.title ?: context.getString(R.string.page_number, i + 1)
                val mark = if (i == current || (named.isEmpty() && i == now)) " class=\"now\"" else ""
                append(link(urlOf(book, i), name).replaceFirst("<a", "<a$mark"))
            }
            append("</nav>")
        }
    }

    private fun page(status: Int, title: String, body: String) = response(
        status, HTML,
        "<!doctype html><html><head>${head(title)}</head><body>${body.ifEmpty { "<h2>${escape(title)}</h2>" }}</body></html>".toByteArray(),
    )

    private fun head(title: String): String {
        val isDark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<title>${escape(title)}</title><style>$STYLE${if (isDark) DARK else ""}</style>"
    }

    private fun response(status: Int, type: String, data: ByteArray) = WebResourceResponse(
        type, if (type == HTML || type == "text/css") "utf-8" else null, status, if (status == 200) "OK" else "Not Found",
        mapOf(
            "Content-Security-Policy" to
                "default-src 'none'; img-src 'self' data:; media-src 'self'; font-src 'self' data:; style-src 'self' 'unsafe-inline'; form-action 'none'",
            "Cache-Control" to "no-store",
        ),
        ByteArrayInputStream(data),
    )

    companion object {
        /** ".invalid" is reserved for names that never lead anywhere. */
        const val HOST = "book.reader.invalid"
        private const val HTML = "text/html"

        fun isBook(url: String?) = url != null && url.startsWith("https://$HOST/")

        fun idOf(url: Uri): String? = if (url.host == HOST) url.pathSegments.firstOrNull() else null

        private val XML_DECLARATION = Regex("^\\s*<\\?xml[^>]*\\?>\\s*")
        private val SELF_CLOSED = Regex("<([A-Za-z][\\w:.-]*+)((?:\"[^\"]*+\"|'[^']*+'|[^'\"<>/]++|/(?!>))*+)/>")
        private val TITLE = Regex("<title\\b[^>]*>.*?</title\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val HEAD = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val NOT_TEXT = Regex(
            "^\\s*<\\?xml[^>]*\\?>|<(head|style|script)\\b[^>]*>.*?</\\1\\s*>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")

        /** Books come in UTF-8 or say what else they use. */
        internal fun decode(data: ByteArray): String {
            fun at(i: Int) = data.getOrNull(i)?.toInt()?.and(0xFF)
            if (at(0) == 0xFE && at(1) == 0xFF || at(0) == 0xFF && at(1) == 0xFE) return String(data, Charsets.UTF_16)
            val start = String(data, 0, minOf(data.size, 1024), Charsets.ISO_8859_1)
            val name = Regex("^\\s*<\\?xml[^>]*encoding=[\"']([\\w-]+)").find(start)?.groupValues?.get(1)
            val charset = name?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
            return String(data, charset).removePrefix("\uFEFF")
        }

        private fun typeOf(path: String) = when (path.substringAfterLast('.').lowercase()) {
            "html", "xhtml", "htm", "xml" -> HTML
            "css" -> "text/css"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "mp3" -> "audio/mpeg"
            else -> "application/octet-stream"
        }

        private const val STYLE = """
body{margin:0 auto!important;padding:20px 18px 24px!important;max-width:42em;font:1.15rem/1.6 serif;overflow-wrap:break-word}
img,svg,video{max-width:100%!important;height:auto!important}
pre{white-space:pre-wrap}
h2{line-height:1.3}
blockquote{margin:1em 0 1em 1.5em}
.text-author{text-align:right;font-style:italic}
.stanza{margin:1em 0 1em 1.5em}.v{margin:0}
.gap{height:1.2em}
.reader-links{display:flex;gap:8px;margin-top:40px;font:1rem/1.3 sans-serif}
.reader-links a{flex:1;padding:14px 6px;border-radius:14px;background:#ede6f5;text-align:center}
.reader-contents{font:1.05rem/1.35 sans-serif}
.reader-contents a{display:block;padding:13px 10px;border-radius:12px}
.reader-contents .now{background:#ede6f5;font-weight:bold}
body .reader-links a,body .reader-contents a{color:#5a3a7c;text-decoration:none}
"""
        private const val DARK = """
html{background:#141218!important}
body{background:none!important;color:#e6e0e9!important}
body *{color:inherit!important;background-color:transparent!important}
body a,body .reader-links a,body .reader-contents a{color:#cdb0ea!important}
body .reader-links a,body .reader-contents .now{background-color:#2f2938!important}
"""
    }
}
