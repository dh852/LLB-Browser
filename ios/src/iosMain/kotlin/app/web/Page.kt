package app.learnbrowser.web

import android.net.Uri
import app.learnbrowser.R
import app.learnbrowser.Texts
import app.learnbrowser.books.BookPages
import java.io.File
import kotlin.random.Random
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.cValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.UIKit.UIAction
import platform.UIKit.UIMenu
import platform.UIKit.UIMenuBuilderProtocol
import platform.UIKit.UIMenuOptionsDisplayInline
import platform.UIKit.UIMenuStandardEdit
import platform.WebKit.WKContentWorld
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKURLSchemeHandlerProtocol
import platform.WebKit.WKURLSchemeTaskProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import shim.toNSData

internal fun asset(name: String) = File(NSBundle.mainBundle.resourcePath + "/assets/" + name).readText()

/** The system's view with "Explain" in the menu of a selection. */
class PageView @OverrideInit constructor(frame: CValue<CGRect>, configuration: WKWebViewConfiguration) : WKWebView(frame, configuration) {
    var onExplain: (() -> Unit)? = null

    override fun buildMenuWithBuilder(builder: UIMenuBuilderProtocol) {
        super.buildMenuWithBuilder(builder)
        val explain = onExplain ?: return
        val action = UIAction.actionWithTitle(Texts.get(R.string.explain), image = null, identifier = null) { explain() }
        builder.insertSiblingMenu(
            UIMenu.menuWithTitle("", image = null, identifier = null, options = UIMenuOptionsDisplayInline, children = listOf(action)), beforeMenuForIdentifier = UIMenuStandardEdit,
        )
    }
}

/**
 * Private tabs keep their cookies and the data of sites apart, in memory only. All is forgotten when the
 * last of them is closed.
 */
object Incognito {
    private var store: WKWebsiteDataStore? = null
    val isSupported = true
    internal fun join(configuration: WKWebViewConfiguration) {
        configuration.websiteDataStore = store ?: WKWebsiteDataStore.nonPersistentDataStore().also { store = it }
    }

    fun end() {
        store = null
    }

    fun cleanUp() = Unit
}

/** Cookies and other things that sites keep on the phone. */
object SiteData {
    /** For all sites, except in private tabs. */
    fun clear(@Suppress("UNUSED_PARAMETER") context: android.content.Context, cookies: Boolean, cache: Boolean) {
        val caches = setOf("WKWebsiteDataTypeDiskCache", "WKWebsiteDataTypeMemoryCache", "WKWebsiteDataTypeFetchCache", "WKWebsiteDataTypeOfflineWebApplicationCache")
        val kinds = WKWebsiteDataStore.allWebsiteDataTypes().filter { if (it in caches) cache else cookies }.toSet()
        if (kinds.isNotEmpty()) WKWebsiteDataStore.defaultDataStore().removeDataOfTypes(kinds, NSDate.dateWithTimeIntervalSince1970(0.0)) {}
    }

    /** Deletes what the site of [url] keeps. */
    fun forget(store: WKWebsiteDataStore, url: String, onDone: () -> Unit) {
        val host = Uri.parse(url).host.orEmpty()
        val kinds = WKWebsiteDataStore.allWebsiteDataTypes()
        store.fetchDataRecordsOfTypes(kinds) { records ->
            val own = records.orEmpty().filterIsInstance<platform.WebKit.WKWebsiteDataRecord>().filter { host == it.displayName || host.endsWith("." + it.displayName) }
            store.removeDataOfTypes(kinds, own, onDone)
        }
    }
}

/**
 * Puts player.js into every page and frame. The script shares a secret with the app, which the page
 * itself does not know, so the page cannot call the app.
 */
object PagePlayer {
    fun interface Ear {
        fun hear(message: JSONObject, isMain: Boolean, reply: (JSONObject) -> Unit)
    }

    val isSupported = true
    internal const val NAME = "llb"

