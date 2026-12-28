package app.learnbrowser

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.books.Book
import app.learnbrowser.books.BookException
import app.learnbrowser.books.BookPages
import app.learnbrowser.books.BookStore
import app.learnbrowser.books.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class BooksTest {
    private val store = BookStore(ApplicationProvider.getApplicationContext<Application>())
    private val pages = BookPages(ApplicationProvider.getApplicationContext(), store)

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            files.forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()) }
        }
    }.toByteArray()

    private fun add(data: ByteArray, name: String = "my book.epub") = store.add(data.inputStream(), name)
    private fun load(url: String) = pages.respond(Uri.parse(url))
    private fun text(url: String) = load(url).data.readBytes().decodeToString()
    private fun url(book: Book, path: String) = "https://${BookPages.HOST}/${book.id}/$path"

    private val epub = arrayOf(
        "META-INF/container.xml" to """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
            <rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""",
        "OEBPS/book.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/">
            <metadata><dc:title>The  Quiet &amp; the Loud</dc:title><dc:creator>Ann Lee</dc:creator></metadata>
            <manifest><item id="a" href="text/one%20first.xhtml" media-type="application/xhtml+xml"/>
            <item id="b" href="text/two.xhtml" media-type="application/xhtml+xml"/>
            <item id="c" href="text/three.xhtml" media-type="application/xhtml+xml"/>
            <item id="gone" href="text/gone.xhtml" media-type="application/xhtml+xml"/>
            <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/></manifest>
            <spine toc="ncx"><itemref idref="a"/><itemref idref="b"/><itemref idref="gone"/><itemref idref="c"/></spine></package>""",
        "OEBPS/toc.ncx" to """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><docTitle><text>Not a chapter</text></docTitle><navMap>
            <navPoint><navLabel><text>Chapter One</text></navLabel><content src="text/one%20first.xhtml#start"/></navPoint>
            <navPoint><navLabel><text>Chapter Three</text></navLabel><content src="text/three.xhtml"/></navPoint></navMap></ncx>""",
        "OEBPS/text/one first.xhtml" to """<?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.1//EN" "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd">
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title/><link rel="stylesheet" href="../s.css"/></head>
            <body><a id="start"/><p class="x">First&nbsp;words.<br/>It's here.</p></body></html>""",
        "OEBPS/text/two.xhtml" to "<html><head><title>T</title><style>p{color:red}</style></head><body><p>Second words.</p></body></html>",
        "OEBPS/text/three.xhtml" to "<html><head></head><body><p>Third words.</p></body></html>",
        "OEBPS/s.css" to "p{margin:0}",
    )

    @Test
    fun `an epub opens with its title, contents and pages`() {
        val book = add(zip(*epub))
        assertEquals("The Quiet & the Loud", book.info.title)
        assertEquals("Ann Lee", book.info.author)
        assertEquals(listOf("Chapter One", null, "Chapter Three"), book.info.chapters.map { it.title })
        assertEquals(url(book, "OEBPS/text/one%20first.xhtml"), pages.urlOf(book))

        val first = text(pages.urlOf(book))
        assertTrue("an XML line before the document type spoils the layout", first.startsWith("<!DOCTYPE"))
        assertTrue(first, "<title>The Quiet &amp; the Loud · Chapter One</title>" in first)
        assertFalse("<title/>" in first)
        assertTrue("<a id=\"start\"></a>" in first && "<br/>" in first)
        assertTrue(url(book, "OEBPS/text/two.xhtml") in first)
        assertFalse("the first page has nothing before it", "Назад" in first || "Back" in first)
        assertEquals("text/css", load(url(book, "OEBPS/s.css")).mimeType)
        assertEquals(404, load(url(book, "OEBPS/none.png")).statusCode)
        assertEquals(404, load("https://${BookPages.HOST}/../../secret").statusCode)
        assertTrue("default-src 'none'" in load(pages.urlOf(book)).responseHeaders["Content-Security-Policy"]!!)

        val contents = text(pages.contentsUrl(book.id))
        assertTrue("Chapter One" in contents && "Chapter Three" in contents && "Ann Lee" in contents)
    }

    @Test
    fun `the same book is kept once, with the place in it, until it is removed`() {
        val book = add(zip(*epub))
        store.savePlace(book.id, Place(2, 0.4f))
        assertEquals(book, add(zip(*epub)))
        val later = BookStore(ApplicationProvider.getApplicationContext<Application>())
        assertEquals(listOf(book), later.all())
        assertEquals(Place(2, 0.4f), later.place(book.id))
        assertTrue(pages.urlOf(book).endsWith("three.xhtml"))
        store.remove(book.id)
        assertTrue(store.all().isEmpty())
        assertEquals(404, load(url(book, "OEBPS/s.css")).statusCode)
    }

    @Test
    fun `AI gets the end of earlier chapters and never a later one`() {
        val book = add(zip(*epub))
        assertEquals("", pages.textBefore(url(book, "OEBPS/text/one%20first.xhtml"), 1000))
        val before = pages.textBefore(url(book, "OEBPS/text/three.xhtml") + "#x", 1000)
        assertTrue(before, before.startsWith("First") && before.endsWith("Second words."))
        assertFalse("color" in before)
        assertEquals("words.", pages.textBefore(url(book, "OEBPS/text/three.xhtml"), 8))
        assertEquals("", pages.textBefore(pages.contentsUrl(book.id), 1000))
    }

    @Test
    fun `books locked by a shop are refused, ones with only fonts locked are not`() {
        fun lock(file: String) = "META-INF/encryption.xml" to
            """<encryption xmlns:enc="http://www.w3.org/2001/04/xmlenc#"><enc:EncryptedData><enc:CipherData><enc:CipherReference URI="$file"/></enc:CipherData></enc:EncryptedData></encryption>"""
        val error = assertThrows(BookException::class.java) { add(zip(*epub, lock("OEBPS/text/two.xhtml"))) }
        assertEquals(BookException.Reason.PROTECTED, error.reason)
        add(zip(*epub, lock("OEBPS/font.otf")))
    }

    @Test
    fun `broken and foreign files are told apart`() {
        fun reason(data: ByteArray) = assertThrows(BookException::class.java) { add(data) }.reason
        assertEquals(BookException.Reason.UNKNOWN_FORMAT, reason("%PDF-1.7".toByteArray()))
        assertEquals(BookException.Reason.UNKNOWN_FORMAT, reason(ByteArray(0)))
        assertEquals(BookException.Reason.UNKNOWN_FORMAT, reason(zip("a.txt" to "a")))
        assertEquals(BookException.Reason.BROKEN, reason("PK\u0003\u0004 cut off".toByteArray()))
        assertEquals(BookException.Reason.BROKEN, reason(zip("META-INF/container.xml" to "<container/>")))
        assertTrue(store.all().isEmpty())
    }

    private val long = "Слово за слово. ".repeat(300)
    private fun fb2(encoding: String = "utf-8") = """<?xml version="1.0" encoding="$encoding"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink"><description><title-info>
        <author><first-name>Иван</first-name><last-name>Петров</last-name></author><book-title>Тихая ночь</book-title>
        <coverpage><image l:href="#cover.png"/></coverpage></title-info><document-info><author><nickname>scan</nickname></author></document-info></description>
        <body><title><p>Тихая ночь</p></title>
        <section><title><p>Часть 1</p></title>
          <section><title><p>Глава 1</p><p>Начало</p></title><p>Он &lt;ждал&gt; <emphasis>долго</emphasis>.<a l:href="#n1" type="note">[1]</a></p><empty-line/><p>$long</p></section>
          <section><title><p>Глава 2</p></title><poem><stanza><v>Строка</v></stanza></poem><p id="here">$long</p></section>
          <section><p>Короткая сцена.</p></section><section><p>Ещё одна.</p></section>
        </section>
        <section><title><p>Эпилог</p></title><p>Конец, см. <a l:href="#here">выше</a> и <a l:href="#nowhere">нигде</a>.</p><image l:href="#cover.png"/></section></body>
        <body name="notes"><title><p>Примечания</p></title><section id="n1"><title><p>1</p></title><p>Сноска.</p></section></body>
        <binary id="cover.png" content-type="image/png">iVBORw0KGgo=</binary></FictionBook>"""

    @Test
    fun `an fb2 is divided into chapters`() {
        val book = add(fb2().toByteArray(), "x.fb2")
        assertEquals("Тихая ночь" to "Иван Петров", book.info.title to book.info.author)
        assertEquals(
            listOf("Часть 1. Глава 1 Начало", "Глава 2", null, "Эпилог"), book.info.chapters.map { it.title },
        )
        val first = text(pages.urlOf(book))
        assertTrue(first, "Он &lt;ждал&gt; <em>долго</em>." in first)
        assertTrue("<img src=\"images/1.png\"" in first)
        assertTrue("href=\"notes.html#n1\"" in first)
        assertEquals("image/png", load(url(book, "images/1.png")).mimeType)
        val notes = text(url(book, "notes.html"))
        assertTrue(notes, "<a id=\"n1\"></a>" in notes && "Сноска." in notes)
        val scenes = text(url(book, book.info.chapters[2].path))
        assertTrue("short scenes stay together", "Короткая сцена." in scenes && "Ещё одна." in scenes)
        val end = text(url(book, book.info.chapters[3].path))
        assertTrue(end, "href=\"${book.info.chapters[1].path}#here\"" in end && "<a>нигде</a>" in end)
    }

    @Test
    fun `an old encoding and a zip around the fb2 are fine`() {
        val old = fb2("windows-1251").toByteArray(charset("windows-1251"))
        assertEquals("Тихая ночь", add(old).info.title)
        assertEquals("Тихая ночь", add(zip("book.fb2" to fb2())).info.title)
    }

    @Test
    fun `text without chapters is divided into pages`() {
        val body = "<p>$long</p>".repeat(40)
        val book = add("<FictionBook><body><section>$body</section></body></FictionBook>".toByteArray(), "Моя книга.fb2")
        assertEquals("Моя книга", book.info.title)
        assertTrue("${book.info.chapters.size}", book.info.chapters.size in 3..5)
        assertNull(book.info.chapters[1].title)
        assertTrue(BookPages.HOST in text(pages.contentsUrl(book.id)))
    }

    @Test
    fun `sites cannot pass for books`() {
        assertTrue(BookPages.isBook("https://${BookPages.HOST}/1/"))
        assertFalse(BookPages.isBook("https://${BookPages.HOST}.evil.com/1/"))
        assertFalse(BookPages.isBook("https://evil.com/https://${BookPages.HOST}/"))
        assertNull(pages.chapterAt("https://evil.com/"))
    }
}
