package app.learnbrowser.web

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import app.learnbrowser.FullScreen
import app.learnbrowser.R
import app.learnbrowser.Texts
import app.learnbrowser.adblock.AdBlocker
import app.learnbrowser.adblock.Counted
import app.learnbrowser.ai.PageContext
import app.learnbrowser.aloud.AloudPlace
import app.learnbrowser.aloud.AloudText
import app.learnbrowser.books.BookPages
import app.learnbrowser.books.Place
import app.learnbrowser.data.Downloads
import app.learnbrowser.data.Language
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.data.SiteStore
import app.learnbrowser.present
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import platform.CoreFoundation.CFArrayGetCount
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.CFBridgingRelease
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorFailingURLStringErrorKey
import platform.Foundation.NSURLRequest
import platform.Security.SecCertificateCopyData
import platform.Security.SecCertificateCopySubjectSummary
import platform.Security.SecCertificateRef
import platform.Security.SecTrustCopyCertificateChain
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UIColor
import platform.UIKit.UIGestureRecognizer
import platform.UIKit.UIGestureRecognizerDelegateProtocol
import platform.UIKit.UIGestureRecognizerStateBegan
import platform.UIKit.UIGestureRecognizerStateEnded
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UILongPressGestureRecognizer
import platform.UIKit.UIScrollViewContentInsetAdjustmentBehavior
import platform.UIKit.UITapGestureRecognizer
import platform.UIKit.UITextField
import platform.UIKit.UITouch
import platform.WebKit.WKContentWorld
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKMediaCaptureType
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationResponse
import platform.WebKit.WKNavigationResponsePolicy
import platform.WebKit.WKNavigationType
import platform.WebKit.WKNavigationTypeLinkActivated
import platform.WebKit.WKPermissionDecision
import platform.WebKit.WKSecurityOrigin
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWindowFeatures
import platform.WebKit.javaScriptEnabled
import platform.darwin.NSObject
import platform.objc.sel_registerName
import shim.toByteArray

/**
 * The page, with the same abilities as the one of the Android app. The app asks it questions through
 * reader.js, which lives in a world of its own: the page can neither see it nor call the app.
 */
