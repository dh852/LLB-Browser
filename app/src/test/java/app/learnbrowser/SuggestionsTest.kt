package app.learnbrowser

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.data.Settings
import app.learnbrowser.data.Sites
import app.learnbrowser.data.Suggestions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SuggestionsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = Settings(app)
    private val server = MockWebServer().apply { start() }
    private val sites = Sites(app, settings, CoroutineScope(Dispatchers.Default), Dispatchers.Default)
    private val suggestions = Suggestions(settings, sites, Dispatchers.Unconfined, server.url("/complete/search").toString())
    private val lines get() = suggestions.shown.map { (if (it.isSite) "@" else "") + it.text }

    @After fun stop() = server.close()

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse(code = code, body = body))

    @Test fun `sites come first, then the typed text, then what others search for`() = runBlocking {
        sites.visited("https://m.fanfiction.net/s/1/1/Snow", "Snow, a story")
        answer("""["fanfic",["fanfiction","https://www.fanfic.org/","fanfic сайты","2+2"],["","","",""],[],{"google:suggesttype":["QUERY","NAVIGATION","QUERY","CALCULATOR"]}]""")
        suggestions.typed(" fanfic", isPrivate = false)
        assertEquals(listOf("@fanfiction.net", "@m.fanfiction.net/s/1/1/Snow", "fanfic", "fanfiction", "fanfic сайты"), lines)
        assertEquals("https://m.fanfiction.net/", suggestions.shown[0].url)
        assertEquals("Snow, a story", suggestions.shown[1].title)
        assertEquals("https://m.fanfiction.net/", suggestions.complete("fanfict")?.url)
        assertEquals(null, suggestions.complete("fanfiction.net"))
        assertEquals("fanfic", server.takeRequest().url.queryParameter("q"))
        // What still fits stays when the search engine does not answer.
        answer("", 500)
        suggestions.typed("fanfict", isPrivate = false)
        assertEquals(listOf("@fanfiction.net", "@m.fanfiction.net/s/1/1/Snow", "fanfict", "fanfiction"), lines)
        suggestions.typed("", isPrivate = false)
        assertTrue(lines.isEmpty())
    }

    @Test fun `nothing is sent from private tabs, for addresses or when it is turned off`() = runBlocking {
        suggestions.typed("secret", isPrivate = true)
        assertEquals(listOf("secret"), lines)
        suggestions.typed("bbc.com/news", isPrivate = false)
        assertEquals(listOf("@bbc.com/news"), lines)
        suggestions.typed("https://a.com/?key=1", isPrivate = false)
        suggestions.turn(false)
        suggestions.typed("weather", isPrivate = false)
        assertEquals(listOf("weather"), lines)
        assertFalse(Settings(app).suggestsSearches)
        assertEquals(0, server.requestCount)
    }

    @Test fun `an answer of another kind is passed over`() = runBlocking {
        answer("<html>captcha</html>")
        suggestions.typed("weather", isPrivate = false)
        assertEquals(listOf("weather"), lines)
    }
}
