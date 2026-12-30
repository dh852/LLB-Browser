package app.learnbrowser.web

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Private tabs keep their cookies and the data of sites in a profile of their own. It is emptied when the
 * last of them is closed; the system deletes a profile only after a restart, so the rest goes then.
 */
object Incognito {
    private const val PREFIX = "private-"

    /** The profile of the private tabs that are open now. */
    private var profile: String? = null

    /** An old version of the system's web view cannot keep the tabs apart. */
    val isSupported: Boolean by lazy {
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)
    }

    /** Has to come before anything else is done with [web]. */
    internal fun join(web: WebView) {
        val name = profile ?: (PREFIX + System.currentTimeMillis()).also { profile = it }
        WebViewCompat.setProfile(web, name)
    }

    fun cookies(web: ReaderWebView): CookieManager =
        if (web.isPrivate) WebViewCompat.getProfile(web).cookieManager else CookieManager.getInstance()

    fun storage(web: ReaderWebView): WebStorage =
        if (web.isPrivate) WebViewCompat.getProfile(web).webStorage else WebStorage.getInstance()

    /** The last private tab was closed. */
    fun end() {
        val name = profile ?: return
        profile = null
        // After the closed pages are gone, so that they do not write anything more.
        Handler(Looper.getMainLooper()).post {
            ProfileStore.getInstance().getProfile(name)?.run {
                cookieManager.removeAllCookies(null)
                webStorage.deleteAllData()
                geolocationPermissions.clearAll()
            }
        }
    }

    /** Deletes what the last run of the app has left. */
    fun cleanUp() {
        if (!isSupported) return
        val store = ProfileStore.getInstance()
        for (name in store.allProfileNames) {
            if (!name.startsWith(PREFIX) || name == profile) continue
            try {
                store.deleteProfile(name)
            } catch (e: IllegalStateException) {
                Log.w("Incognito", e)
            }
        }
    }
}
