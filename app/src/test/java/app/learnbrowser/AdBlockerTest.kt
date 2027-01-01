package app.learnbrowser

import android.app.Application
import android.os.Looper
import android.webkit.WebResourceRequest
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.adblock.AdBlocker
import app.learnbrowser.adblock.Counted
import app.learnbrowser.adblock.FilterList
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.web.AppLink
import app.learnbrowser.web.ReaderWebView
import app.learnbrowser.web.Stopped
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.net.InetSocketAddress
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class AdBlockerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val asked = mutableListOf<String>()
    private val answers = mutableMapOf(
        "easylist" to "[Adblock Plus 2.0]\n||ads.com^\n##.banner\nnews.com##.promo", "ruadlist" to "[Adblock Plus 2.0]\n||reklama.ru^",
        "easyprivacy" to "[Adblock Plus 1.1]\n||counter.com^", "cookies" to "[Adblock Plus 2.0]\n##.cookie-ask",
    )
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") {
            val name = it.requestURI.path.drop(1)
            asked += name
            val body = answers[name].orEmpty().toByteArray()
            it.sendResponseHeaders(200, body.size.toLong().coerceAtLeast(-1))
            it.responseBody.use { out -> out.write(body) }
        }
        start()
    }
    private var time = System.currentTimeMillis()
    private val allowed = mutableSetOf<Pair<String, SiteAccess>>()
    private fun blocker() = AdBlocker(
        app, CoroutineScope(Dispatchers.Main), Dispatchers.Main, { "http://127.0.0.1:${server.address.port}/${it.key}" }, { time },
    ) { host, what -> host to what in allowed }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    private fun AdBlocker.stops(url: String) = stops(url, "https://news.com/1", null)

    @After fun close() = server.stop(0)

    @Test
    fun `loads the chosen lists once and uses them`() {
        val ads = blocker().also { it.start() }
        idle()
        assertEquals(listOf("easylist", "ruadlist", "easyprivacy"), asked)
        assertTrue(ads.stops("https://ads.com/a.js"))
        assertTrue(ads.stops("https://reklama.ru/a.js"))
        assertTrue(ads.stops("https://counter.com/a.js"))
        assertFalse(ads.stops("https://news.com/a.js"))
        assertEquals(listOf(".promo"), ads.hidden("https://news.com/1"))
        assertEquals(listOf(".banner"), ads.hidden("https://news.com/1", listOf(".banner", ".cookie-ask")))
        idle()
        assertEquals(mapOf(Counted.ADS to 2, Counted.POPUPS to 0, Counted.TRACKERS to 1), ads.counts.toMap())
        assertEquals(time, ads.renewedAt)

        val next = blocker().also { it.start() }
        idle()
        assertEquals(3, asked.size)
        assertTrue(next.stops("https://ads.com/a.js"))
        assertEquals(2, next.counts[Counted.ADS])
        next.choose(FilterList.COOKIES, true)
        idle()
        assertEquals("cookies", asked.last())
        assertEquals(listOf(".cookie-ask"), next.hidden("https://news.com/1", listOf(".cookie-ask")))
        time += Duration.ofDays(5).toMillis()
        blocker().start()
        idle()
        assertEquals(8, asked.size)
    }

    @Test
    fun `can be turned off everywhere or on one site`() {
        val ads = blocker().also { it.start() }
        idle()
        allowed += "news.com" to SiteAccess.ADS
        assertFalse(ads.stops("https://ads.com/a.js"))
        assertTrue(ads.hidden("https://news.com/1").isEmpty())
        allowed.clear()
        assertTrue(ads.stops("https://ads.com/a.js"))
        assertTrue(ads.stopsWindow("https://ads.com/", "https://news.com/"))
        ads.turn(false)
        assertFalse(ads.stops("https://ads.com/a.js"))
        assertFalse(blocker().isOn)
    }

    @Test
    fun `a page instead of a list does not replace the list`() {
        blocker().start()
        idle()
        answers["easylist"] = "<html>Sign in to the Wi-Fi</html>"
        val ads = blocker().also { it.start() }
        idle()
        ads.renew(isForced = true)
        idle()
        assertTrue(ads.hasFailed)
        assertFalse(ads.isLoading)
        assertTrue(ads.stops("https://ads.com/a.js"))
    }

    @Test
    fun `links to apps`() {
        assertNull(AppLink.of("javascript:alert(1)".toUri()))
        assertNull(AppLink.of("file:///data/x".toUri()))
        assertNull(AppLink.of("intent:content://x/y#Intent;end".toUri()))
        assertNull(AppLink.of("tg://resolve?domain=x".toUri())?.page)
        assertNotNull(AppLink.of("tg://resolve?domain=x".toUri()))
        val maps = "intent://maps.app/x#Intent;scheme=geo;package=com.maps;S.browser_fallback_url=https%3A%2F%2Fmaps.com%2Fx;component=a.b/.Secret;end"
        val link = AppLink.of(maps.toUri())!!
        assertEquals("https://maps.com/x", link.page)
        link.open(app)
        val started = shadowOf(app).nextStartedActivity
        assertEquals("com.maps", started.`package`)
        assertNull(started.component)
        assertEquals("https://a.com/", AppLink.of("intent://a.com/#Intent;scheme=https;end".toUri())!!.page)
    }

    private class Request(private val address: String, private val isTapped: Boolean) : WebResourceRequest {
        override fun getUrl() = address.toUri()
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = isTapped
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    @Test
    fun `apps open only when the reader wants it`() {
        val stopped = mutableListOf<Stopped>()
        val ads = blocker()
        val web = ReaderWebView(app, object : ReaderWebView.Listener by SilentListener {
            override fun onStopped(what: Stopped) { stopped += what }
        }, ads = ads)
        fun follow(url: String, isTapped: Boolean = true) = assertTrue(shadowOf(web).webViewClient.shouldOverrideUrlLoading(web, Request(url, isTapped)))
        follow("tg://resolve?domain=x", isTapped = false)
        assertTrue(stopped.isEmpty())
        follow("tg://resolve?domain=x")
        assertTrue(stopped.single() is Stopped.App)
        assertNull(shadowOf(app).nextStartedActivity)
        follow("tel:123")
        assertEquals("tel", shadowOf(app).nextStartedActivity.data!!.scheme)
        ads.stopApps(false)
        follow("tg://resolve?domain=x")
        assertEquals("tg", shadowOf(app).nextStartedActivity.data!!.scheme)
        assertEquals(1, stopped.size)
    }
}
