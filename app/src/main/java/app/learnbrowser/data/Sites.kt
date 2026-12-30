package app.learnbrowser.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.books.BookPages
import app.learnbrowser.data.SiteStore.Companion.hostOf
import app.learnbrowser.web.SiteData
import app.learnbrowser.web.SiteRequest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId

/** What the browser remembers about sites: history, bookmarks, permissions. Nothing comes here from private tabs. */
class Sites(
    private val context: Context,
    private val settings: Settings,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val store: SiteStore = SiteStore(context),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** One after another, so that nothing is overtaken. */
    private val queue = io.limitedParallelism(1)

    val bookmarks = mutableStateListOf<Bookmark>()
    var history by mutableStateOf(emptyList<Visit>())
        private set
    var rules by mutableStateOf(emptyList<SiteRule>())
        private set
    /** By site. Only those of bookmarks and of the history on the screen. */
    val icons = mutableStateMapOf<String, Bitmap>()

    /** A site waits for permission. */
    var request by mutableStateOf<SiteRequest?>(null)
        private set

    var keepsHistory by mutableStateOf(settings.keepsHistory)
        private set
    var foreignCookies by mutableStateOf(settings.foreignCookies)
        private set
    var warnsOfDanger by mutableStateOf(settings.warnsOfDanger)
        private set

    private var search = ""

    init {
        scope.launch {
            rules = withContext(queue) { store.rules() }
            loadBookmarks()
        }
    }

    fun keepHistory(on: Boolean) {
        keepsHistory = on
        settings.keepsHistory = on
    }

    fun allowForeignCookies(on: Boolean) {
        foreignCookies = on
        settings.foreignCookies = on
    }

    fun warnOfDanger(on: Boolean) {
        warnsOfDanger = on
        settings.warnsOfDanger = on
    }

    fun visited(url: String, title: String) {
        if (!keepsHistory || !isSite(url)) return
        val time = now()
        scope.launch(queue) { store.visited(keyOf(url), hostOf(url), title, time, ::dayOf) }
    }

    fun renamed(url: String, title: String) {
        if (keepsHistory && isSite(url) && title.isNotBlank()) scope.launch(queue) { store.rename(keyOf(url), title) }
    }

    /** Shows the visits with these words in the title or address. */
    fun searchHistory(text: String) {
        search = text
        scope.launch {
            val found = withContext(queue) { store.visits(text) }
            // The answer to an older question is of no use.
            if (text != search) return@launch
            history = found
            loadIcons(found.map { hostOf(it.url) })
        }
    }

    /** Bookmarks and visited pages that fit what is being typed. */
    suspend fun near(text: String): List<Suggestion> {
        val marks = bookmarks.map { it.url to it.title }
        return withContext(queue) { Suggestions.near(text, marks + store.visits().map { it.url to it.title }) }
    }

    fun forget(visit: Visit) {
        history = history - visit
        scope.launch(queue) { store.forgetVisit(visit.url) }
    }

    suspend fun lastVisit(url: String): Long? = withContext(queue) { store.lastVisit(hostOf(url)) }

    fun clear(history: Boolean, cookies: Boolean, cache: Boolean) {
        SiteData.clear(context, cookies, cache)
        if (!history) return
        this.history = emptyList()
        scope.launch(queue) { store.clearHistory() }
    }

    fun bookmarkOf(url: String) = bookmarks.firstOrNull { it.url == url }

    /** [icon] and the address of [bigIcon] are known when the page is open. */
    fun addBookmark(url: String, title: String, icon: Bitmap? = null, bigIcon: String? = null) {
        scope.launch {
            val isFull = withContext(queue) {
                (store.bookmarks().size >= MAX_BOOKMARKS).also { if (!it) store.addBookmark(url, title.trim().ifEmpty { hostOf(url) }) }
            }
            if (isFull) return@launch
            loadBookmarks()
            if (icon != null) keepIcon(hostOf(url), icon)
            if (bigIcon != null) bigIconAt(url, bigIcon)
        }
    }

    fun changeBookmark(bookmark: Bookmark) = changeBookmarks {
        store.changeBookmark(bookmark.copy(title = bookmark.title.trim().ifEmpty { hostOf(bookmark.url) }))
    }

    fun removeBookmark(bookmark: Bookmark) = changeBookmarks { store.removeBookmark(bookmark.id) }

    private fun changeBookmarks(change: () -> Unit) {
        scope.launch {
            withContext(queue) { change() }
            loadBookmarks()
        }
    }

    private suspend fun loadBookmarks() {
        val all = withContext(queue) { store.bookmarks() }
        bookmarks.clear()
        bookmarks += all
        loadIcons(all.map { hostOf(it.url) })
    }

    private suspend fun loadIcons(hosts: List<String>) {
        for (host in hosts.distinct()) {
            if (host in icons) continue
            val image = withContext(queue) { store.icon(host)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
            if (image != null) icons[host] = image
        }
    }

    /** The small picture that every site has. */
    fun iconCame(url: String, icon: Bitmap) {
        val host = hostOf(url)
        if (isSite(url) && (keepsHistory || bookmarks.any { hostOf(it.url) == host })) scope.launch { keepIcon(host, icon) }
    }

    /** The big picture that a site offers for the start screen of the phone. It is loaded only for bookmarks. */
    fun bigIconAt(url: String, address: String) {
        val host = hostOf(url)
        if (bookmarks.none { hostOf(it.url) == host } || (icons[host]?.width ?: 0) >= BIG) return
        scope.launch {
            val image = withContext(io) {
                runCatching {
                    client.newCall(Request.Builder().url(address).build()).execute().use { answer ->
                        if (!answer.isSuccessful) return@runCatching null
                        val bytes = answer.body.source().run { request(MAX_BYTES); buffer.snapshot().toByteArray() }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }.getOrNull()
            }
            if (image != null) keepIcon(host, image)
        }
    }

    private suspend fun keepIcon(host: String, icon: Bitmap) {
        if ((icons[host]?.width ?: 0) > icon.width) return
        val image = if (icon.width > MAX_ICON) Bitmap.createScaledBitmap(icon, MAX_ICON, MAX_ICON * icon.height / icon.width, true) else icon
        withContext(queue) {
            val bytes = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            store.saveIcon(host, image.width, bytes)
        }
        icons[host] = image
    }

    /** Asks the reader, unless the site was given an answer before. */
    fun ask(asking: SiteRequest, isPrivate: Boolean) {
        val known = if (isPrivate) emptyMap() else rules.filter { it.host == asking.host }.associate { it.access to it.isAllowed }
        if (asking.wanted.all { it in known }) return asking.answer(asking.wanted.filter { known[it] == true }.toSet())
        // Only one question at a time.
        request?.answer(emptySet())
        request = asking
    }

    /** [remember] is off in private tabs and when the phone itself did not allow it. */
    fun answer(allowed: Set<SiteAccess>, remember: Boolean) {
        val asking = request ?: return
        request = null
        if (remember) for (access in asking.wanted) setRule(asking.host, access, access in allowed)
        asking.answer(allowed)
    }

    fun dropRequest() {
        request?.answer(emptySet())
        request = null
    }

    /** With null the site has to ask again. */
    fun setRule(host: String, access: SiteAccess, isAllowed: Boolean?) {
        rules = rules.filterNot { it.host == host && it.access == access } + listOfNotNull(isAllowed?.let { SiteRule(host, access, it) })
        scope.launch(queue) { store.setRule(host, access, isAllowed) }
    }

    private fun isSite(url: String) = url.startsWith("http") && !BookPages.isBook(url)

    /** Places in one page are not different pages, unless the site opens its pages that way. */
    private fun keyOf(url: String): String {
        val part = url.substringAfter('#', "")
        return if (part.startsWith("/") || part.startsWith("!")) url else url.substringBefore('#')
    }

    private fun dayOf(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

    companion object {
        /** Two lines of five on the start screen. */
        const val MAX_BOOKMARKS = 10
        private const val BIG = 96
        private const val MAX_ICON = 192
        private const val MAX_BYTES = 2_000_000L
        private val client by lazy { OkHttpClient() }
    }
}
