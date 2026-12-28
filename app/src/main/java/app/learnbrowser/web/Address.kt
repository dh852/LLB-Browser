package app.learnbrowser.web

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
