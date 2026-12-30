package app.learnbrowser

import app.learnbrowser.adblock.FilterEngine
import app.learnbrowser.adblock.Load
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterEngineTest {
    private fun engine(vararg lines: String) = FilterEngine.Builder().add(lines.asSequence(), 7).build()
    private fun FilterEngine.stops(url: String, page: String = "https://news.com/a", types: Int = Load.SCRIPT) = blocks(url, page, types) != null

    @Test
    fun `hosts are blocked with everything under them`() {
        val engine = engine("||ads.com^", "||partner.com^\$third-party", "||img.net^\$image", "||pop.com^\$popup")
        assertEquals(7, engine.blocks("https://cdn.ads.com/x.js", "https://news.com/", Load.SCRIPT))
        assertFalse(engine.stops("https://myads.com/x.js"))
        assertFalse(engine.stops("https://news.com/?u=ads.com/"))
        assertTrue(engine.stops("https://www.partner.com/x.js"))
        assertFalse(engine.stops("https://www.partner.com/x.js", "https://partner.com/"))
        assertFalse(engine.stops("https://img.net/x.js"))
        assertTrue(engine.stops("https://img.net/x.gif", types = Load.IMAGE))
        assertFalse(engine.stops("https://pop.com/"))
        assertTrue(engine.blocksPopup("https://pop.com/", "https://news.com/"))
        assertTrue(engine.blocksPopup("https://ads.com/", "https://news.com/"))
        assertFalse(engine.blocksPopup("https://bbc.com/", "https://news.com/"))
    }

    @Test
    fun `patterns know wildcards, borders and ends`() {
        val engine = engine("/banner/*/img^", "||site.com/ads/", "|https://start.", "swf|", "-ad-300x250.", "/^https?:\\/\\/[a-z]{8}\\.xyz\\/$/\$script")
        assertTrue(engine.stops("http://example.com/banner/foo/img"))
        assertTrue(engine.stops("http://example.com/banner/foo/bar/img?param"))
        assertFalse(engine.stops("http://example.com/banner/img"))
        assertFalse(engine.stops("http://example.com/banner/foo/imgraph"))
        assertTrue(engine.stops("https://m.site.com/ads/1"))
        assertFalse(engine.stops("https://m.site.com/loads/1"))
        assertTrue(engine.stops("https://start.org/"))
        assertFalse(engine.stops("https://a.org/https://start.org/"))
        assertTrue(engine.stops("https://a.org/annoying.swf"))
        assertFalse(engine.stops("https://a.org/swf/index.html"))
        assertTrue(engine.stops("https://a.org/top-AD-300x250.png"))
        assertTrue(engine.stops("https://abcdefgh.xyz/"))
        assertFalse(engine.stops("https://abcdefg.xyz/"))
    }

    @Test
    fun `exceptions and domains`() {
        val engine = engine(
            "||ads.com^", "@@||ads.com/player.js\$domain=video.com", "@@||shop.com^\$document", "/promo.js\$domain=a.com|~b.a.com", "/x1.js\$domain=google.*",
            "||hard.com^\$important", "@@||hard.com^", "/cut.js\$removeparam=x", "/strange.js\$unknownthing",
        )
        assertFalse(engine.stops("https://ads.com/player.js", "https://www.video.com/"))
        assertTrue(engine.stops("https://ads.com/player.js", "https://othervideo.com/"))
        assertTrue(engine.allowsPage("https://shop.com/1"))
        assertFalse(engine.allowsPage("https://news.com/1"))
        assertTrue(engine.stops("https://c.com/promo.js", "https://a.com/"))
        assertFalse(engine.stops("https://c.com/promo.js", "https://b.a.com/"))
        assertFalse(engine.stops("https://c.com/promo.js", "https://c.com/"))
        assertTrue(engine.stops("https://c.com/x1.js", "https://www.google.de/"))
        assertTrue(engine.stops("https://hard.com/x.js"))
        assertFalse(engine.stops("https://c.com/cut.js"))
        assertFalse(engine.stops("https://c.com/strange.js"))
    }

    @Test
    fun `hides on the right pages`() {
        val engine = engine(
            "##.ad-box", "##a[href^=\"https://ads.\"]", "news.com##.promo", "news.com,~m.news.com##.side", "good.com#@#.ad-box", "##.never", "#@#.never",
            "news.com##.x:has-text(Ad)", "news.com##+js(abort)", "news.com#?#.y", "@@||quiet.com^\$generichide", "quiet.com##.own", "@@||all.com^\$elemhide", "google.*##.sponsor",
        )
        assertEquals(listOf(".side", ".promo"), engine.hidden("https://news.com/1").filter { it[0] == '.' }.sortedDescending())
        assertEquals(listOf(".promo", "a[href^=\"https://ads.\"]"), engine.hidden("https://m.news.com/1"))
        assertEquals(listOf(".ad-box"), engine.hidden("https://news.com/", listOf(".ad-box", "#ad-box", ".never", ".text")))
        assertTrue(engine.hidden("https://good.com/", listOf(".ad-box")).isEmpty())
        assertEquals(listOf(".own"), engine.hidden("https://quiet.com/"))
        assertTrue(engine.hidden("https://quiet.com/", listOf(".ad-box")).isEmpty())
        assertTrue(engine.hidden("https://all.com/").isEmpty())
        assertTrue(".sponsor" in engine.hidden("https://www.google.co.uk/"))
    }

    @Test
    fun `owners of hosts`() {
        assertEquals("bbc.co.uk", FilterEngine.siteOf("news.bbc.co.uk"))
        assertEquals("example.com", FilterEngine.siteOf("a.b.example.com"))
        assertEquals("site.com.ua", FilterEngine.siteOf("www.site.com.ua"))
        assertEquals("ntv.ru", FilterEngine.siteOf("www.ntv.ru"))
        assertEquals("10.0.0.1", FilterEngine.siteOf("10.0.0.1"))
        assertEquals("host.com", FilterEngine.hostOf("https://user@host.com:8080/x"))
    }

    @Test
    fun `kinds are guessed`() {
        assertEquals(Load.IMAGE, Load.guess("https://a.com/x", "image/avif,image/webp,*/*"))
        assertEquals(Load.SCRIPT, Load.guess("https://a.com/x.js?v=1.2", "*/*"))
        assertNotNull(Load.guess("https://a.com/x", null).takeIf { it and Load.DATA != 0 })
        assertNull(Load.guess("https://a.com/x", "text/html,application/xhtml+xml").takeIf { it != Load.FRAME })
    }
}