class ReaderWebView(
    private val context: Context, private val listener: Listener, private val books: BookPages? = null, val isPrivate: Boolean = false,
    private val ads: AdBlocker? = null, private val player: PagePlayer.Ear? = null,
) : TranslatedPage {
    interface Listener {
        fun onTap(x: Float, y: Float, isSecond: Boolean)
        fun onMoved()
        fun onExplainSelection()
        fun onTranslateSelection() = Unit
        fun onNoTranslator(text: String) = Unit
        fun onPageChanged(page: PageState)
        fun onIcon(icon: Bitmap)
        fun onBigIcon(address: String) = Unit
        fun onSiteAsks(request: SiteRequest) = request.answer(emptySet())
        fun onSiteStopsAsking() = Unit
        fun onProgress(percent: Int)
        fun onWindow(): ReaderWebView? = null
        fun onNewTab(url: String) = Unit
        fun onFullScreen(full: FullScreen?) = Unit
        fun onClosed() = Unit
        fun onStopped(what: Stopped) = Unit
        fun onLoadProblem(problem: LoadProblem?)
        fun onFile(offer: app.learnbrowser.data.FileOffer) = Unit
        fun onPicture(picture: PagePicture) = Unit
        fun onPageCrashed()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val world = WKContentWorld.worldWithName("reader")
    private val client = Client()
    private var way: PagePlayer.Way? = null
    val view: PageView

    /** Whether the whole screen is given to the page. */
    private var isFull = false

    init {
        val configuration = (forWindow ?: WKWebViewConfiguration()).also { forWindow = null }
        // A window gets the settings of the page that opened it, but the scripts are its own.
        configuration.userContentController = WKUserContentController()
        if (isPrivate) Incognito.join(configuration)
        configuration.applicationNameForUserAgent = "Version/26.0 Mobile/15E148 Safari/604.1"
        configuration.allowsInlineMediaPlayback = true
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = true
        if (books != null && configuration.urlSchemeHandlerForURLScheme(BOOK_SCHEME) == null) configuration.setURLSchemeHandler(BookShelf(books), BOOK_SCHEME)
        if (player != null) way = PagePlayer.join(configuration, player, ::askFull)
        configuration.userContentController.addUserScript(
            WKUserScript(TAPS, WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, forMainFrameOnly = true, inContentWorld = world),
        )
        view = PageView(CGRectMake(0.0, 0.0, 390.0, 700.0), configuration)
        view.navigationDelegate = client
        view.UIDelegate = client
        view.allowsLinkPreview = false
        view.allowsBackForwardNavigationGestures = false
        view.scrollView.contentInsetAdjustmentBehavior = UIScrollViewContentInsetAdjustmentBehavior.UIScrollViewContentInsetAdjustmentNever
        view.onExplain = { listener.onExplainSelection() }
        view.addGestureRecognizer(UITapGestureRecognizer(client, sel_registerName("onTap:")).apply { delegate = client; cancelsTouchesInView = false })
        view.addGestureRecognizer(UILongPressGestureRecognizer(client, sel_registerName("onHold:")).apply { delegate = client; cancelsTouchesInView = false; minimumPressDuration = 0.45 })
        scope.launch { watch() }
    }

    val url: String? get() = view.URL?.absoluteString
    val title: String? get() = view.title
    private val progress get() = (view.estimatedProgress * 100).toInt()

    private fun askFull(on: Boolean) {
        val way = way ?: return
        if (on == isFull) return
        isFull = on
        listener.onFullScreen(if (on) FullScreen(view) { askFull(false) } else null)
        way.tell(view, null, if (on) "full" else "small")
    }

    /** What the system does not report by itself is looked at a few times a second. */
    private suspend fun watch() {
        var last: Any? = null
        var lastProgress = -1
        var lastTop = 0.0
        while (true) {
            if (isWatched) {
                val now = Triple(url, title, view.canGoBack to view.canGoForward)
                if (now != last && !isAsking) {
                    last = now
                    if (awaited == null) url?.let(::arrived)
                    notifyChanged()
                }
                val percent = if (view.loading) progress.coerceAtMost(99) else 100
                if (percent != lastProgress) {
                    lastProgress = percent
                    listener.onProgress(percent)
                    if (percent == 100) clearSlow()
                }
                val top = view.scrollView.contentOffset.useContents { y }
                if (top != lastTop) {
                    lastTop = top
                    if (toReturn == null && BookPages.isBook(url)) savePlace()
                }
            }
            delay(150)
        }
    }

    /** The page being opened, until its first content arrives. */
    private var awaited: String? = null
    /** The address is already the next one, which can still turn out to be a file. */
    private val isAsking get() = view.loading && view.backForwardList.currentItem?.URL?.absoluteString != url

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
    private var silence: Job? = null

    /** The page of a book that has not yet been scrolled to where the reader stopped. */
    private var toReturn: String? = null

    private fun savePlace() {
        val (book, chapter) = books?.chapterAt(url ?: return) ?: return
        val height = view.scrollView.contentSize.useContents { height }.coerceAtLeast(1.0)
        books.store.savePlace(book.id, Place(chapter, (view.scrollView.contentOffset.useContents { y } / height).toFloat().coerceIn(0f, 1f)))
    }

    private fun returnToPlace(address: String) {
        if (toReturn != address) return
        toReturn = null
        val (book, chapter) = books?.chapterAt(address) ?: return
        val place = books.store.place(book.id)
        when {
            // Where in the page a note or a link leads matters more.
            address.contains('#') -> Unit
            place.chapter != chapter -> savePlace()
            place.part > 0 -> run("scrollTo(0, ${place.part} * document.documentElement.scrollHeight)")
        }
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
            formsScript = runCatching { asset("forms/$languageCode.js") }.getOrNull()
            formsScript?.let(::run)
        }
        markLearning()
    }

    private fun markLearning() = callReader("setLearning($learning)")

    private fun startReader() {
        formsScript?.let(::run)
        run("if (document.body) {$READER\n}")
        markLearning()
        showTranslating()
    }

    /** Taps go to [Listener.onTap] and do not press links and buttons. */
    var translating = false
        set(value) {
            field = value
            showTranslating()
        }

    private fun showTranslating() = run("window.__llbTaps = $translating")

    private fun run(script: String) = view.evaluateJavaScript(script, null, world) { _, _ -> }

    private suspend fun read(expression: String): String? = suspendCancellableCoroutine { next ->
        view.evaluateJavaScript("JSON.stringify($expression)", null, world) { answer, _ -> next.resume(answer as? String) }
    }

    /** For private tabs, whose answers are not kept. */
    private var allowsWindows = false

    fun allowWindows() {
        allowsWindows = true
    }

    private fun stoppedWindow(ads: AdBlocker) {
        ads.count(Counted.POPUPS)
        listener.onStopped(Stopped.Window(SiteStore.hostOf(pageAddress())))
    }

    private var hiding: Job? = null

    /** Hides the places of ads, first those known beforehand and then those that appear. */
    private fun hideAds() {
        hiding?.cancel()
        val ads = ads ?: return
        val page = pageAddress()
        if (BookPages.isBook(page) || !ads.hides(page)) return
        hiding = scope.launch {
            var isStarted = false
            var wait = 400L
            while (true) {
                // Right after the start the lists may not be read yet.
                if (isWatched && ads.isBuilt) {
                    if (!isStarted) {
                        isStarted = true
                        run(ADS)
                        run("window.__ads && __ads.hide(${JSONArray(ads.hidden(page))})")
                    }
                    val names = read("window.__ads ? __ads.names() : []")?.let { runCatching { JSONArray(it) }.getOrNull() }
                    if (names != null && names.length() > 0) {
                        val all = List(names.length(), names::getString)
                        val found = withContext(Dispatchers.Default) { ads.hidden(page, all) }
                        if (found.isNotEmpty()) run("window.__ads && __ads.hide(${JSONArray(found)})")
                    }
                }
                delay(wait)
                wait = (wait * 2).coerceAtMost(3_000)
            }
        }
    }

    fun setPrivacy(@Suppress("UNUSED_PARAMETER") foreignCookies: Boolean, warnsOfDanger: Boolean) {
        // Cookies of other sites are always stopped by the system here.
        view.configuration.preferences.fraudulentWebsiteWarningEnabled = warnsOfDanger
    }

    /** Null for pages without protection. */
    val siteCertificate: SiteCertificate? get() {
        if (!pageAddress().startsWith("https:")) return null
        val trust = view.serverTrust ?: return null
        val chain = SecTrustCopyCertificateChain(trust) ?: return null
        try {
            val all = (0 until CFArrayGetCount(chain)).mapNotNull {
                @Suppress("UNCHECKED_CAST") (CFArrayGetValueAtIndex(chain, it) as SecCertificateRef?)
            }
            val names = all.map { CFBridgingRelease(SecCertificateCopySubjectSummary(it)) as? String ?: "" }
            val data = (CFBridgingRelease(SecCertificateCopyData(all.firstOrNull() ?: return null)) as NSData).toByteArray()
            val print = MessageDigest.getInstance("SHA-256").digest(data).joinToString(":") { (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }
            return SiteCertificate(names.firstOrNull().orEmpty(), null, names.getOrNull(1).orEmpty(), null, null, print)
        } finally {
            CFRelease(chain)
        }
    }

    /** As they were when the page was opened: the system tells them only later. */
    var cookieCount = 0
        private set

    private suspend fun cookies(address: String): String? {
        val all = suspendCancellableCoroutine { next ->
            view.configuration.websiteDataStore.httpCookieStore.getAllCookies { next.resume(it.orEmpty().filterIsInstance<NSHTTPCookie>()) }
        }
        val uri = Uri.parse(address)
        val host = uri.host.orEmpty().lowercase()
        return all.filter { cookie ->
            val domain = cookie.domain.lowercase()
            val fits = if (domain.startsWith(".")) host == domain.drop(1) || host.endsWith(domain) else host == domain
            fits && uri.path.orEmpty().ifEmpty { "/" }.startsWith(cookie.path) && (!cookie.secure || uri.scheme == "https")
        }.joinToString("; ") { "${it.name}=${it.value}" }.ifEmpty { null }
    }

    /** Deletes what this site keeps on the phone and opens the page anew. */
    fun forgetSite() = SiteData.forget(view.configuration.websiteDataStore, pageAddress()) { reload() }

    /** Opens an address that comes from outside the current page, in its mobile version if it has one. */
    fun open(url: String) = loadUrl(mobileVersion(url))

    /** The start screen is an empty page, so that it has its place in the history. */
    fun openStart() = loadUrl(START)

    /** The start screen shown before the first page of the history. That page waits underneath. */
    private var beforeFirst = false

    fun loadUrl(url: String) {
        beforeFirst = false
        await(url)
        load(url)
    }

    private fun load(url: String) {
        val address = NSURL.URLWithString(url) ?: NSURL.URLWithString(url.replace(" ", "%20").encodedLetters()) ?: return failed(url, LoadProblem.Kind.OTHER)
        prepareAds(url)
        say("wanted")
        view.loadRequest(NSURLRequest(address))
    }

    private fun String.encodedLetters() = map { if (it.code < 128) it.toString() else Uri.encode(it.toString()) }.joinToString("")

    private fun say(what: String) = android.util.Log.i("Page", "$what ${if (BookPages.isBook(url)) "book" else "site"}")

    private fun prepareAds(page: String) = AdRules.applyTo(view.configuration.userContentController, !BookPages.isBook(page) && ads?.hides(page) == true)

    fun reload() {
        await(url.orEmpty())
        prepareAds(url.orEmpty())
        if (view.URL == null) awaited?.let(::load) else view.reload()
    }

    /** From any page there is a way back: before the first one comes the start screen. */
    private fun canGoBack(): Boolean {
        if (beforeFirst) return false
        val opening = awaited?.let { it != START } ?: false
        return opening || pageAddress().isNotEmpty() || itemAt(historyStep(-1)) != null
    }

    private fun canGoForward() = beforeFirst || itemAt(historyStep(1)) != null

    fun goBack() {
        val step = historyStep(-1)
        if (itemAt(step) != null) return move(step)
        if (!canGoBack()) return
        beforeFirst = true
        stop()
    }

    fun goForward() {
        if (!beforeFirst) return move(historyStep(1))
        beforeFirst = false
        notifyChanged()
    }

    /** Stops opening the page. What was on the screen before stays there. */
    fun stop() {
        view.stopLoading()
        awaited = null
        switchedFrom = null
        problem = null
        silence?.cancel()
        notifyChanged()
    }

    fun destroy() {
        scope.cancel()
        view.stopLoading()
        view.navigationDelegate = null
        view.UIDelegate = null
        view.onExplain = null
        view.configuration.userContentController.run {
            removeAllUserScripts()
            if (way != null) removeScriptMessageHandlerForName(PagePlayer.NAME)
        }
        view.removeFromSuperview()
    }

    fun onPause() = view.pauseAllMediaPlaybackWithCompletionHandler(null)
    fun onResume() = Unit

    fun saveState(to: Bundle) {
        to.state = view.interactionState
    }

    fun restoreState(from: Bundle): Any? = from.state?.also { view.interactionState = it }

    /** Hides the message about a slow site and gives the site the same time again. */
    fun keepWaiting() {
        awaited?.let { await(it, switchedFrom) }
    }

    private fun itemAt(step: Int) = view.backForwardList.itemAtIndex(step.toLong())

    private fun move(steps: Int) {
        val item = itemAt(steps) ?: return
        await(item.URL.absoluteString.orEmpty())
        prepareAds(item.URL.absoluteString.orEmpty())
        view.goToBackForwardListItem(item)
    }

    /** How far to go in [direction], -1 or 1, without stopping at [unanswered] addresses. */
    private fun historyStep(direction: Int): Int {
        var step = direction
        while (itemAt(step)?.URL?.absoluteString?.let { it in unanswered } == true) step += direction
        return step
    }

    private fun await(url: String, switchedFrom: String? = null) {
        problem = null
        awaited = url
        toReturn = url.takeIf(BookPages::isBook)
        this.switchedFrom = switchedFrom
        silence?.cancel()
        val canSwitch = switchedFrom == null && withWww(url) != null
        silence = scope.launch {
            delay(if (canSwitch) 8_000 else 20_000)
            val waited = awaited
            if (waited != null && view.loading && !switchToWww(waited)) problem = LoadProblem(switchedFrom ?: waited, LoadProblem.Kind.SLOW)
        }
    }

    /** Some sites, such as fanfiction.net, answer only at the address with "www.". */
    private fun switchToWww(url: String): Boolean {
        if (switchedFrom != null) return false
        val other = withWww(url) ?: return false
        unanswered += url
        await(other, switchedFrom = url)
        load(other)
        return true
    }

    private fun arrived(url: String) {
        unanswered -= url
        awaited = null
        switchedFrom = null
        silence?.cancel()
        clearSlow()
    }

    private fun clearSlow() {
        if (problem?.kind == LoadProblem.Kind.SLOW) problem = null
    }

    private fun failed(url: String, kind: LoadProblem.Kind) {
        // A late answer about the address that was given up on.
        if (url == switchedFrom) return
        if (kind != LoadProblem.Kind.INSECURE && switchToWww(url)) return
        problem = LoadProblem(switchedFrom ?: url, kind)
        awaited = null
        switchedFrom = null
        silence?.cancel()
    }

    private fun pageAddress() = url.orEmpty().takeUnless { it == START }.orEmpty()

    private fun notifyChanged() = listener.onPageChanged(
        if (beforeFirst) PageState("", "", canGoBack = false, canGoForward = true)
        else PageState(pageAddress(), title.orEmpty(), canGoBack(), canGoForward()),
    )

    /** A small picture of the upper part of what is on the screen, or null before the page is shown. */
    fun picture(): Bitmap? {
        if (view.window == null) return null
        val (width, height) = view.bounds.useContents { size.width to size.height }
        if (width <= 0 || height <= 0) return null
        val scale = 400 / width
        val format = UIGraphicsImageRendererFormat.defaultFormat().apply { this.scale = 1.0; opaque = true }
        val image = UIGraphicsImageRenderer(size = CGSizeMake(400.0, minOf(height, width * 5 / 4) * scale), format = format).imageWithActions {
            UIColor.whiteColor.setFill()
            it?.fillRect(CGRectMake(0.0, 0.0, 400.0, 500.0))
            view.drawViewHierarchyInRect(CGRectMake(0.0, 0.0, width * scale, height * scale), afterScreenUpdates = false)
        }
        return Bitmap.ofPhoto(image)
    }

    /** Opens the link to another page of the book at this point, if there is one. */
    suspend fun followBookLink(x: Float, y: Float): Boolean {
        if (!BookPages.isBook(url)) return false
        val link = ask("linkAt($x, $y)")?.optString("href")
        if (!BookPages.isBook(link)) return false
        loadUrl(link!!)
        return true
    }

    suspend fun wordAt(x: Float, y: Float, languageCode: String): PageText? = ask("wordAt($x, $y, ${JSONObject.quote(languageCode)})")?.toPageText()

    fun markSelection() = callReader("markSelection()")

    suspend fun selectedText(): PageText? = ask("selection()")?.toPageText()

    /** Text read so far, latest part first to keep when it is longer than [maxChars]. */
    suspend fun seenText(maxChars: Int): PageContext = ask("seenText($maxChars)").toContext().withEarlierPages(maxChars)

    /** Text read so far, around the last tapped or selected text. */
    suspend fun seenAround(maxChars: Int): PageContext = ask("seenAround($maxChars)").toContext().withEarlierPages(maxChars)

    /** At the start of a chapter AI also gets the end of the previous one. */
    private suspend fun PageContext.withEarlierPages(maxChars: Int): PageContext {
        val books = books ?: return this
        val address = url
        val room = maxChars - text.length - 1
        if (truncated || room < 300 || !BookPages.isBook(address)) return this
        val earlier = withContext(Dispatchers.IO) { books.textBefore(address.orEmpty(), room) }
        return if (earlier.isEmpty()) this else copy(text = "$earlier\n$text", truncated = true)
    }

    /** Prepares the page to be read aloud, from the top of the screen on. */
    suspend fun startAloud(): AloudText? {
        val answer = ask("startAloud()") ?: return null
        val pieces = answer.getJSONArray("pieces")
        val ends = answer.getJSONArray("ends")
        return AloudText(
            answer.optString("title"), List(pieces.length(), pieces::getString), List(ends.length(), ends::getInt).toSet(), answer.optInt("first"), languageIn(answer),
        )
    }

    fun showAloud(place: AloudPlace) = callReader("showAloud(${place.piece}, ${place.start}, ${place.end})")

    /** The word at this place in the text that is read aloud: its piece and its first letter in the piece. */
    suspend fun aloudAt(x: Float, y: Float, language: String): Pair<Int, Int>? =
        ask("aloudAt($x, $y, ${JSONObject.quote(language)})")?.let { it.getInt("piece") to it.getInt("letter") }

    fun stopAloud() = callReader("stopAloud()")

    /** Opens the next chapter of a book that has any text and prepares it, or returns null after the last one. */
    suspend fun nextAloud(onOpen: (String) -> Unit, prepare: suspend () -> Unit): AloudText? {
        while (BookPages.isBook(url)) {
            val next = ask("nextChapter()")?.optString("href")?.takeIf(BookPages::isBook) ?: return null
            onOpen(next)
            loadUrl(next)
            withTimeoutOrNull(15_000) {
                while (view.loading || url != next || awaited != null) delay(200)
            } ?: return null
            startReader()
            prepare()
            val text = startAloud() ?: return null
            // Some chapters are only a picture.
            if (text.pieces.isNotEmpty()) return text.copy(first = 0)
        }
        return null
    }

    override val isWatched get() = view.window != null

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
    private fun languageIn(answer: JSONObject) = answer.optString("lang").substringBefore('-').lowercase().takeIf { it.isNotEmpty() }?.let(::Language)

    fun clearHighlight() = callReader("clear()")

    private fun callReader(call: String) = run("window.__reader && __reader.$call")

    private suspend fun ask(call: String): JSONObject? {
        if (beforeFirst) return null
        val answer = read("window.__reader ? __reader.$call : null")
        return if (answer == null || answer == "null") null else runCatching { JSONObject(answer) }.getOrNull()
    }

    private fun JSONObject.toPageText(): PageText? {
        val r = optJSONObject("rect") ?: return null
        fun side(name: String) = r.optDouble(name, 0.0).toFloat()
        return PageText(
            optString("text"), optString("sentence"), RectF(side("left"), side("top"), side("right"), side("bottom")), optInt("at"),
            if (isNull("saved")) null else optString("saved"),
        )
    }

    private fun JSONObject?.toContext() = PageContext(this?.optString("title").orEmpty(), this?.optString("text").orEmpty(), this?.optBoolean("truncated") ?: false)

    /** The site keeps pictures of itself; the biggest one looks best on the home screen. */
    private suspend fun findIcon() {
        val page = url ?: return
        if (!page.startsWith("http")) return
        val links = read(ICONS)?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return
        val big = links.optString(0).orEmpty()
        val small = links.optString(1).orEmpty()
        if (url != page) return
        if (big.startsWith("http")) listener.onBigIcon(big)
        for (address in listOf(small, big, Uri.parse(page).let { "${it.scheme}://${it.authority}/favicon.ico" }).filter { it.startsWith("http") }.distinct()) {
            val data = withContext(Dispatchers.IO) {
                try {
                    http.newCall(Request.Builder().url(address).header("User-Agent", userAgent).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
                } catch (_: Exception) {
                    null
                }
            } ?: continue
            val icon = Bitmap.read(data, 192) ?: continue
            if (url == page) listener.onIcon(icon)
            return
        }
    }

    /** What reader.js saw at the moment of the touch: a picture, the player, a frame; and whether text was selected. */
    private var atTouch: Deferred<JSONObject?>? = null
    private var lastTap = Triple(0L, 0f, 0f)

    private fun place(finger: UIGestureRecognizer): Pair<Float, Float> {
        val (width, height) = view.bounds.useContents { size.width to size.height }
        return finger.locationInView(view).useContents { (x / width).toFloat() to (y / height).toFloat() }
    }

    private fun touched(touch: UITouch) {
        val (width, height) = view.bounds.useContents { size.width to size.height }
        val (x, y) = touch.locationInView(view).useContents { x / width to y / height }
        atTouch = scope.async {
            read("window.__reader && (__reader.uncover($x, $y), { ...__reader.pictureAt($x, $y), selected: !getSelection().isCollapsed })")
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
        }
    }

    private suspend fun tapped(x: Float, y: Float) {
        val under = withTimeoutOrNull(400) { atTouch?.await() }
        val now = shim.System.nanoTime() / 1_000_000
        when {
            // The page may not end the selection itself, for example when the tap lands on an ad.
            under?.optBoolean("selected") == true -> callReader("deselect()")
            // The buttons of the player work in the translate mode too.
            under?.has("player") == true -> Unit
            translating -> {
                val (time, oldX, oldY) = lastTap
                val (width, height) = view.bounds.useContents { size.width to size.height }
                val isSecond = now - time < 350 && kotlin.math.hypot((x - oldX) * width, (y - oldY) * height) < 40
                lastTap = if (isSecond) Triple(0L, 0f, 0f) else Triple(now, x, y)
                listener.onTap(x, y, isSecond)
            }
            under?.has("frame") != true -> listener.onMoved()
        }
    }

    private suspend fun held() {
        val source = withTimeoutOrNull(400) { atTouch?.await() }?.takeIf { it.has("src") }?.getString("src") ?: return
        if (beforeFirst || !(source.startsWith("http://") || source.startsWith("https://") || source.startsWith("data:image/"))) return
        listener.onPicture(PagePicture(source, pageAddress(), userAgent, if (source.startsWith("http")) cookies(source) else null))
    }

    private fun offer(url: String, disposition: String?, type: String?, size: Long) {
        val page = pageAddress()
        stop()
        scope.launch { listener.onFile(Downloads.offer(url, disposition, type, size, userAgent, page, if (url.startsWith("http")) cookies(url) else null)) }
    }

    private inner class Client : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol, UIGestureRecognizerDelegateProtocol {
        @kotlinx.cinterop.ObjCAction
        fun onTap(finger: UITapGestureRecognizer) {
            if (finger.state != UIGestureRecognizerStateEnded) return
            val (x, y) = place(finger)
            scope.launch { tapped(x, y) }
        }

        @kotlinx.cinterop.ObjCAction
        fun onHold(finger: UILongPressGestureRecognizer) {
            if (finger.state == UIGestureRecognizerStateBegan) scope.launch { held() }
        }

        @ObjCSignatureOverride
        override fun gestureRecognizer(gestureRecognizer: UIGestureRecognizer, shouldReceiveTouch: UITouch): Boolean {
            if (gestureRecognizer is UITapGestureRecognizer) touched(shouldReceiveTouch)
            return true
        }

        @ObjCSignatureOverride
        override fun gestureRecognizer(gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWithGestureRecognizer: UIGestureRecognizer) = true

        override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
            decisionHandler(if (allows(decidePolicyForNavigationAction)) WKNavigationActionPolicy.WKNavigationActionPolicyAllow else WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        }

        private fun allows(action: WKNavigationAction): Boolean {
            val address = action.request.URL?.absoluteString ?: return false
            val scheme = address.substringBefore(':').lowercase()
            val isMain = action.targetFrame?.mainFrame != false
            val isLink = action.navigationType == WKNavigationTypeLinkActivated
            if (action.shouldPerformDownload) {
                offer(address, null, null, 0)
                return false
            }
            if (scheme == BOOK_SCHEME) return isMain && books != null
            if (scheme == "about" || !isMain && (scheme == "data" || scheme == "blob")) return true
            if (scheme == "http" || scheme == "https") {
                // A new window is decided on later, and frames belong to their page.
                if (!isMain || action.targetFrame == null) return true
                val mobile = mobileVersion(address)
                // Within one site the choice between its versions is left to the reader.
                if (mobile != address && !sameSite(url, address)) {
                    loadUrl(mobile)
                    return false
                }
                prepareAds(address)
                // The system hands links to other sites over to their apps, but not what the browser opens itself.
                if (isLink && ads?.stopsApps != false && SiteStore.hostOf(address) != SiteStore.hostOf(pageAddress())) {
                    beforeFirst = false
                    await(address)
                    view.loadRequest(action.request)
                    return false
                }
                await(address)
                return true
            }
            val link = AppLink.of(Uri.parse(address)) ?: return false
            val isHarmless = scheme in setOf("mailto", "tel", "sms")
            if (isLink && (isHarmless || ads?.stopsApps == false) && link.open(context)) return false
            val other = link.page
            if (other != null && isMain) loadUrl(mobileVersion(other)) else if (isLink && !isHarmless) listener.onStopped(Stopped.App(link))
            return false
        }

        override fun webView(webView: WKWebView, decidePolicyForNavigationResponse: WKNavigationResponse, decisionHandler: (WKNavigationResponsePolicy) -> Unit) {
            val answer = decidePolicyForNavigationResponse.response
            val disposition = (answer as? NSHTTPURLResponse)?.valueForHTTPHeaderField("Content-Disposition")
            val isFile = decidePolicyForNavigationResponse.forMainFrame &&
                (!decidePolicyForNavigationResponse.canShowMIMEType || disposition?.trim()?.startsWith("attachment", ignoreCase = true) == true)
            decisionHandler(if (isFile) WKNavigationResponsePolicy.WKNavigationResponsePolicyCancel else WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
            // What was being opened is this file, so the page before it stays.
            if (isFile) offer(answer.URL?.absoluteString.orEmpty(), disposition, answer.MIMEType, answer.expectedContentLength.coerceAtLeast(0))
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) {
            say("asked")
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didCommitNavigation: WKNavigation?) {
            say("arrived")
            askFull(false)
            url?.let(::arrived)
            notifyChanged()
            hideAds()
            scope.launch {
                val page = url
                // The first texts of a long page can be read before the rest comes.
                delay(300)
                if (url == page && view.loading) startReader()
            }
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
            startReader()
            url?.let(::returnToPlace)
            notifyChanged()
            scope.launch {
                cookieCount = cookies(pageAddress())?.split("; ")?.size ?: 0
                findIcon()
            }
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) = broken(withError)

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) = Unit

        private fun broken(problem: NSError) {
            // Given up for something else, or turned into a file.
            if (problem.domain != "NSURLErrorDomain" || problem.code == -999L) return
            val address = problem.userInfo[NSURLErrorFailingURLStringErrorKey] as? String ?: awaited ?: return
            failed(
                address,
                when (problem.code.toInt()) {
                    -1003, -1006 -> LoadProblem.Kind.NOT_FOUND
                    -1001, -1004, -1005, -1009 -> LoadProblem.Kind.NO_CONNECTION
                    in -1206..-1200 -> LoadProblem.Kind.INSECURE
                    else -> LoadProblem.Kind.OTHER
                },
            )
        }

        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) = listener.onPageCrashed()

        override fun webView(webView: WKWebView, createWebViewWithConfiguration: WKWebViewConfiguration, forNavigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures): WKWebView? {
            val address = forNavigationAction.request.URL?.absoluteString.orEmpty()
            val page = pageAddress()
            val isTapped = forNavigationAction.navigationType == WKNavigationTypeLinkActivated
            if (ads == null || !ads.stopsPopups || allowsWindows || ads.allows(page, SiteAccess.POPUPS)) {
                forWindow = createWebViewWithConfiguration
                return try { listener.onWindow()?.view } finally { forWindow = null }
            }
            if (isTapped && address.startsWith("http") && !ads.stopsWindow(address, page)) listener.onNewTab(address) else stoppedWindow(ads)
            return null
        }

        override fun webViewDidClose(webView: WKWebView) = listener.onClosed()

        override fun webView(
            webView: WKWebView, requestMediaCapturePermissionForOrigin: WKSecurityOrigin, initiatedByFrame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: (WKPermissionDecision) -> Unit,
        ) {
            val wanted = when (type) {
                WKMediaCaptureType.WKMediaCaptureTypeCamera -> setOf(SiteAccess.CAMERA)
                WKMediaCaptureType.WKMediaCaptureTypeMicrophone -> setOf(SiteAccess.MICROPHONE)
                else -> setOf(SiteAccess.CAMERA, SiteAccess.MICROPHONE)
            }
            listener.onSiteAsks(
                SiteRequest(requestMediaCapturePermissionForOrigin.host.removePrefix("www."), wanted) {
                    decisionHandler(if (it.containsAll(wanted)) WKPermissionDecision.WKPermissionDecisionGrant else WKPermissionDecision.WKPermissionDecisionDeny)
                },
            )
        }

        override fun webView(webView: WKWebView, runJavaScriptAlertPanelWithMessage: String, initiatedByFrame: WKFrameInfo, completionHandler: () -> Unit) {
            val sheet = sheet(runJavaScriptAlertPanelWithMessage)
            sheet.addAction(UIAlertAction.actionWithTitle("OK", UIAlertActionStyleDefault) { completionHandler() })
            present(sheet)
        }

        override fun webView(webView: WKWebView, runJavaScriptConfirmPanelWithMessage: String, initiatedByFrame: WKFrameInfo, completionHandler: (Boolean) -> Unit) {
            val sheet = sheet(runJavaScriptConfirmPanelWithMessage)
            sheet.addAction(UIAlertAction.actionWithTitle(Texts.get(R.string.cancel), UIAlertActionStyleCancel) { completionHandler(false) })
            sheet.addAction(UIAlertAction.actionWithTitle("OK", UIAlertActionStyleDefault) { completionHandler(true) })
            present(sheet)
        }

        override fun webView(
            webView: WKWebView, runJavaScriptTextInputPanelWithPrompt: String, defaultText: String?, initiatedByFrame: WKFrameInfo, completionHandler: (String?) -> Unit,
        ) {
            val sheet = sheet(runJavaScriptTextInputPanelWithPrompt)
            sheet.addTextFieldWithConfigurationHandler { it?.text = defaultText }
            sheet.addAction(UIAlertAction.actionWithTitle(Texts.get(R.string.cancel), UIAlertActionStyleCancel) { completionHandler(null) })
            sheet.addAction(UIAlertAction.actionWithTitle("OK", UIAlertActionStyleDefault) { completionHandler((sheet.textFields?.firstOrNull() as? UITextField)?.text.orEmpty()) })
            present(sheet)
        }

        private fun sheet(text: String) = UIAlertController.alertControllerWithTitle(SiteStore.hostOf(pageAddress()), text, UIAlertControllerStyleAlert)
    }

    companion object {
        private const val START = "about:blank"

        /** The settings that the system wants a new window to have. */
        private var forWindow: WKWebViewConfiguration? = null

        /** The same as the pages see. */
        val userAgent by lazy {
            val version = platform.UIKit.UIDevice.currentDevice.systemVersion.replace('.', '_')
            "Mozilla/5.0 (iPhone; CPU iPhone OS $version like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1"
        }
        private val http by lazy { OkHttpClient.Builder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build() }
        private val READER by lazy { asset("reader.js") }
        private val ADS by lazy { asset("ads.js") }

        /** While taps translate, the page does not learn of them. The menu of the system for links and pictures is off: the app has its own. */
        private const val TAPS = """(() => {
  const stop = (event) => {
    if (!window.__llbTaps || (event.target.closest && event.target.closest('[data-llb-player]'))) return;
    event.preventDefault();
    event.stopImmediatePropagation();
  };
  for (const name of ['click', 'mousedown', 'mouseup', 'dblclick']) window.addEventListener(name, stop, true);
  const style = document.createElement('style');
  style.textContent = 'a,img{-webkit-touch-callout:none!important}';
  (document.head || document.documentElement).append(style);
})();"""

        /** The biggest picture for home screens and a small one. */
        private const val ICONS = """(() => {
  const size = (link) => parseInt((link.getAttribute('sizes') || '0').split('x')[0], 10) || 0;
  const pick = (query) => [...document.querySelectorAll(query)].sort((a, b) => size(b) - size(a))[0];
  const big = pick('link[rel^="apple-touch-icon"]'), small = pick('link[rel~="icon"]:not([type="image/svg+xml"])');
  return [big ? big.href : '', small ? small.href : ''];
})()"""
    }
}
