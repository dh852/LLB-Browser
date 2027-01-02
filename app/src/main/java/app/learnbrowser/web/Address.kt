package app.learnbrowser.web

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Turns what was typed in the address bar into a URL: an address opens, other text is searched. */
fun addressToUrl(input: String): String? {
    val text = input.trim()
    if (text.isEmpty()) return null
    if (Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(text)) return text
    val looksLikeAddress = Regex("^([\\p{L}\\p{N}-]+\\.)+[\\p{L}][\\p{L}\\p{N}-]+(:\\d+)?([/?#]\\S*)?$").matches(text)
    if (looksLikeAddress) return "https://$text"
    return "https://www.google.com/search?q=" + URLEncoder.encode(text, "UTF-8")
}

/** What another app has shared: the link in the text, or a search for the text. Apps often write words before the link. */
fun sharedToUrl(text: String): String? {
    val link = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(text)?.value?.trimEnd('.', ',', ';', ':', '!', '»', '"', '\'', '”', '>')
    // A bracket belongs to the link only together with its pair.
    if (link != null) return if (link.endsWith(')') && '(' !in link) link.dropLast(1) else link
    return addressToUrl(text.trim().take(300))
}

/**
 * The same address with "www.", or null if it makes no sense to try it. Some sites answer
 * only there. Subdomains, IP addresses and local names are left alone.
 */
fun withWww(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    if (!Regex("[^.]+\\.[^.]*[^.\\d][^.]*").matches(host)) return null
    return url.replaceFirst(host, "www.$host")
}

/**
 * Most sites choose the version for phones themselves. The ones listed here keep it at
 * a separate address and show the desktop version to phones as well.
 */
private val MOBILE_HOSTS = mapOf(
    "fanfiction.net" to "m.fanfiction.net",
    "www.fanfiction.net" to "m.fanfiction.net",
)

fun mobileVersion(url: String): String {
    val host = runCatching { URI(url).host }.getOrNull() ?: return url
    val mobile = MOBILE_HOSTS[host.lowercase()] ?: return url
    return url.replaceFirst(host, mobile)
}

/** Whether both addresses belong to the same site that has a separate mobile version. */
fun sameSite(first: String?, second: String): Boolean {
    fun mobileHost(url: String?) = url?.let { runCatching { URI(mobileVersion(it)).host }.getOrNull() }
    return mobileHost(first).let { it != null && it == mobileHost(second) }
}

/**
 * The site and the rest of an address, the way people read it: without the protocol and "www.",
 * with letters instead of percent codes.
 */
fun displayAddress(url: String): Pair<String, String> {
    val text = url.replaceFirst(Regex("^https?://(www\\.)?", RegexOption.IGNORE_CASE), "")
    val end = text.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) text.length else it }
    val rest = text.substring(end)
    val readable = runCatching { URLDecoder.decode(rest.replace("+", "%2B"), "UTF-8") }.getOrDefault(rest)
    // Broken codes and invisible characters stay as they are.
    val safe = readable.none { it == '\uFFFD' || it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }
    return text.substring(0, end) to (if (safe) readable else rest).let { if (it == "/") "" else it }
}
