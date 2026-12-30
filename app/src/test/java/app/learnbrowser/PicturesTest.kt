package app.learnbrowser

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.web.PagePicture
import app.learnbrowser.web.Pictures
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class PicturesTest {
    private val pictures = Pictures(ApplicationProvider.getApplicationContext<Application>())
    private val server = MockWebServer()
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(2000) { it.toByte() }

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun answer(body: ByteArray, type: String) = server.enqueue(MockResponse.Builder().body(Buffer().write(body)).addHeader("Content-Type", type).build())
    private fun picture(path: String, page: String = "https://site.com/story?id=1") = PagePicture(server.url(path).toString(), page, "Agent", "a=1")

    @Test
    fun `a picture without a name in its address gets a right one`() {
        answer(jpeg, "image/jpeg")
        val file = pictures.load(picture("/images?q=tbn:1&s=10"))
        assertEquals("images.jpg", file.name)
        assertArrayEquals(jpeg, file.readBytes())
        val request = server.takeRequest()
        assertEquals("a=1", request.headers["Cookie"])
        assertEquals("other sites do not learn the page", "https://site.com/", request.headers["Referer"])
    }

    @Test
    fun `the ending follows what the picture really is`() {
        answer("RIFF1234WEBPVP8 ".toByteArray(), "image/jpeg")
        assertEquals("cat.webp", pictures.load(picture("/cat.jpg")).name)
        answer(jpeg, "application/octet-stream")
        assertEquals("Cat.jpeg", pictures.load(picture("/Cat.jpeg")).name)
    }

    @Test
    fun `a page with an error is not a picture`() {
        answer("<html>Forbidden</html>".toByteArray(), "image/jpeg")
        assertThrows(IOException::class.java) { pictures.load(picture("/cat.jpg")) }
        assertNull(Pictures.typeOf("<!doctype html><svg>".toByteArray() + "<html>".toByteArray(), "text/html"))
    }

    @Test
    fun `pictures inside the page need no internet`() {
        fun load(url: String) = pictures.load(PagePicture(url, null, "", null))
        assertEquals("picture.gif", load("data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP%2F%2F%2FyH5BAEAAAAALAAAAAABAAEAAAIBRAA7").name)
        assertEquals("picture.svg", load("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg'/%3E").name)
        assertThrows(IOException::class.java) { load("data:text/html,<b>") }
        assertEquals(0, server.requestCount)
    }
}
