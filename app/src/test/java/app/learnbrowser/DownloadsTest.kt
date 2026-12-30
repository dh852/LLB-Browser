package app.learnbrowser

import app.learnbrowser.data.Downloads
import app.learnbrowser.files.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DownloadsTest {
    private fun name(url: String, disposition: String? = null, type: String = "") = Downloads.fileName(url, disposition, type)

    @Test
    fun `the name comes from the site or from the link`() {
        assertEquals("Book one.epub", name("https://a.com/get?id=1", "attachment; filename=\"Book one.epub\""))
        assertEquals("Книга.fb2", name("https://a.com/1", "attachment; filename=\"x.fb2\"; filename*=UTF-8''%D0%9A%D0%BD%D0%B8%D0%B3%D0%B0.fb2"))
        assertEquals("story.epub", name("https://a.com/files/story.epub?x=1"))
        assertEquals("story.epub", name("https://a.com/files/story", type = "application/epub+zip"))
        assertEquals("file", name("https://a.com/"))
    }

    @Test
    fun `a name cannot lead to another folder or be too long`() {
        assertEquals("_.._evil.epub", name("https://a.com/", "attachment; filename=\"../../evil.epub\""))
        val long = name("https://a.com/" + "a".repeat(400) + ".epub")
        assertTrue(long.length <= 120 && long.endsWith(".epub"))
    }

    @Test
    fun `files made by the page itself cannot be saved`() {
        assertFalse(Downloads.offer("blob:https://a.com/1", null, null, 0, "", null).canBeSaved)
        assertFalse(Downloads.offer("data:text/plain,hi", null, null, 0, "", null).canBeSaved)
        val book = Downloads.offer("https://a.com/b.epub", null, "application/octet-stream", 5, "", null)
        assertTrue(book.canBeSaved)
        assertEquals("application/epub+zip", book.type)
    }

    @Test
    fun `books are recognised by name`() {
        fun isBook(name: String, type: String = "") = Entry.isBook(name, type)
        assertTrue(listOf("a.epub", "a.FB2", "a.fb2.zip").all { isBook(it) })
        assertTrue(isBook("noname", "application/epub+zip"))
        assertFalse(isBook("a.zip"))
    }
}
