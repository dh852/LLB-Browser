package app.learnbrowser

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.data.FileOffer
import app.learnbrowser.data.Settings
import app.learnbrowser.web.BrowserTab
import app.learnbrowser.web.LoadProblem
import app.learnbrowser.web.PageState
import app.learnbrowser.web.ReaderWebView
import app.learnbrowser.web.SavedTab
import app.learnbrowser.web.TabPictures
import app.learnbrowser.web.Tabs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

internal object SilentListener : ReaderWebView.Listener {
    override fun onTap(x: Float, y: Float, isSecond: Boolean) = Unit
    override fun onMoved() = Unit
    override fun onExplainSelection() = Unit
    override fun onPageChanged(page: PageState) = Unit
    override fun onIcon(icon: Bitmap) = Unit
    override fun onProgress(percent: Int) = Unit
    override fun onLoadProblem(problem: LoadProblem?) = Unit
    override fun onFile(offer: FileOffer) = Unit
    override fun onPageCrashed() = Unit
}

@RunWith(RobolectricTestRunner::class)
class TabsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = Settings(app)

    private fun tabs() = Tabs(settings.tabs, settings.currentTab, { ReaderWebView(app, SilentListener) }, settings::saveTabs)
    private val BrowserTab.opened get() = web?.let { shadowOf(it).lastLoadedUrl }

    @Test
    fun `tabs come back after a restart and load only when shown`() {
        settings.saveTabs(listOf(SavedTab("https://a.com/", "A"), SavedTab("https://b.com/", "B"), SavedTab("", "")), 1)
        val tabs = tabs()
        assertEquals(listOf("A", "B", ""), tabs.all.map { it.title })
        assertEquals("https://b.com/", tabs.current.opened)
        assertNull(tabs.all[0].web)
        tabs.show(tabs.all[0])
        assertEquals("https://a.com/", tabs.current.opened)
        assertEquals(0, settings.currentTab)
    }

    @Test
    fun `a new start shows the start screen and keeps the old tabs`() {
        settings.saveTabs(listOf(SavedTab("https://a.com/", "A"), SavedTab("https://b.com/", "B")), 0)
        fun start() = Tabs(settings.tabs, settings.currentTab, { ReaderWebView(app, SilentListener) }, settings::saveTabs, atHome = true)
        assertEquals("", start().current.url)
        // Between the others, as older versions could leave it.
        settings.saveTabs(settings.tabs.let { listOf(it[0], it[2], it[1]) }, 0)
        val again = start()
        assertEquals("the empty tab is used again", listOf("https://a.com/", "https://b.com/", ""), again.all.map { it.url })
        assertSame(again.all.last(), again.current)
        assertNull(again.all[0].web)
    }

    @Test
    fun `pictures of tabs live through a restart`() = runBlocking {
        val pictures = TabPictures(app)
        fun start() = Tabs(settings.tabs, settings.currentTab, { ReaderWebView(app, SilentListener) }, settings::saveTabs, pictures)
        settings.saveTabs(listOf(SavedTab("https://a.com/", "A"), SavedTab("https://b.com/", "B")), 0)
        val keys = start().all.map { it.key }
        assertEquals(keys, settings.tabs.map { it.key })
        keys.forEach { pictures.save(it, Bitmap.createBitmap(40, 30, Bitmap.Config.RGB_565)) }
        val tabs = start()
        tabs.loadPictures()
        assertEquals(listOf(40, 40), tabs.all.map { it.picture?.width })
        tabs.close(tabs.all[1])
        assertNull(pictures.load(keys[1]))
        pictures.keepOnly(emptySet())
        assertNull(pictures.load(keys[0]))
    }

    @Test
    fun `the page from before there were tabs is kept`() {
        app.getSharedPreferences("settings", 0).edit().putString("last_url", "https://a.com/").commit()
        assertEquals("https://a.com/", tabs().current.opened)
    }

    @Test
    fun `each tab has its own translate mode and a new one starts without it`() {
        app.getSharedPreferences("settings", 0).edit().putString("tabs", """[{"url":"https://a.com/","title":""}]""").putBoolean("translate_on_tap", true).commit()
        val tabs = tabs()
        assertTrue("the common mode from before is kept for old tabs", tabs.current.translates)
        assertFalse(tabs.add().translates)
        tabs.add("https://b.com/").translates = true
        tabs.add("https://c.com/")
        assertEquals(listOf(true, false, true, false), tabs().all.map { it.translates })
    }

    @Test
    fun `a new tab stands at the end and leads back to the one that opened it`() {
        settings.saveTabs(listOf(SavedTab("https://a.com/", ""), SavedTab("https://b.com/", "")), 0)
        val tabs = tabs()
        tabs.add()
        assertEquals(2, tabs.all.indexOf(tabs.current))
        assertEquals(listOf("https://a.com/", "https://b.com/", ""), settings.tabs.map { it.url })
        tabs.show(tabs.all[0])
        tabs.close(tabs.add("https://link.com/"))
        assertSame(tabs.all[0], tabs.current)
    }

    @Test
    fun `closing shows a neighbour, and the last tab is replaced by the start screen`() {
        settings.saveTabs(listOf(SavedTab("https://a.com/", ""), SavedTab("https://b.com/", "")), 1)
        val tabs = tabs()
        tabs.close(tabs.current)
        assertEquals("https://a.com/", tabs.current.url)
        val last = tabs.current
        tabs.close(last)
        assertEquals(1, tabs.all.size)
        assertNotSame(last, tabs.current)
        assertEquals("", tabs.current.url)
        assertNotNull(tabs.current.web)
    }

    @Test
    fun `tabs not visited for long are put to sleep`() {
        val tabs = tabs()
        val first = tabs.current
        repeat(Tabs.MAX_LIVE) { tabs.add() }
        assertNull(first.web)
        assertEquals(Tabs.MAX_LIVE, tabs.all.count { it.web != null })
        tabs.show(first)
        assertNotNull(first.web)
    }

    @Test
    fun `a page that crashes twice is not opened again`() {
        settings.saveTabs(listOf(SavedTab("https://a.com/", "")), 0)
        val tabs = tabs()
        val tab = tabs.current
        tabs.crashed(tab)
        assertEquals("https://a.com/", tab.opened)
        tabs.crashed(tab)
        assertNull(tab.opened)
        assertSame(tab, tabs.current)
    }
}
