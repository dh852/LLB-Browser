package app.learnbrowser.web

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.random.Random

/** What is kept of a tab after the app is closed. An empty [url] is the start screen, [key] is the name of its picture. */
data class SavedTab(val url: String, val title: String, val translates: Boolean = false, val key: String = "")

class BrowserTab(url: String = "", title: String = "", val isPrivate: Boolean = false, translates: Boolean = false, key: String = "") {
    /** Tells the tab apart from others after a restart too. */
    internal val key = key.ifEmpty { Random.nextLong().toULong().toString(36) }

    /** Tells the tabs apart in lists. */
    val id = nextId++
    var url by mutableStateOf(url)
    var title by mutableStateOf(title)

    /** Whether a tap on a word translates it. Off in a new tab, so that its links and buttons work at once. */
    var translates by mutableStateOf(translates)
    var icon by mutableStateOf<Bitmap?>(null)
    /** Where the site keeps a big picture of itself. */
    var bigIcon: String? = null

    /** How the page looked when it was last on the screen. */
    var picture by mutableStateOf<Bitmap?>(null)

    /** A page that is only being opened can also be left. */
    var canGoBack by mutableStateOf(url.isNotEmpty())
    var canGoForward by mutableStateOf(false)
    var progress by mutableIntStateOf(100)
    var loadProblem by mutableStateOf<LoadProblem?>(null)

    /** The last thing the page was not allowed to do, until the reader has seen it. */
    var stopped by mutableStateOf<Stopped?>(null)

    /** Null while the tab sleeps: it was not opened since the start, or gave its memory to others. */
    var web by mutableStateOf<ReaderWebView?>(null)
        internal set

    /** The translation of the page that is or was last shown here. */
    var translation by mutableStateOf<PageTranslation?>(null)
    val isTranslated get() = translation.let { it != null && it.state != PageTranslation.State.OFF }
    internal var history: Bundle? = null
    internal var crashes = 0

    /** The tab from which a link was opened here. */
    internal var opener: BrowserTab? = null
    internal var lastUsed = 0L

    private companion object {
        var nextId = 0
    }
}

/** All open tabs. There is always at least one that is not private, and exactly one is on the screen. */
class Tabs(
    saved: List<SavedTab>,
    currentIndex: Int,
    private val createWeb: (BrowserTab) -> ReaderWebView,
    private val save: (List<SavedTab>, Int) -> Unit,
    private val pictures: TabPictures? = null,
    /** The app is started anew: the start screen is shown, and the old tabs wait in the list. */
    atHome: Boolean = false,
) {
    val all = mutableStateListOf<BrowserTab>()
    var current: BrowserTab by mutableStateOf(BrowserTab())
        private set
    private var clock = 0L

    init {
        all += saved.map { BrowserTab(it.url, it.title, translates = it.translates, key = it.key) }.ifEmpty { listOf(current) }
        pictures?.keepOnly(all.map { it.key }.toSet())
        // Empty tabs must not pile up with every start.
        show(if (atHome) renewEmpty() else all[currentIndex.coerceIn(all.indices)])
    }

    /** An empty tab at the end, where new ones stand: the one there is, or a new one. */
    private fun renewEmpty(): BrowserTab {
        val tab = all.firstOrNull { it.url.isEmpty() } ?: BrowserTab()
        all.remove(tab)
        all += tab
        return tab
    }

    /** Opens a tab with this page, or with the start screen, after all others: the list goes from the oldest tab to the newest. */
    fun add(url: String = "", isPrivate: Boolean = false): BrowserTab {
        val tab = BrowserTab(isPrivate = isPrivate)
        if (url.isNotEmpty()) tab.opener = current
        all += tab
        show(tab)
        if (url.isNotEmpty()) tab.web?.open(url)
        return tab
    }

    fun show(tab: BrowserTab) {
        if (tab !== current) {
            takePicture()
            current.web?.onPause()
        }
        current = tab
        tab.lastUsed = ++clock
        wake(tab)
        tab.web?.onResume()
        // Every live page takes memory, so the ones not visited for long are put to sleep.
        all.filter { it.web != null }.sortedByDescending { it.lastUsed }.drop(MAX_LIVE).forEach(::sleep)
        changed()
    }

    fun close(tab: BrowserTab) {
        val index = all.indexOf(tab)
        if (index < 0) return
        all.removeAt(index)
        retire(tab)
        pictures?.forget(tab.key)
        if (tab.isPrivate && all.none { it.isPrivate }) Incognito.end()
        if (all.none { !it.isPrivate }) all += BrowserTab()
        if (tab !== current) return changed()
        // The page with the link that opened this one, or a neighbour of the same kind, and after the last private tab the one that was seen before.
        val neighbour = tab.opener?.takeIf { it in all && it.isPrivate == tab.isPrivate } ?: all.drop(index).firstOrNull { it.isPrivate == tab.isPrivate } ?: all.take(index).lastOrNull { it.isPrivate == tab.isPrivate }
        show(neighbour ?: all.maxBy { it.lastUsed })
    }

    /** The page's process died. After a second crash the page is not opened again by itself. */
    fun crashed(tab: BrowserTab) {
        retire(tab)
        tab.history = null
        tab.loadProblem = null
        tab.progress = 100
        tab.canGoBack = false
        tab.canGoForward = false
        // All pages share the process, but only the one on the screen can be blamed.
        if (tab !== current) return
        if (++tab.crashes >= 2) tab.url = ""
        wake(tab)
    }

    /** Private tabs live only until the app is closed. */
    fun changed() {
        val kept = all.filter { !it.isPrivate }
        save(
            kept.map { SavedTab(it.url, it.title, it.translates, it.key) }.ifEmpty { listOf(SavedTab("", "")) },
            all.take(all.indexOf(current) + 1).count { !it.isPrivate }.minus(1).coerceAtLeast(0),
        )
    }

    fun takePicture() {
        val web = current.web ?: return
        val tab = current
        // The start screen has no picture.
        if (tab.url.isEmpty()) {
            tab.picture = null
            pictures?.forget(tab.key)
            return
        }
        // While a page is only being opened, its last picture is better than a white one.
        val picture = web.picture() ?: return
        tab.picture = picture
        if (!tab.isPrivate) pictures?.save(tab.key, picture)
    }

    /** Brings back the pictures from before the restart. */
    suspend fun loadPictures() {
        for (tab in all.toList()) {
            if (tab.picture != null || tab.url.isEmpty() || tab.isPrivate) continue
            val picture = pictures?.load(tab.key)
            if (tab.picture == null) tab.picture = picture
        }
    }

    fun destroy() {
        all.forEach(::retire)
        Incognito.end()
    }

    private fun wake(tab: BrowserTab) {
        if (tab.web != null) return
        val web = createWeb(tab)
        tab.web = web
        val history = tab.history
        tab.history = null
        val restored = history != null && web.restoreState(history) != null
        if (!restored && tab.url.isNotEmpty()) web.loadUrl(tab.url)
    }

    private fun sleep(tab: BrowserTab) {
        val web = tab.web ?: return
        tab.history = Bundle().also(web::saveState)
        retire(tab)
        tab.progress = 100
        tab.loadProblem = null
    }

    /** Later, because the page may still be on the screen or in the middle of a call to the app. */
    private fun retire(tab: BrowserTab) {
        val web = tab.web ?: return
        tab.web = null
        tab.translation?.cancel()
        tab.translation = null
        Handler(Looper.getMainLooper()).post {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
    }

    companion object {
        const val MAX_LIVE = 5
    }
}
