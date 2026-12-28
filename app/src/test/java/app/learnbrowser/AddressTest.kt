package app.learnbrowser

import app.learnbrowser.web.addressToUrl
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
}
