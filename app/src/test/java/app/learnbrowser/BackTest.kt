package app.learnbrowser

import android.app.Application
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.data.Language
import app.learnbrowser.data.SavedWord
import app.learnbrowser.data.Settings
import app.learnbrowser.data.WordStatus
import app.learnbrowser.data.WordStore
import app.learnbrowser.ui.guideText
import app.learnbrowser.web.LoadProblem
import app.learnbrowser.web.PageState
import app.learnbrowser.web.ReaderWebView
import app.learnbrowser.web.SavedTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Where the system's Back button leads. Only the start screen lets it close the app. */
@RunWith(RobolectricTestRunner::class)
class BackTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = Settings(app)

    @Before
    fun setUp() {
        // It remembers the application of the previous test.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        settings.target = Language("en")
        settings.native = Language("ru")
    }

    private fun launch() = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { idle() }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun MainActivity.model() = ViewModelProvider(this)[BrowserViewModel::class.java]

    @Suppress("DEPRECATION") // This is what the system calls.
    private fun MainActivity.pressBack() {
        onBackPressed()
        idle()
    }

    @Test
    fun `back from the guide leads to the settings, and the guide is a part of the app`() {
        val activity = launch()
        val model = activity.model()
        model.openSettings()
        model.openGuide()
        idle()
        activity.pressBack()
        assertEquals(Screen.SETTINGS_AI, model.screen)
        activity.pressBack()
        assertEquals(Screen.SETTINGS, model.screen)
        for (language in listOf("ru", "en")) assertTrue("class=\"dark\"" in guideText(app, language, dark = true))
    }

    @Test
    fun `back leaves a section of the menu, not the app`() {
        val activity = launch()
        val model = activity.model()
        for (open in listOf({ model.openSettings() }, model::openHistory, model::openWords, model::openBooks, { model.openDownloads() }, model::startReview)) {
            open()
            idle()
            activity.pressBack()
            assertEquals(Screen.BROWSER, model.screen)
            assertFalse(activity.isFinishing)
        }
        activity.pressBack()
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `back from cards returns to the words they were opened from`() {
        WordStore(app).save(SavedWord("go", Language("en"), "идти", "", WordStatus.LEARNING))
        val activity = launch()
        val model = activity.model()
        model.openWords()
        model.startReview()
        idle()
        activity.pressBack()
        assertEquals(Screen.WORDS, model.screen)
        activity.pressBack()
        assertEquals(Screen.BROWSER, model.screen)
    }

    @Test
    fun `back from the first page leads to the start screen and then out`() {
        settings.saveTabs(listOf(SavedTab("https://a.com/", "A")), 0)
        // The phone had closed the app to free memory, so the reader comes back to the page.
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup(Bundle()).get().also { idle() }
        assertEquals("https://a.com/", settings.tabs.single().url)
        activity.pressBack()
        assertFalse(activity.isFinishing)
        assertEquals("", settings.tabs.single().url)
        activity.pressBack()
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `forward returns from the start screen to the page`() {
        var state = PageState("", "", canGoBack = false, canGoForward = false)
        val web = ReaderWebView(app, object : ReaderWebView.Listener {
            override fun onTap(x: Float, y: Float, isSecond: Boolean) = Unit
            override fun onMoved() = Unit
            override fun onExplainSelection() = Unit
            override fun onPageChanged(page: PageState) {
                state = page
            }
            override fun onIcon(icon: Bitmap) = Unit
            override fun onProgress(percent: Int) = Unit
            override fun onLoadProblem(problem: LoadProblem?) = Unit
            override fun onFile(offer: app.learnbrowser.data.FileOffer) = Unit
        override fun onPageCrashed() = Unit
        })
        assertFalse(web.canGoBack())
        web.open("https://a.com/")
        assertTrue(web.canGoBack())
        web.goBack()
        assertEquals(PageState("", "", canGoBack = false, canGoForward = true), state)
        web.goForward()
        assertEquals("https://a.com/", state.url)
        assertTrue(state.canGoBack)
        web.goBack()
        web.open("https://b.com/")
        assertTrue(web.canGoBack())
    }
}