    /** On an iPhone a page cannot take the whole screen itself, so the app gives it. */
    internal class Way(private val ear: Ear, private val onFull: (Boolean) -> Unit) : NSObject(), WKScriptMessageHandlerProtocol {
        val secret = "llb" + List(4) { Random.nextInt().toUInt().toString(36) }.joinToString("")
        val script = BRIDGE.replace("SECRET", secret) + asset("player.js")
            .replace("document.documentElement.requestFullscreen(", "llbFull.request(").replace("document.exitFullscreen()", "llbFull.exit()")
            .replace("document.fullscreenEnabled", "llbFull.isPossible").replace("document.fullscreenElement", "llbFull.element") + "\n})();"

        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
            val body = didReceiveScriptMessage.body as? Map<*, *> ?: return
            if (body["k"] != secret) return
            val message = try {
                JSONObject(body["t"] as? String ?: return)
            } catch (_: JSONException) {
                return
            }
            val frame = didReceiveScriptMessage.frameInfo
            val web = didReceiveScriptMessage.webView ?: return
            if (message.optString("type") == "llb-full") {
                if (frame.mainFrame) onFull(message.optBoolean("on"))
                return
            }
            ear.hear(message, frame.mainFrame) { answer -> tell(web, frame, answer.toString()) }
        }

        fun tell(web: WKWebView, frame: WKFrameInfo?, text: String) =
            web.evaluateJavaScript("dispatchEvent(new CustomEvent('$secret', { detail: ${JSONObject.quote(text)} }))", frame, WKContentWorld.pageWorld) { _, _ -> }
    }

    internal fun join(configuration: WKWebViewConfiguration, ear: Ear, onFull: (Boolean) -> Unit): Way {
        val way = Way(ear, onFull)
        configuration.userContentController.run {
            addScriptMessageHandler(way, NAME)
            addUserScript(WKUserScript(way.script, WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, forMainFrameOnly = false))
        }
        return way
    }

    private val BRIDGE = """(() => {
  const llbFull = (() => {
    const handler = window.webkit && webkit.messageHandlers && webkit.messageHandlers.$NAME;
    if (!handler) return {};
    const send = (text) => handler.postMessage({ k: 'SECRET', t: text });
    const port = { onmessage: null, postMessage: send };
    const full = {
      isPossible: window === window.top, element: null,
      request() { send('{"type":"llb-full","on":true}'); return Promise.resolve(); },
      exit() { send('{"type":"llb-full","on":false}'); return Promise.resolve(); },
    };
    const listen = window.addEventListener.bind(window);
    listen('SECRET', (event) => {
      event.stopImmediatePropagation();
      if (event.detail === 'full' || event.detail === 'small') {
        full.element = event.detail === 'full' ? document.documentElement : null;
        document.dispatchEvent(new Event('fullscreenchange'));
      } else if (port.onmessage) port.onmessage({ data: event.detail });
    }, true);
    window.__llbPort = port;
    return full;
  })();
"""
}

/** Gives the pages of books to the browser: for it they are a site with an address of its own kind. */
internal class BookShelf(private val books: BookPages) : NSObject(), WKURLSchemeHandlerProtocol {
    private val scope = CoroutineScope(Dispatchers.Main)
    private val stopped = HashSet<Int>()
    private val going = HashSet<Int>()

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, startURLSchemeTask: WKURLSchemeTaskProtocol) {
        val address = startURLSchemeTask.request.URL ?: return
        val number = startURLSchemeTask.hashCode()
        going += number
        android.util.Log.i("Book", "asked")
        scope.launch {
            val answer = withContext(Dispatchers.IO) { books.respond(Uri.parse(address.absoluteString.orEmpty())) }
            // The system does not forgive an answer to what it does not wait for any more.
            going -= number
            android.util.Log.i("Book", "answered ${answer.status}")
            if (stopped.remove(number)) return@launch
            val head = answer.headers + mapOf(
                "Content-Type" to answer.type + if (answer.encoding != null) "; charset=${answer.encoding}" else "", "Content-Length" to answer.data.size.toString(),
            )
            startURLSchemeTask.didReceiveResponse(NSHTTPURLResponse(address, answer.status.toLong(), "HTTP/1.1", head.mapKeys { it.key as Any? }))
            startURLSchemeTask.didReceiveData(answer.data.toNSData())
            startURLSchemeTask.didFinish()
        }
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, stopURLSchemeTask: WKURLSchemeTaskProtocol) {
        val number = stopURLSchemeTask.hashCode()
        if (number in going) stopped += number
    }
}

internal const val BOOK_SCHEME = "llb-book"
