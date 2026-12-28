package app.learnbrowser.web

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.view.ActionMode
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import app.learnbrowser.R
import app.learnbrowser.ai.PageContext
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/** A word or phrase on the page. [rect] is in fractions of the visible area. */
data class PageText(val text: String, val sentence: String, val rect: RectF)

data class PageState(val url: String, val canGoBack: Boolean, val canGoForward: Boolean)

/**
 * The page. The app asks it questions through reader.js; the page itself gets no way
 * to call the app, so a hostile site cannot spend the user's AI budget or read their words.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class ReaderWebView(context: Context, private val listener: Listener) : WebView(context) {
    interface Listener {
        /** A tap that is not on a link or button, in fractions of the visible area. */
        fun onTap(x: Float, y: Float)
        fun onMoved()
        fun onExplainSelection()
        fun onPageChanged(page: PageState)
        fun onProgress(percent: Int)

        /** The page's process died, for example for lack of memory. This view is no longer usable. */
        fun onPageCrashed()
    }

    private val readerScript = context.assets.open("reader.js").bufferedReader().use { it.readText() }

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (width > 0 && height > 0) listener.onTap(e.x / width, e.y / height)
                return false
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                listener.onMoved()
                return false
            }
        },
    )

    init {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
        }
        webViewClient = Client()
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = listener.onProgress(newProgress)
        }
    }

    private fun notifyChanged() =
        listener.onPageChanged(PageState(url.orEmpty(), canGoBack(), canGoForward()))

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestures.onTouchEvent(event)
        return super.onTouchEvent(event)
    }

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(WithExplain(callback), type)

    suspend fun wordAt(x: Float, y: Float, languageCode: String): PageText? =
        ask("wordAt($x, $y, ${JSONObject.quote(languageCode)})")?.toPageText()

    suspend fun selectedText(): PageText? = ask("selection()")?.toPageText()

    /** Text read so far, latest part first to keep when it is longer than [maxChars]. */
    suspend fun seenText(maxChars: Int): PageContext = ask("seenText($maxChars)").toContext()

    /** Text read so far, around the last tapped or selected text. */
    suspend fun seenAround(maxChars: Int): PageContext = ask("seenAround($maxChars)").toContext()

    fun clearHighlight() = evaluateJavascript("window.__reader && __reader.clear()", null)

    private suspend fun ask(call: String): JSONObject? = suspendCancellableCoroutine { continuation ->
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
            if (scheme == "http" || scheme == "https") return false
            // Only harmless schemes leave the browser, and only after a tap.
            if (request.hasGesture() && scheme in EXTERNAL_SCHEMES) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                } catch (_: ActivityNotFoundException) {
                }
            }
            return true
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Without this the system closes the whole app.
            listener.onPageCrashed()
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = notifyChanged()

        override fun onPageCommitVisible(view: WebView, url: String) = evaluateJavascript(readerScript, null)

        override fun onPageFinished(view: WebView, url: String) {
            evaluateJavascript(readerScript, null)
            notifyChanged()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = notifyChanged()
    }

    /** The system selection menu with "Explain" added as its first item. */
    private inner class WithExplain(private val original: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu) = original.onCreateActionMode(mode, menu)

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val changed = original.onPrepareActionMode(mode, menu)
            if (menu.findItem(R.id.action_explain) != null) return changed
            menu.add(Menu.NONE, R.id.action_explain, 0, R.string.explain)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            return true
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != R.id.action_explain) return original.onActionItemClicked(mode, item)
            // The listener reads the selection first, then the menu may close.
            listener.onExplainSelection()
            postDelayed({ mode.finish() }, 300)
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = original.onDestroyActionMode(mode)

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (original is ActionMode.Callback2) {
                original.onGetContentRect(mode, view, outRect)
            } else {
                super.onGetContentRect(mode, view, outRect)
            }
        }
    }

    private companion object {
        val EXTERNAL_SCHEMES = setOf("mailto", "tel", "sms", "market")
    }
}
