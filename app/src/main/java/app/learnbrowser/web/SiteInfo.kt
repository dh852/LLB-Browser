package app.learnbrowser.web

import android.content.Context
import android.net.http.SslCertificate
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import app.learnbrowser.data.SiteAccess
import java.net.URI
import java.security.MessageDigest
import java.util.Date

/** Who has confirmed that the site is what it says. */
data class SiteCertificate(
    val site: String, val owner: String?, val issuer: String, val from: Date?, val to: Date?, val fingerprint: String?,
)

internal fun SslCertificate.read(): SiteCertificate {
    val print = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        x509Certificate?.encoded?.let { MessageDigest.getInstance("SHA-256").digest(it) }
            ?.joinToString(":") { "%02X".format(it) }
    } else {
        null
    }
    return SiteCertificate(
        issuedTo.cName.orEmpty(), issuedTo.oName?.takeIf(String::isNotBlank),
        listOf(issuedBy.oName, issuedBy.cName).mapNotNull { it?.takeIf(String::isNotBlank) }.distinct().joinToString(", "),
        validNotBeforeDate, validNotAfterDate, print,
    )
}

/** A site wants to use something of the phone. It waits until [answer] is called; only the first answer counts. */
class SiteRequest(val host: String, val wanted: Set<SiteAccess>, private var onAnswer: ((Set<SiteAccess>) -> Unit)?) {
    fun answer(allowed: Set<SiteAccess>) {
        val send = onAnswer
        onAnswer = null
        send?.invoke(allowed)
    }
}

/** Cookies and other things that sites keep on the phone. */
object SiteData {
    fun cookieCount(cookies: CookieManager, url: String) =
        cookies.getCookie(url).orEmpty().split(';').count { it.isNotBlank() }

    /** Deletes what the site of [url] keeps. */
    fun forget(cookies: CookieManager, storage: WebStorage, url: String, onDone: () -> Unit) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            WebStorageCompat.deleteBrowsingDataForSite(storage, url, onDone)
            return
        }
        val uri = URI(url.substringBefore('?').substringBefore('#'))
        val names = cookies.getCookie(url).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
        // A cookie goes only when it is named together with the domain it was set for, which nobody tells.
        val domains = generateSequence(uri.host.orEmpty()) { it.substringAfter('.', "") }.takeWhile { '.' in it }.toList()
        for (name in names) {
            cookies.setCookie(url, "$name=; Max-Age=0; Path=/")
            for (domain in domains) cookies.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=$domain")
        }
        cookies.flush()
        storage.deleteOrigin("${uri.scheme}://${uri.authority}")
        onDone()
    }

    /** For all sites, except in private tabs. */
    fun clear(context: Context, cookies: Boolean, cache: Boolean) {
        if (cookies) {
            CookieManager.getInstance().run { removeAllCookies(null); flush() }
            WebStorage.getInstance().deleteAllData()
        }
        // All web views share the cache.
        if (cache) WebView(context).run { clearCache(true); destroy() }
    }
}
