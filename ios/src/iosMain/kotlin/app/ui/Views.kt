package app.learnbrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import android.content.Intent
import app.learnbrowser.PlayerModel
import app.learnbrowser.R
import app.learnbrowser.Shell
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.files.Entry
import app.learnbrowser.web.PagePlayer
import app.learnbrowser.web.PageView
import app.learnbrowser.web.SiteRequest
import java.io.File
import kotlinx.cinterop.readValue
import org.json.JSONObject
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSBundle
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.WebKit.WKAudiovisualMediaTypeNone
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject

/** A view of the system among the screens. The same view may move from one place to another. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ViewHost(view: UIView, modifier: Modifier = Modifier.fillMaxSize()) = UIKitView(
    factory = {
        UIView(CGRectMake(0.0, 0.0, 100.0, 100.0)).apply {
            view.setFrame(bounds)
            view.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
            addSubview(view)
        }
    },
    modifier = modifier,
    properties = UIKitInteropProperties(interactionMode = UIKitInteropInteractionMode.NonCooperative, isNativeAccessibilityEnabled = true),
)

/** The clock and the other signs at the top stay readable over a private tab, which is dark also on a light phone. */
@Composable
internal fun StatusBarInk(isPrivate: Boolean) {
    val isDark = isPrivate || isSystemInDarkTheme()
    SideEffect { Shell.show(isDark = isDark) }
}

/** Without the bars of the system, and the screen does not go dark. */
@Composable
internal fun WholeScreen(player: PlayerModel, content: @Composable () -> Unit) {
    DisposableEffect(Unit) {
        Shell.show(isWhole = true)
        UIApplication.sharedApplication.idleTimerDisabled = true
        onDispose {
            Shell.show(isWhole = false)
            UIApplication.sharedApplication.idleTimerDisabled = false
            player.isTurned = false
            Shell.host.turn(false)
        }
    }
    LaunchedEffect(player.isTurned) { Shell.host.turn(player.isTurned) }
    Box(Modifier.fillMaxSize().background(Color.Black)) { content() }
}

private fun quoted(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

/** A file of the app needs no server: the system gives it to the page part by part itself. */
@Composable
internal fun LocalMedia(entry: Entry, player: PlayerModel, onBroken: () -> Unit) {
    val file = entry.address?.path ?: return
    val web = remember {
        val configuration = WKWebViewConfiguration()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone
        PagePlayer.join(configuration, { message, isMain, reply ->
            if (message.optString("type") == "broken") onBroken() else player.hear(message, isMain, isLocal = true, reply)
        }) {}
        val name = quoted(entry.name)
        val address = quoted(NSURL.fileURLWithPath(file).absoluteString.orEmpty())
        val page = File(Shell.application.cacheDir, "player.html")
        page.writeText(
            """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><title>$name</title>
<style>body{margin:0;background:#000;color:#ddd;font:20px sans-serif}p{position:fixed;inset:30% 24px auto;text-align:center;overflow-wrap:anywhere}video{position:fixed;inset:0;width:100%;height:100%}</style>
${if (entry.isSound) "<p>$name</p><audio src=\"$address\" autoplay controls></audio>" else "<video src=\"$address\" autoplay playsinline controls></video>"}""",
        )
        WKWebView(CGRectMake(0.0, 0.0, 390.0, 700.0), configuration).apply {
            opaque = false
            backgroundColor = UIColor.blackColor
            scrollView.scrollEnabled = false
            loadFileURL(NSURL.fileURLWithPath(page.path), allowingReadAccessToURL = NSURL.fileURLWithPath(NSHomeDirectory()))
        }
    }
    DisposableEffect(web) {
        onDispose {
            web.stopLoading()
            web.configuration.userContentController.removeScriptMessageHandlerForName(PagePlayer.NAME)
            web.loadHTMLString("", null)
        }
    }
    ViewHost(web)
}

/** How to connect the computer: a page that comes with the app, so it opens without the internet. */
@Composable
fun GuideScreen(onBack: () -> Unit) = SubScreen(stringResource(R.string.guide), onBack) {
    val isDark = isSystemInDarkTheme()
    val language = stringResource(R.string.guide_language)
    val links = remember { GuideLinks() }
    val web = remember(isDark, language) {
        val configuration = WKWebViewConfiguration()
        if (isDark) configuration.userContentController.addUserScript(
            WKUserScript("document.documentElement.classList.add('dark')", WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, forMainFrameOnly = true),
        )
        WKWebView(CGRectMake(0.0, 0.0, 390.0, 700.0), configuration).apply {
            opaque = false
            backgroundColor = UIColor.clearColor
            navigationDelegate = links
            val folder = NSBundle.mainBundle.resourcePath + "/assets/guide"
            loadFileURL(NSURL.fileURLWithPath("$folder/$language.html"), allowingReadAccessToURL = NSURL.fileURLWithPath(folder))
        }
    }
    androidx.compose.runtime.key(web) { ViewHost(web) }
}

private class GuideLinks : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
        val link = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
        // Links inside the page work by themselves. The only other one sends an address to the computer.
        if (link.startsWith("share:")) Shell.application.startActivity(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, link.removePrefix("share:")))
        decisionHandler(if (link.startsWith("file:")) WKNavigationActionPolicy.WKNavigationActionPolicyAllow else WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
    }
}

/** First the reader decides about the site; then, once, the phone asks about the app by itself. */
@Composable
internal fun SiteRequestDialog(request: SiteRequest, isPrivate: Boolean, onAnswer: (allowed: Set<SiteAccess>, remember: Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { onAnswer(emptySet(), false) },
    title = { Text(stringResource(R.string.ask_title, request.host)) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (access in request.wanted) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(access.icon), null, tint = MaterialTheme.colorScheme.primary)
                Text(access.title())
            }
        }
    },
    confirmButton = { TextButton({ onAnswer(request.wanted, !isPrivate) }) { Text(stringResource(R.string.allow)) } },
    dismissButton = { TextButton({ onAnswer(emptySet(), !isPrivate) }) { Text(stringResource(R.string.deny)) } },
)

/** The app is left for another one, or is back. */
@Composable
internal fun OnLeaving(onHidden: () -> Unit, onShown: () -> Unit) = DisposableEffect(Unit) {
    val news = platform.Foundation.NSNotificationCenter.defaultCenter
    val all = listOf(platform.UIKit.UIApplicationDidEnterBackgroundNotification to onHidden, platform.UIKit.UIApplicationWillEnterForegroundNotification to onShown)
        .map { (name, action) -> news.addObserverForName(name, null, platform.Foundation.NSOperationQueue.mainQueue) { action() } }
    onShown()
    onDispose { all.forEach(news::removeObserver) }
}
