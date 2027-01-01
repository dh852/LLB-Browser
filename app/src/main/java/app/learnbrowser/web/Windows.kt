package app.learnbrowser.web

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.net.URISyntaxException

/** Something that a page wanted and did not get. The reader may still allow it. */
sealed interface Stopped {
    class Window(val host: String) : Stopped
    class App(val link: AppLink) : Stopped
}

/** A link that leads out of the browser. [page] is what the site offers to those without the app. */
class AppLink private constructor(private val intent: Intent, val page: String?) {
    /** False when there is no app for it. */
    fun open(context: Context): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    companion object {
        /** Null for what a page must not open. */
        fun of(address: Uri): AppLink? {
            val scheme = address.scheme?.lowercase()
            if (scheme == null || scheme in INNER) return null
            if (scheme != "intent") return AppLink(outside(Intent(Intent.ACTION_VIEW, address)), null)
            val intent = try {
                Intent.parseUri(address.toString(), Intent.URI_INTENT_SCHEME)
            } catch (_: URISyntaxException) {
                return null
            }
            if (intent.data?.scheme?.lowercase() in INNER) return null
            val page = intent.getStringExtra("browser_fallback_url")?.takeIf(::isPage) ?: intent.dataString?.takeIf(::isPage)
            // The site chooses only what to open, not a part of some app, and passes on no rights to files.
            val safe = Intent(Intent.ACTION_VIEW, intent.data).setPackage(intent.`package`)
            return AppLink(outside(safe), page)
        }

        private fun isPage(url: String) = url.startsWith("https://") || url.startsWith("http://")

        private fun outside(intent: Intent) = intent.addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        private val INNER = setOf("javascript", "data", "file", "content", "about", "blob", "filesystem", "view-source", "android.resource")
    }
}

/**
 * Finds out where a window that a page opens after a tap leads. [onKnown] gets that address, or null if it does
 * not come soon, and the address of the link under the finger, if there is one.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class WindowProbe(parent: ReaderWebView, private val onKnown: (url: String?, link: String?) -> Unit) {
    private val timer = Handler(Looper.getMainLooper())
    private var isDone = false
    private var link: String? = null
    private var isLinkKnown = false
    private var url: String? = null

    val view = WebView(parent.context).apply {
        if (parent.isPrivate) Incognito.join(this)
        // The page may first open an empty window and send it somewhere afterwards.
        settings.javaScriptEnabled = true
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                came(request.url.toString())
                return true
            }
        }
    }

    init {
        // For a picture inside a link the hit test knows only the picture, so the link is asked for separately.
        val answer = Handler(Looper.getMainLooper()) { message ->
            link = message.data.getString("url")
            isLinkKnown = true
            decide()
            true
        }.obtainMessage()
        parent.requestFocusNodeHref(answer)
        timer.postDelayed({ isLinkKnown = true; finish() }, WAIT_MS)
    }

    private fun came(address: String) {
        if (address == "about:blank") return
        url = address
        decide()
    }

    private fun decide() {
        if (url != null && isLinkKnown) finish()
    }

    private fun finish() {
        if (isDone) return
        isDone = true
        timer.removeCallbacksAndMessages(null)
        onKnown(url, link)
        // Later, because the view may be in the middle of a call.
        timer.post { view.destroy() }
    }

    private companion object {
        const val WAIT_MS = 3_000L
    }
}
