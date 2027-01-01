package app.learnbrowser.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ActionMode
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.learnbrowser.FullScreen
import app.learnbrowser.R
import app.learnbrowser.adblock.AdBlocker
import app.learnbrowser.adblock.Counted
import app.learnbrowser.ai.PageContext
import app.learnbrowser.aloud.AloudPlace
import app.learnbrowser.aloud.AloudText
import app.learnbrowser.books.BookPages
import app.learnbrowser.books.Place
import app.learnbrowser.data.Downloads
import app.learnbrowser.data.FileOffer
import app.learnbrowser.data.Language
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.data.SiteStore
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * A word or phrase on the page. [rect] is in fractions of the visible area,
 * [PageText.at] is where a tapped word starts in its sentence.
 */
data class PageText(
    val text: String, val sentence: String, val rect: RectF, val at: Int = 0,
    /** The word being learned that this one is a form of. */
    val saved: String? = null,
)

/** A word to mark. [base] is its dictionary form if that is known. */
data class LearningWord(val word: String, val base: String?)

/** An empty [url] is the start screen. */
data class PageState(val url: String, val title: String, val canGoBack: Boolean, val canGoForward: Boolean)

/**
 * The page. The app asks it questions through reader.js; the page itself gets no way
 * to call the app, so a hostile site cannot spend the user's AI budget. The words being learned
 * are the one thing a site could find out, because they are marked inside the page.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class ReaderWebView(
    context: Context, private val listener: Listener, private val books: BookPages? = null, val isPrivate: Boolean = false,
    private val ads: AdBlocker? = null, private val player: PagePlayer.Ear? = null,
) : WebView(context), TranslatedPage {
    interface Listener {
        /**
         * A tap while [translating], in fractions of the visible area. The page does not get it.
         * [isSecond] tells that it ends a double tap; the first tap of it was reported too.
         */
        fun onTap(x: Float, y: Float, isSecond: Boolean)
        fun onMoved()
        fun onExplainSelection()
        fun onTranslateSelection() = Unit

        /** There is no Google Translate on the phone to give this text to. */
        fun onNoTranslator(text: String) = Unit
        fun onPageChanged(page: PageState)
        fun onIcon(icon: Bitmap)

        /** Where the site keeps a big picture of itself. */
        fun onBigIcon(address: String) = Unit

        /** The site wants to use the camera and the like. */
        fun onSiteAsks(request: SiteRequest) = request.answer(emptySet())

        /** The site does not need the answer any more. */
        fun onSiteStopsAsking() = Unit
        fun onProgress(percent: Int)

        /** The page opens a window. The answer is a new page for it, or null. */
        fun onWindow(): ReaderWebView? = null

        /** The reader has followed a link that opens in a new tab. */
        fun onNewTab(url: String) = Unit

        /** The page takes the whole screen, or with null gives it back. */
        fun onFullScreen(full: FullScreen?) = Unit

        /** The page has closed itself. */
        fun onClosed() = Unit
        fun onStopped(what: Stopped) = Unit

        /** The page does not open, or with null: it does now, or another one is being opened. */
        fun onLoadProblem(problem: LoadProblem?)

        /** The page offers a file instead of something to show. */
        fun onFile(offer: FileOffer) = Unit

        /** The reader holds a finger on a picture. */
        fun onPicture(picture: PagePicture) = Unit

        /** The page's process died, for example for lack of memory. This view is no longer usable. */
        fun onPageCrashed()
    }

    private val readerScript = context.assets.open("reader.js").bufferedReader().use { it.readText() }

    /** The page being opened, until its first content arrives. */
    private var awaited: String? = null

    /** The address without "www." that did not answer, while the one with "www." is tried. */
    private var switchedFrom: String? = null

    /** All such addresses. Going back to them would only lead forward again. */
    private val unanswered = mutableSetOf<String>()
    private var problem: LoadProblem? = null
        set(value) {
            if (field == value) return
            field = value
            listener.onLoadProblem(value)
        }
    private val timer = Handler(Looper.getMainLooper())
    private val onSilence = Runnable {
        val url = awaited
        // Progress is complete without any content when, for example, the link was a file.
        if (url != null && progress < 100 && !switchToWww(url)) {
            problem = LoadProblem(switchedFrom ?: url, LoadProblem.Kind.SLOW)
        }
    }

    @Volatile
    private var showsBook = false

    /** The page whose files are being loaded. */
    @Volatile
    private var adsPage = ""

    /** The page of a book that has not yet been scrolled to where the reader stopped. */
    private var toReturn: String? = null
    private val savePlace = Runnable { savePlace(computeVerticalScrollOffset() / computeVerticalScrollRange().coerceAtLeast(1).toFloat()) }

    private fun savePlace(part: Float) {
        val address = url ?: return
        val (book, chapter) = books?.chapterAt(address) ?: return
        books.store.savePlace(book.id, Place(chapter, part))
    }

    private fun returnToPlace(address: String) {
        if (toReturn != address) return
        toReturn = null
        val (book, chapter) = books?.chapterAt(address) ?: return
        val place = books.store.place(book.id)
        when {
            // Where in the page a note or a link leads matters more.
            address.contains('#') -> Unit
            place.chapter != chapter -> savePlace.run()
            place.part > 0 -> evaluateJavascript("scrollTo(0, ${place.part} * document.documentElement.scrollHeight)", null)
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (toReturn != null || !BookPages.isBook(url)) return
        timer.removeCallbacks(savePlace)
        timer.postDelayed(savePlace, 500)
    }

    private var learning = "[], \"\""
    private var formsScript: String? = null
    private var formsLanguage: String? = null

    /** Marks these words on this page and the next ones. */
    fun setLearning(words: List<LearningWord>, languageCode: String) {
        val list = words.map { JSONObject().put("word", it.word).putOpt("base", it.base) }
        learning = "${JSONArray(list)}, ${JSONObject.quote(languageCode)}"
        if (languageCode != formsLanguage) {
            formsLanguage = languageCode
            // Languages without such a file have only the saved form marked.
            formsScript = try {
                context.assets.open("forms/$languageCode.js").bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                null
            }
            formsScript?.let { evaluateJavascript(it, null) }
        }
        markLearning()
    }

    private fun markLearning() = callReader("setLearning($learning)")

    private fun startReader() {
        formsScript?.let { evaluateJavascript(it, null) }
        evaluateJavascript(readerScript, null)
        markLearning()
    }

    /** Taps go to [Listener.onTap] and do not press links and buttons. */
    var translating = false

    /** The selection menu is open; a tap then only ends the selection. */
    private var selecting = false
    private var tapTaken = false
    private val doubleTap = DoubleTap(ViewConfiguration.get(context).scaledDoubleTapSlop)

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                if (width > 0 && height > 0) touch(e.x / width, e.y / height)
                return false
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (selecting) {
                    selecting = false
                    // The page may not end the selection itself, for example when the tap lands on an ad.
                    callReader("deselect()")
                } else if (underFinger?.has("player") == true) {
                    // The buttons of the player work in the translate mode too.
                    return false
                } else if (translating && width > 0 && height > 0) {
                    tapTaken = true
                    listener.onTap(e.x / width, e.y / height, doubleTap.isSecond(e))
                } else if (underFinger?.has("frame") != true) {
                    listener.onMoved()
                }
                return false
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                listener.onMoved()
                return false
            }
        },
    ).apply {
        // The second tap of a quick pair is a tap like any other, only [DoubleTap] notices it.
        setOnDoubleTapListener(null)
    }

    init {
        if (isPrivate) Incognito.join(this)
        player?.let { PagePlayer.join(this, it) }
        // With a height that wraps its content, "vh" in the styles of pages is zero, and their windows lose their height.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(true)
            // Whether they open is decided in [openWindow].
            javaScriptCanOpenWindowsAutomatically = true
        }
        setDownloadListener { url, userAgent, disposition, type, size ->
            val page = this.url
            // What was being opened is this file, so the page before it stays.
            stop()
            listener.onFile(Downloads.offer(url, disposition, type, size, userAgent, page, if (isPrivate) Incognito.cookies(this).getCookie(url) else null))
        }
        setOnLongClickListener { holdPicture() }
        webViewClient = Client()
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                listener.onProgress(newProgress)
                if (newProgress == 100) clearSlow()
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message) = openWindow(isUserGesture, resultMsg)

            override fun onShowCustomView(view: View, callback: CustomViewCallback) = listener.onFullScreen(FullScreen(view, callback))

            override fun onHideCustomView() = listener.onFullScreen(null)

            override fun onCloseWindow(window: WebView) = listener.onClosed()

            override fun onReceivedTitle(view: WebView, title: String?) = notifyChanged()

            override fun onReceivedIcon(view: WebView, icon: Bitmap) = listener.onIcon(icon)

            override fun onReceivedTouchIconUrl(view: WebView, url: String, precomposed: Boolean) = listener.onBigIcon(url)

            override fun onPermissionRequest(request: PermissionRequest) {
                val names = mapOf(
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE to SiteAccess.CAMERA,
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE to SiteAccess.MICROPHONE,
                ).filterKeys { it in request.resources }
                if (names.isEmpty()) return request.deny()
                listener.onSiteAsks(
                    SiteRequest(SiteStore.hostOf(request.origin.toString()), names.values.toSet()) { allowed ->
                        val granted = names.filterValues { it in allowed }.keys
                        if (granted.isEmpty()) request.deny() else request.grant(granted.toTypedArray())
                    },
                )
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) = listener.onSiteStopsAsking()

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
                listener.onSiteAsks(
                    SiteRequest(SiteStore.hostOf(origin), setOf(SiteAccess.LOCATION)) { callback.invoke(origin, it.isNotEmpty(), false) },
                )

            override fun onGeolocationPermissionsHidePrompt() = listener.onSiteStopsAsking()
        }
    }

    /** What reader.js sees under the finger: a picture, a frame it cannot look into, or something else. Null until it has answered. */
    private var underFinger: JSONObject? = null

    /** Takes covers away, then looks for a picture: already at the touch, because a long press has to be answered at once. */
    private fun touch(x: Float, y: Float) {
        underFinger = null
        evaluateJavascript("window.__reader && (__reader.uncover($x, $y), __reader.pictureAt($x, $y))") { underFinger = runCatching { JSONObject(it) }.getOrNull() }
    }

    /** False lets the page have the long press, which selects text. */
    private fun holdPicture(): Boolean {
        if (beforeFirst) return false
        val seen = underFinger
        // The system's own answer is less exact: beside a picture it tells about the picture too.
        if (seen != null && !seen.has("frame")) return seen.has("src") && hold(seen.getString("src"))
        val hit = hitTestResult
        val isPicture = hit.type == HitTestResult.IMAGE_TYPE || hit.type == HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        return isPicture && hold(hit.extra ?: return false)
    }

    private fun hold(url: String): Boolean {
        val isUsable = url.startsWith("http://") || url.startsWith("https://") || url.startsWith("data:image/")
        if (isUsable) listener.onPicture(PagePicture(url, pageAddress(), settings.userAgentString, Incognito.cookies(this).getCookie(url)))
        return isUsable
    }

    /** For private tabs, whose answers are not kept. */
    private var allowsWindows = false

    fun allowWindows() {
        allowsWindows = true
    }

    private fun openWindow(isTapped: Boolean, answer: Message): Boolean {
        val page = pageAddress()
        if (ads == null || !ads.stopsPopups || allowsWindows || ads.allows(page, SiteAccess.POPUPS)) {
            val window = listener.onWindow() ?: return false
            answer.give(window)
            return true
        }
        if (!isTapped) {
            stoppedWindow(ads)
            return false
        }
        // The address is not known yet, so a page that nobody sees gets it first.
        WindowProbe(this) { url, link ->
            val isWanted = url != null && (url == link || sameSite(page, url)) && !ads.stopsWindow(url, page)
            if (isWanted) listener.onNewTab(url) else stoppedWindow(ads)
        }.let { answer.give(it.view) }
        return true
    }

    private fun Message.give(window: WebView) {
        (obj as WebViewTransport).webView = window
        sendToTarget()
    }

    private fun stoppedWindow(ads: AdBlocker) {
        ads.count(Counted.POPUPS)
        listener.onStopped(Stopped.Window(SiteStore.hostOf(pageAddress())))
    }

    private val adsScript by lazy { context.assets.open("ads.js").bufferedReader().use { it.readText() } }

    /** Counts the opened pages, so that the work on the previous one stops. */
    private var hiding = 0

    /** Hides the places of ads, first those known beforehand and then those that appear. */
    private fun hideAds() {
        val ads = ads ?: return
        val page = pageAddress()
        val turn = ++hiding
        if (showsBook || !ads.hides(page)) return
        var isStarted = false
        var wait = FIRST_LOOK_MS
        fun look() {
            if (turn != hiding) return
            timer.postDelayed(::look, wait)
            wait = (wait * 2).coerceAtMost(LAST_LOOK_MS)
            // Right after the start the lists may not be read yet.
            if (!isWatched || !ads.isBuilt) return
            if (!isStarted) {
                isStarted = true
                evaluateJavascript(adsScript, null)
                callAds("hide(${JSONArray(ads.hidden(page))})")
            }
            evaluateJavascript("window.__ads ? __ads.names() : []") { answer ->
                val names = runCatching { JSONArray(answer) }.getOrNull() ?: return@evaluateJavascript
                if (turn != hiding || names.length() == 0) return@evaluateJavascript
                val found = ads.hidden(page, List(names.length(), names::getString))
                if (found.isNotEmpty()) callAds("hide(${JSONArray(found)})")
            }
        }
        look()
    }

    private fun callAds(call: String) = evaluateJavascript("window.__ads && __ads.$call", null)

    fun setPrivacy(foreignCookies: Boolean, warnsOfDanger: Boolean) {
        Incognito.cookies(this).setAcceptThirdPartyCookies(this, foreignCookies)
        settings.safeBrowsingEnabled = warnsOfDanger
    }

    /** Null for pages without protection. */
    val siteCertificate get() = certificate?.takeIf { pageAddress().startsWith("https:") }?.read()

    val cookieCount get() = SiteData.cookieCount(Incognito.cookies(this), pageAddress())

    /** Deletes what this site keeps on the phone and opens the page anew. */
    fun forgetSite() {
        val address = pageAddress()
        // Older versions of the system forget this part only when the page itself does.
        evaluateJavascript("try { localStorage.clear(); sessionStorage.clear() } catch (e) {}") {
            SiteData.forget(Incognito.cookies(this), Incognito.storage(this), address) { reload() }
        }
    }

    /** Opens an address that comes from outside the current page, in its mobile version if it has one. */
    fun open(url: String) = loadUrl(mobileVersion(url))

    /** The start screen is an empty page, so that it has its place in the history. */
    fun openStart() = loadUrl(START)

    /** The start screen shown before the first page of the history. That page waits underneath. */
    private var beforeFirst = false

    override fun loadUrl(url: String) {
        leaveStart()
        await(url)
        super.loadUrl(url)
    }

    private fun leaveStart() {
        if (!beforeFirst) return
        beforeFirst = false
        onResume()
    }

    override fun reload() {
        await(url.orEmpty())
        super.reload()
    }

    /** From any page there is a way back: before the first one comes the start screen. */
    override fun canGoBack(): Boolean {
        if (beforeFirst) return false
        val opening = awaited?.let { it != START } ?: false
        return opening || pageAddress().isNotEmpty() || canGoBackOrForward(historyStep(-1))
    }

    override fun canGoForward() = beforeFirst || canGoBackOrForward(historyStep(1))

    override fun goBack() {
        val step = historyStep(-1)
        if (canGoBackOrForward(step)) return move(step)
        if (!canGoBack()) return
        beforeFirst = true
        stop()
        onPause()
    }

    override fun goForward() {
        if (!beforeFirst) return move(historyStep(1))
        leaveStart()
        notifyChanged()
    }

    /** Stops opening the page. What was on the screen before stays there. */
    fun stop() {
        stopLoading()
        awaited = null
        switchedFrom = null
        problem = null
        timer.removeCallbacks(onSilence)
        notifyChanged()
    }

    override fun destroy() {
        timer.removeCallbacksAndMessages(null)
        super.destroy()
    }

    /** Hides the message about a slow site and gives the site the same time again. */
    fun keepWaiting() {
        awaited?.let { await(it, switchedFrom) }
    }

    private fun move(steps: Int) {
        if (!canGoBackOrForward(steps)) return
        val history = copyBackForwardList()
        await(history.getItemAtIndex(history.currentIndex + steps).url)
        goBackOrForward(steps)
    }

    /** How far to go in [direction], -1 or 1, without stopping at [unanswered] addresses. */
    private fun historyStep(direction: Int): Int {
        val history = copyBackForwardList()
        var index = history.currentIndex + direction
        while (index in 0 until history.size && history.getItemAtIndex(index).url in unanswered) index += direction
        return index - history.currentIndex
    }

    private fun await(url: String, switchedFrom: String? = null) {
        problem = null
        awaited = url
        timer.removeCallbacks(savePlace)
        toReturn = url.takeIf(BookPages::isBook)
        this.switchedFrom = switchedFrom
        timer.removeCallbacks(onSilence)
        val canSwitch = switchedFrom == null && withWww(url) != null
        timer.postDelayed(onSilence, if (canSwitch) SWITCH_MS else SLOW_MS)
    }

    /** Some sites, such as fanfiction.net, answer only at the address with "www.". */
    private fun switchToWww(url: String): Boolean {
        if (switchedFrom != null) return false
        val other = withWww(url) ?: return false
        unanswered += url
        await(other, switchedFrom = url)
        super.loadUrl(other)
        return true
    }

    /**
     * The system's error page for the address that was given up on may appear after the switch
     * and cancel it, so the new address is opened once more.
     */
    private fun retryAfterErrorPage(url: String): Boolean {
        if (url != switchedFrom) return false
        awaited?.let { super.loadUrl(it) }
        return true
    }

    private fun arrived(url: String) {
        if (retryAfterErrorPage(url)) return
        unanswered -= url
        awaited = null
        switchedFrom = null
        timer.removeCallbacks(onSilence)
        clearSlow()
    }

    private fun clearSlow() {
        if (problem?.kind == LoadProblem.Kind.SLOW) problem = null
    }

    private fun failed(url: String, kind: LoadProblem.Kind) {
        // A late answer about the address that was given up on.
        if (url == switchedFrom) return
        if (switchToWww(url)) return
        problem = LoadProblem(switchedFrom ?: url, kind)
        awaited = null
        switchedFrom = null
        timer.removeCallbacks(onSilence)
    }

    private fun pageAddress() = url.orEmpty().takeUnless { it == START }.orEmpty()

    private fun notifyChanged() = listener.onPageChanged(
        if (beforeFirst) PageState("", "", canGoBack = false, canGoForward = true)
        else PageState(pageAddress(), title.orEmpty(), canGoBack(), canGoForward()),
    )

    /** A small picture of the upper part of what is on the screen, or null before the page is shown. */
    fun picture(): Bitmap? {
        if (width <= 0 || height <= 0 || awaited != null) return null
        val scale = PICTURE_WIDTH / width.toFloat()
        val picture = Bitmap.createBitmap(PICTURE_WIDTH, (minOf(height, width * 5 / 4) * scale).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
        draw(
            Canvas(picture).apply {
                drawColor(Color.WHITE)
                scale(scale, scale)
                translate(-scrollX.toFloat(), -scrollY.toFloat())
            },
        )
        return picture.takeUnless { isBlank(it) }
    }

    /** Nothing is drawn yet. */
    private fun isBlank(picture: Bitmap): Boolean {
        val first = picture.getPixel(0, 0)
        for (x in 0 until picture.width step 7) for (y in 0 until picture.height step 5) if (picture.getPixel(x, y) != first) return false
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        tapTaken = false
        gestures.onTouchEvent(event)
        if (!tapTaken) return super.onTouchEvent(event)
        // The page has seen the finger go down. Cancelling is how it learns that this is not a click.
        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
        return super.onTouchEvent(cancel).also { cancel.recycle() }
    }

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(WithExplain(callback), type)

    /** Opens the link to another page of the book at this point, if there is one. */
    suspend fun followBookLink(x: Float, y: Float): Boolean {
        if (!BookPages.isBook(url)) return false
        val link = ask("linkAt($x, $y)")?.optString("href")
        if (!BookPages.isBook(link)) return false
        loadUrl(link!!)
        return true
    }

    suspend fun wordAt(x: Float, y: Float, languageCode: String): PageText? =
        ask("wordAt($x, $y, ${JSONObject.quote(languageCode)})")?.toPageText()

    suspend fun selectedText(): PageText? = ask("selection()")?.toPageText()

    fun markSelection() = callReader("markSelection()")

    /** Text read so far, latest part first to keep when it is longer than [maxChars]. */
    suspend fun seenText(maxChars: Int): PageContext = ask("seenText($maxChars)").toContext().withEarlierPages(maxChars)

    /** Text read so far, around the last tapped or selected text. */
    suspend fun seenAround(maxChars: Int): PageContext = ask("seenAround($maxChars)").toContext().withEarlierPages(maxChars)

    /** At the start of a chapter AI also gets the end of the previous one. */
    private suspend fun PageContext.withEarlierPages(maxChars: Int): PageContext {
        val books = books ?: return this
        val address = url
        val room = maxChars - text.length - 1
        if (truncated || room < MIN_EARLIER || !BookPages.isBook(address)) return this
        val earlier = withContext(Dispatchers.IO) { books.textBefore(address.orEmpty(), room) }
        return if (earlier.isEmpty()) this else copy(text = "$earlier\n$text", truncated = true)
    }

    /** Prepares the page to be read aloud, from the top of the screen on. */
    suspend fun startAloud(): AloudText? {
        val answer = ask("startAloud()") ?: return null
        val pieces = answer.getJSONArray("pieces")
        val ends = answer.getJSONArray("ends")
        return AloudText(
            answer.optString("title"), List(pieces.length(), pieces::getString), List(ends.length(), ends::getInt).toSet(),
            answer.optInt("first"), languageIn(answer),
        )
    }

    fun showAloud(place: AloudPlace) = callReader("showAloud(${place.piece}, ${place.start}, ${place.end})")

    /** The word at this place in the text that is read aloud: its piece and its first letter in the piece. */
    suspend fun aloudAt(x: Float, y: Float, language: String): Pair<Int, Int>? =
        ask("aloudAt($x, $y, ${JSONObject.quote(language)})")?.let { it.getInt("piece") to it.getInt("letter") }

    fun stopAloud() = callReader("stopAloud()")

    /**
     * Opens the next chapter of a book that has any text and prepares it, or returns null after the last one.
     * [onOpen] hears the address before it is opened, and [prepare] works on the page before it is read.
     */
    suspend fun nextAloud(onOpen: (String) -> Unit, prepare: suspend () -> Unit): AloudText? {
        while (BookPages.isBook(url)) {
            val next = ask("nextChapter()")?.optString("href")?.takeIf(BookPages::isBook) ?: return null
            onOpen(next)
            loadUrl(next)
            withTimeoutOrNull(NEXT_CHAPTER_MS) {
                while (progress < 100 || url != next || awaited != null) delay(200)
            } ?: return null
            prepare()
            val text = startAloud() ?: return null
            // Some chapters are only a picture.
            if (text.pieces.isNotEmpty()) return text.copy(first = 0)
        }
        return null
    }

    override val isWatched get() = isShown && windowVisibility == VISIBLE

    override suspend fun startTranslation(native: Language): PageSample? =
        ask("translatePage(${JSONObject.quote(native.code)})")?.let { PageSample(it.optString("sample"), languageIn(it)) }

    override suspend fun nextTexts(): PageTexts? {
        val answer = ask("nextTexts()") ?: return null
        val ids = answer.getJSONArray("ids")
        val texts = answer.getJSONArray("texts")
        return PageTexts(if (ids.length() == 0) "" else ids.toString(), List(texts.length(), texts::getString))
    }

    override fun putTexts(ids: String, texts: List<String?>) = callReader("putTexts($ids, ${JSONArray(texts)})")

    override fun showOriginal() = callReader("showOriginal()")

    /** What the page says about its language. */
    private fun languageIn(answer: JSONObject) =
        answer.optString("lang").substringBefore('-').lowercase().takeIf { it.isNotEmpty() }?.let(::Language)

    fun clearHighlight() = callReader("clear()")

    private fun callReader(call: String) = evaluateJavascript("window.__reader && __reader.$call", null)

    private suspend fun ask(call: String): JSONObject? = if (beforeFirst) null else suspendCancellableCoroutine { continuation ->
        evaluateJavascript("window.__reader ? __reader.$call : null") { result ->
            continuation.resume(
                if (result == null || result == "null") null else runCatching { JSONObject(result) }.getOrNull(),
            )
        }
    }

    private fun JSONObject.toPageText(): PageText? {
        val r = optJSONObject("rect") ?: return null
        fun side(name: String) = r.optDouble(name, 0.0).toFloat()
        return PageText(
            optString("text"),
            optString("sentence"),
            RectF(side("left"), side("top"), side("right"), side("bottom")),
            optInt("at"),
            if (isNull("saved")) null else optString("saved"),
        )
    }

    private fun JSONObject?.toContext() = PageContext(
        this?.optString("title").orEmpty(),
        this?.optString("text").orEmpty(),
        this?.optBoolean("truncated") ?: false,
    )

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") {
                if (!request.isForMainFrame) return false
                val url = request.url.toString()
                val mobile = mobileVersion(url)
                // Within one site the choice between its versions is left to the reader.
                if (mobile != url && !sameSite(view.url, url)) {
                    loadUrl(mobile)
                    return true
                }
                await(url)
                return false
            }
            val link = AppLink.of(request.url) ?: return true
            val isHarmless = scheme in EXTERNAL_SCHEMES
            // Other apps open only after a tap.
            if (request.hasGesture() && (isHarmless || ads?.stopsApps == false) && link.open(context)) return true
            val other = link.page
            if (other != null && request.isForMainFrame) loadUrl(mobileVersion(other))
            else if (request.hasGesture() && !isHarmless) listener.onStopped(Stopped.App(link))
            return true
        }

        /** On its own thread. Files of a book are given only to that book, not to sites. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val isBook = BookPages.isBook(request.url.toString())
            if (request.isForMainFrame) {
                showsBook = isBook
                adsPage = request.url.toString()
            }
            if (!isBook) {
                val isAd = !request.isForMainFrame && !showsBook && ads?.stops(request.url.toString(), adsPage, request.requestHeaders["Accept"]) == true
                return if (isAd) nothing() else null
            }
            return if (books != null && showsBook) books.respond(request.url)
            else nothing()
        }

        private fun nothing() = WebResourceResponse("text/plain", null, 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) failed(request.url.toString(), problemKind(error.errorCode))
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            // The system does not say whether this was the page itself or something on it.
            val page = awaited ?: return
            if (Uri.parse(page).host == Uri.parse(error.url).host) failed(page, LoadProblem.Kind.INSECURE)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Without this the system closes the whole app.
            listener.onPageCrashed()
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            // After a redirect the address is another one.
            adsPage = url
            notifyChanged()
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            arrived(url)
            startReader()
            hideAds()
        }

        override fun onPageFinished(view: WebView, url: String) {
            retryAfterErrorPage(url)
            startReader()
            returnToPlace(url)
            notifyChanged()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            arrived(url)
            notifyChanged()
        }
    }

    /**
     * The system selection menu. "Explain" and "Translate" stand in it at once, the rest is under the three dots.
     * Where the reader writes, the menu stays as it was, because there cutting and pasting matter more.
     */
    private inner class WithExplain(private val original: ActionMode.Callback) : ActionMode.Callback2() {
        private val translator = GoogleTranslate(context)

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            selecting = original.onCreateActionMode(mode, menu)
            return selecting
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val changed = original.onPrepareActionMode(mode, menu)
            if (menu.findItem(R.id.action_explain) != null) return changed
            val others = List(menu.size(), menu::getItem)
            fun find(id: Int, name: Int) = others.firstOrNull { it.itemId == id || it.title?.toString() == context.getString(name) }
            val isWriting = find(android.R.id.cut, android.R.string.cut) != null || find(android.R.id.paste, android.R.string.paste) != null
            menu.add(Menu.NONE, R.id.action_explain, 0, R.string.explain).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            if (isWriting) return true
            // The translator puts itself into this menu on some phones; once is enough.
            others.filter { it.intent?.component?.packageName == GoogleTranslate.PACKAGE }.forEach { it.isVisible = false }
            others.forEach { it.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER) }
            menu.add(Menu.NONE, R.id.action_translate, 0, R.string.translate).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            val copy = find(android.R.id.copy, android.R.string.copy)
            menu.add(Menu.NONE, R.id.action_google, copy?.order ?: 0, translator.label())
                .setContentDescription(context.getString(R.string.google_translate))
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            return true
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                // The listener reads the selection first, then the menu may close.
                R.id.action_explain -> listener.onExplainSelection()
                R.id.action_translate -> listener.onTranslateSelection()
                R.id.action_google -> evaluateJavascript("getSelection().toString()") { answer ->
                    val text = JSONArray("[$answer]").optString(0).trim()
                    if (text.isNotEmpty() && !translator.open(text)) listener.onNoTranslator(text)
                }
                else -> return original.onActionItemClicked(mode, item)
            }
            postDelayed({ mode.finish() }, 300)
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            selecting = false
            original.onDestroyActionMode(mode)
        }

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (original is ActionMode.Callback2) {
                original.onGetContentRect(mode, view, outRect)
            } else {
                super.onGetContentRect(mode, view, outRect)
            }
        }
    }

    private companion object {
        const val START = "about:blank"
        const val PICTURE_WIDTH = 400

        /** Less room than this is not worth filling with the previous chapter. */
        const val MIN_EARLIER = 300
        const val SLOW_MS = 20_000L
        const val NEXT_CHAPTER_MS = 15_000L

        /** How long an address without "www." may stay silent before the one with it is tried. */
        const val SWITCH_MS = 8_000L
        const val FIRST_LOOK_MS = 400L
        const val LAST_LOOK_MS = 3_000L

        /** They only start a letter, a call or a message, which the reader still has to send. */
        val EXTERNAL_SCHEMES = setOf("mailto", "tel", "sms")
    }
}
