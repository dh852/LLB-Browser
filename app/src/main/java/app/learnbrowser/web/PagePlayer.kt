package app.learnbrowser.web

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONException
import org.json.JSONObject

/**
 * Puts player.js into every page and frame of a [WebView]. The script takes the way to the app away before
 * the scripts of the page start, so the page itself still cannot call the app.
 */
object PagePlayer {
    fun interface Ear {
        fun hear(message: JSONObject, isMain: Boolean, reply: (JSONObject) -> Unit)
    }

    /** Older versions of the system's WebView do not have what the player needs. */
    val isSupported: Boolean by lazy {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        }.getOrDefault(false)
    }

    @SuppressLint("RequiresFeature") // Checked in [isSupported].
    fun join(web: WebView, ear: Ear) {
        if (!isSupported) return
        val everywhere = setOf("*")
        WebViewCompat.addWebMessageListener(web, "__llbPort", everywhere) { _: WebView, message: WebMessageCompat, _: Uri, isMain: Boolean, reply: JavaScriptReplyProxy ->
            val text = message.data ?: return@addWebMessageListener
            val asked = try {
                JSONObject(text)
            } catch (_: JSONException) {
                return@addWebMessageListener
            }
            // The page may be gone by the time of the answer.
            ear.hear(asked, isMain) { answer -> runCatching { reply.postMessage(answer.toString()) } }
        }
        WebViewCompat.addDocumentStartJavaScript(web, web.context.assets.open("player.js").bufferedReader().use { it.readText() }, everywhere)
    }
}
