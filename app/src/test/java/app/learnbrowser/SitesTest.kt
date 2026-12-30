package app.learnbrowser

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.data.Settings
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.data.SiteStore
import app.learnbrowser.data.Sites
import app.learnbrowser.web.ReaderWebView
import app.learnbrowser.web.SavedTab
import app.learnbrowser.web.SiteRequest
import app.learnbrowser.web.Tabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SitesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = Settings(app)
    private var time = 1_800_000_000_000L
    private val sites = Sites(app, settings, CoroutineScope(Dispatchers.Main), Dispatchers.Main, now = { time })

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun history(search: String = ""): List<String> {
        sites.searchHistory(search)
        idle()
        return sites.history.map { it.title }
    }

    @Test
    fun `history keeps every page once, finds words and forgets`() {
        sites.visited("https://a.com/1", "Первая глава")
        time += 1000
        sites.visited("https://a.com/2#part", "")
        sites.renamed("https://a.com/2#other", "Second")
        time += 1000
        sites.visited("https://a.com/1", "Первая глава")
        sites.visited("https://book.reader.invalid/1/0", "A book")
        assertEquals(listOf("Первая глава", "Second"), history())
        assertEquals(listOf("Первая глава"), history("ПЕРВАЯ a.com"))
        sites.forget(sites.history.single())
        assertEquals(listOf("Second"), history())
        sites.clear(history = true, cookies = false, cache = false)
        assertEquals(emptyList<String>(), history())
        sites.keepHistory(false)
        sites.visited("https://a.com/3", "Third")
        assertEquals(emptyList<String>(), history())
    }

    @Test
    fun `the last visit is the one before today`() = runBlocking {
        val store = SiteStore(app)
        val day = 86_400_000L
        fun visit(at: Long) = store.visited("https://www.a.com/", SiteStore.hostOf("https://www.a.com/"), "A", at) { it / day }
        visit(10 * day)
        assertNull(store.lastVisit("a.com"))
        visit(15 * day)
        visit(15 * day + 5)
        assertEquals(10 * day, store.lastVisit("a.com"))
    }

    @Test
    fun `bookmarks keep their order, names and icons`() {
        sites.addBookmark("https://a.com/", "  ", Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888))
        sites.addBookmark("https://b.com/", "B")
        sites.addBookmark("https://b.com/", "Again")
        idle()
        assertEquals(listOf("a.com", "B"), sites.bookmarks.map { it.title })
        sites.changeBookmark(sites.bookmarks[0].copy(title = "First"))
        sites.removeBookmark(sites.bookmarks[1])
        idle()
        assertEquals(listOf("First"), sites.bookmarks.map { it.title })
        assertEquals(setOf("a.com"), sites.icons.keys.toSet())
        // The icon of a bookmark outlives the history.
        sites.clear(history = true, cookies = false, cache = false)
        idle()
        assertEquals(32, SiteStore(app).icon("a.com")?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size).width })
    }

    @Test
    fun `there is room for ten bookmarks`() {
        for (i in 1..12) sites.addBookmark("https://$i.com/", "$i")
        idle()
        assertEquals((1..10).map { "$it" }, sites.bookmarks.map { it.title })
        sites.removeBookmark(sites.bookmarks[0])
        sites.addBookmark("https://12.com/", "12")
        idle()
        assertEquals((2..10).map { "$it" } + "12", sites.bookmarks.map { it.title })
    }

    @Test
    fun `a site is asked about once, a private one every time`() {
        val answers = mutableListOf<Set<SiteAccess>>()
        fun ask(isPrivate: Boolean = false) =
            sites.ask(SiteRequest("a.com", setOf(SiteAccess.CAMERA)) { answers += it }, isPrivate)
        ask()
        sites.answer(setOf(SiteAccess.CAMERA), remember = true)
        ask()
        assertNull(sites.request)
        assertEquals(List(2) { setOf(SiteAccess.CAMERA) }, answers)
        ask(isPrivate = true)
        sites.answer(emptySet(), remember = false)
        assertEquals(emptySet<SiteAccess>(), answers.last())
        sites.setRule("a.com", SiteAccess.CAMERA, null)
        ask()
        // Another question takes the place of the one without an answer.
        ask()
        assertEquals(4, answers.size)
        sites.dropRequest()
        assertEquals(5, answers.size)
    }

    @Test
    fun `private tabs are not kept`() {
        val tabs = Tabs(
            listOf(SavedTab("https://a.com/", "A"), SavedTab("https://b.com/", "B")), 1,
            // The profile of a private tab needs a real web view.
            { ReaderWebView(app, object : ReaderWebView.Listener by SilentListener {}) }, settings::saveTabs,
        )
        tabs.add("https://secret.com/", isPrivate = true)
        assertEquals(listOf("https://a.com/", "https://b.com/"), settings.tabs.map { it.url })
        assertEquals(1, settings.currentTab)
        tabs.close(tabs.all[0])
        tabs.close(tabs.all[0])
        assertEquals(listOf(""), settings.tabs.map { it.url })
        assertEquals(0, settings.currentTab)
    }

    @Test
    fun `closing keeps to the tabs of the same kind`() {
        val tabs = Tabs(
            listOf(SavedTab("https://a.com/", "A"), SavedTab("https://b.com/", "B")), 0,
            { ReaderWebView(app, object : ReaderWebView.Listener by SilentListener {}) }, settings::saveTabs,
        )
        val first = tabs.add(isPrivate = true)
        val usual = tabs.add()
        val second = tabs.add(isPrivate = true)
        tabs.show(tabs.all.first())
        tabs.show(second)
        tabs.close(second)
        assertEquals(first, tabs.current)
        // After the last private tab comes the usual one that was open before, not the one beside it.
        tabs.close(first)
        assertEquals("A", tabs.current.title)
        assertEquals(listOf("A", usual.title, "B"), tabs.all.map { it.title })
    }
}
