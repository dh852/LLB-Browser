package app.learnbrowser.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import app.learnbrowser.R
import app.learnbrowser.shareChooser

private const val GUIDE = "file:///android_asset/guide/"

/** How to connect the computer: a page that comes with the app, so it opens without the internet. */
@Composable
fun GuideScreen(onBack: () -> Unit) = SubScreen(stringResource(R.string.guide), onBack) {
    val dark = isSystemInDarkTheme()
    val language = stringResource(R.string.guide_language)
    AndroidView({ guide(it, language, dark) }, Modifier.fillMaxSize(), onRelease = WebView::destroy)
}

@SuppressLint("ViewConstructor")
private fun guide(context: Context, language: String, dark: Boolean) = WebView(context).apply {
    setBackgroundColor(if (dark) 0xFF141218.toInt() else 0xFFFEF7FF.toInt())
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val link = request.url.toString()
            // Links inside the page work by themselves. The only other one sends an address to the computer.
            if (link.startsWith("share:")) share(context, link.removePrefix("share:"))
            return !link.startsWith(GUIDE)
        }
    }
    loadDataWithBaseURL("$GUIDE$language.html", guideText(context, language, dark), "text/html", "utf-8", null)
}

internal fun guideText(context: Context, language: String, dark: Boolean): String {
    val text = context.assets.open("guide/$language.html").bufferedReader().use { it.readText() }
    return if (dark) text.replaceFirst("<html ", "<html class=\"dark\" ") else text
}

private fun share(context: Context, link: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
    try {
        context.startActivity(shareChooser(context, send))
    } catch (_: ActivityNotFoundException) {
        // Nothing to send with. The address is also written on the page.
    }
}
