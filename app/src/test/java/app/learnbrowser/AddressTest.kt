package app.learnbrowser

import app.learnbrowser.web.addressToUrl
import app.learnbrowser.web.displayAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressTest {
    @Test
    fun `addresses open and other text is searched`() {
        assertEquals("https://archiveofourown.org/works/1?a=b", addressToUrl(" archiveofourown.org/works/1?a=b "))
        assertEquals("http://example.com", addressToUrl("http://example.com"))
        assertEquals("https://ficbook.net", addressToUrl("ficbook.net"))
        assertEquals("https://пример.рф", addressToUrl("пример.рф"))
        assertEquals("https://www.google.com/search?q=sherlock+holmes", addressToUrl("sherlock holmes"))
        assertEquals("https://www.google.com/search?q=javascript%3Aalert%281%29", addressToUrl("javascript:alert(1)"))
        assertNull(addressToUrl("  "))
    }

    @Test
    fun `the address is shown the way people read it`() {
        assertEquals("m.fanfiction.net" to "/s/1/2/Title", displayAddress("https://m.fanfiction.net/s/1/2/Title"))
        assertEquals("example.com" to "", displayAddress("http://www.example.com/"))
        assertEquals("ru.wikipedia.org" to "/wiki/Книга", displayAddress("https://ru.wikipedia.org/wiki/%D0%9A%D0%BD%D0%B8%D0%B3%D0%B0"))
        assertEquals("a.com" to "/x%20y?q=1+2", displayAddress("https://a.com/x%20y?q=1+2"))
        assertEquals("a.com" to "/%zz", displayAddress("https://a.com/%zz"))
        assertEquals("a.com" to "?u=b", displayAddress("https://a.com?u=b"))
    }
}
