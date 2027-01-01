package app.learnbrowser.web

import android.content.Context
import android.net.Uri
import platform.Foundation.NSURL
import platform.UIKit.UIApplication

/** A link that leads out of the browser. [page] is what the site offers to those without the app. */
class AppLink private constructor(private val address: String, val page: String?) {
    /** False when there is no app for it. */
    fun open(@Suppress("UNUSED_PARAMETER") context: Context): Boolean {
        val url = NSURL.URLWithString(address) ?: return false
        // The system does not tell beforehand whether some app takes the address, so it is simply tried.
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
        return true
    }

    companion object {
        /** Null for what a page must not open. */
        fun of(address: Uri): AppLink? {
            val text = address.toString()
            val scheme = address.scheme?.lowercase()
            if (scheme == null || scheme in INNER) return null
            if (scheme != "intent") return AppLink(text, null)
            // Made for Android only; the page inside of it works everywhere.
            val page = Regex("S\\.browser_fallback_url=([^;]+)").find(text)?.let { Uri.decode(it.groupValues[1]) }?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            return AppLink(page ?: return null, page)
        }

        private val INNER = setOf("javascript", "data", "file", "content", "about", "blob", "filesystem", "view-source", "android.resource", BOOK_SCHEME)
    }
}
