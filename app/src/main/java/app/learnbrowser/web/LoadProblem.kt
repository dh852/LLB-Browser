package app.learnbrowser.web

import android.webkit.WebViewClient

/** Why the page at [url] is not on the screen. */
data class LoadProblem(val url: String, val kind: Kind) {
    enum class Kind {
        /** Still loading, but the site has sent nothing for a long time. */
        SLOW,
        NOT_FOUND,
        NO_CONNECTION,
        INSECURE,
        OTHER,
    }
}

/** [code] is one of the ERROR_ constants of [WebViewClient]. */
fun problemKind(code: Int): LoadProblem.Kind = when (code) {
    WebViewClient.ERROR_HOST_LOOKUP -> LoadProblem.Kind.NOT_FOUND
    WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO -> LoadProblem.Kind.NO_CONNECTION
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> LoadProblem.Kind.INSECURE
    else -> LoadProblem.Kind.OTHER
}
