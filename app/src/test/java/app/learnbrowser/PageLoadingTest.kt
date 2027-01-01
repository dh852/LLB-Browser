package app.learnbrowser

import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.view.MotionEvent
import android.webkit.TestWebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.web.LoadProblem
import app.learnbrowser.web.LoadProblem.Kind
import app.learnbrowser.web.PageState
import app.learnbrowser.web.ReaderWebView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

/** What the reader sees when a site is slow, silent or broken. */
@RunWith(RobolectricTestRunner::class)
class PageLoadingTest {
    private var problem: LoadProblem? = null
    private var taps = 0
    private lateinit var web: ReaderWebView
    private val opened get() = shadowOf(web).lastLoadedUrl

    @Before
    fun setUp() {
        web = ReaderWebView(
            ApplicationProvider.getApplicationContext(),
            object : ReaderWebView.Listener {
                override fun onTap(x: Float, y: Float, isSecond: Boolean) {
                    taps++
                }
                override fun onMoved() = Unit
                override fun onExplainSelection() = Unit
                override fun onPageChanged(page: PageState) = Unit
                override fun onIcon(icon: Bitmap) = Unit
                override fun onProgress(percent: Int) = Unit
                override fun onFile(offer: app.learnbrowser.data.FileOffer) = Unit
        override fun onPageCrashed() = Unit
                override fun onLoadProblem(problem: LoadProblem?) {
                    this@PageLoadingTest.problem = problem
                }
            },
        )
    }

    @Test
    fun `a silent address is tried again with www`() {
        web.open("https://example.com/story")
        waitFor(9)
        assertEquals("https://www.example.com/story", opened)
        assertNull(problem)
        client.onPageCommitVisible(web, opened)
        waitFor(60)
        assertNull(problem)
    }

    @Test
    fun `a refused address is tried again with www`() {
        web.open("https://example.com/")
        fail("https://example.com/", WebViewClient.ERROR_CONNECT)
        assertEquals("https://www.example.com/", opened)
        // The system's error page for the first address cancels the second one.
        client.onPageCommitVisible(web, "https://example.com/")
        assertEquals("https://www.example.com/", opened)
        fail("https://www.example.com/", WebViewClient.ERROR_CONNECT)
        assertEquals(LoadProblem("https://example.com/", Kind.NO_CONNECTION), problem)
    }

    @Test
    fun `a slow site is reported until it answers`() {
        web.open("https://www.example.com/")
        waitFor(19)
        assertNull(problem)
        waitFor(2)
        assertEquals(LoadProblem("https://www.example.com/", Kind.SLOW), problem)
        web.keepWaiting()
        assertNull(problem)
        waitFor(21)
        assertEquals(Kind.SLOW, problem?.kind)
        client.onPageCommitVisible(web, "https://www.example.com/")
        assertNull(problem)
    }

    @Test
    fun `a failure stays until something else is opened`() {
        web.open("https://www.example.com/")
        fail("https://www.example.com/", WebViewClient.ERROR_HOST_LOOKUP)
        client.onPageCommitVisible(web, "https://www.example.com/")
        assertEquals(Kind.NOT_FOUND, problem?.kind)
        web.open("https://www.example.org/")
        assertNull(problem)
    }

    @Test
    fun `failures of parts of the page are not shown`() {
        web.open("https://www.example.com/")
        fail("https://ads.example.org/", WebViewClient.ERROR_CONNECT, mainFrame = false)
        assertNull(problem)
    }

    @Test
    fun `nothing is reported after the load is stopped`() {
        web.open("https://example.com/")
        web.stop()
        waitFor(60)
        assertEquals("https://example.com/", opened)
        assertNull(problem)
    }

    @Test
    fun `links to fanfiction net open its mobile version`() {
        web.open("https://www.google.com/search?q=x")
        assertTrue(client.shouldOverrideUrlLoading(web, request("https://www.fanfiction.net/s/1", true)))
        assertEquals("https://m.fanfiction.net/s/1", opened)
        // The site's own link to its desktop version keeps working.
        assertFalse(client.shouldOverrideUrlLoading(web, request("https://www.fanfiction.net/s/1", true)))
    }

    @Test
    fun `taps reach the app only while translating`() {
        web.right = 100
        web.bottom = 100
        fun tap() = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach {
            web.onTouchEvent(MotionEvent.obtain(0, 10, it, 50f, 50f, 0))
        }
        tap()
        assertEquals(0, taps)
        assertTrue(shadowOf(web).lastEvaluatedJavascript.contains("uncover(0.5, 0.5)"))
        web.translating = true
        tap()
        tap()
        assertEquals(2, taps)
    }

    private val client get() = shadowOf(web).webViewClient

    private fun waitFor(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS)

    private fun fail(url: String, code: Int, mainFrame: Boolean = true) =
        client.onReceivedError(web, request(url, mainFrame), TestWebResourceError(code))

    private fun request(url: String, mainFrame: Boolean) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }
}
