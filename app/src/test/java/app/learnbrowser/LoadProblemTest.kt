package app.learnbrowser

import android.webkit.WebViewClient
import app.learnbrowser.web.LoadProblem.Kind
import app.learnbrowser.web.mobileVersion
import app.learnbrowser.web.problemKind
import app.learnbrowser.web.sameSite
import app.learnbrowser.web.withWww
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadProblemTest {
    @Test
    fun `bare domains can be tried with www`() {
        assertEquals("https://www.fanfiction.net/", withWww("https://fanfiction.net/"))
        assertEquals("https://www.fanfiction.net/s/1/2?a=b#c", withWww("https://fanfiction.net/s/1/2?a=b#c"))
        assertEquals("http://www.example.com:8080/x", withWww("http://example.com:8080/x"))
    }

    @Test
    fun `other addresses are left alone`() {
        for (url in listOf(
            "https://www.fanfiction.net/", "https://m.fanfiction.net/", "http://192.168.1.5/", "http://localhost/", "nonsense",
        )) assertNull(url, withWww(url))
    }

    @Test
    fun `error codes become understandable reasons`() {
        assertEquals(Kind.NOT_FOUND, problemKind(WebViewClient.ERROR_HOST_LOOKUP))
        assertEquals(Kind.NO_CONNECTION, problemKind(WebViewClient.ERROR_TIMEOUT))
        assertEquals(Kind.INSECURE, problemKind(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE))
        assertEquals(Kind.OTHER, problemKind(WebViewClient.ERROR_UNKNOWN))
    }

    @Test
    fun `fanfiction net opens in its mobile version`() {
        assertEquals("https://m.fanfiction.net/", mobileVersion("https://fanfiction.net/"))
        assertEquals("https://m.fanfiction.net/s/1/2/Title", mobileVersion("https://www.fanfiction.net/s/1/2/Title"))
        assertEquals("https://archiveofourown.org/", mobileVersion("https://archiveofourown.org/"))
        assertTrue(sameSite("https://m.fanfiction.net/s/1", "https://www.fanfiction.net/s/1"))
        assertFalse(sameSite("https://www.google.com/search?q=x", "https://www.fanfiction.net/s/1"))
        assertFalse(sameSite(null, "https://www.fanfiction.net/"))
    }
}
