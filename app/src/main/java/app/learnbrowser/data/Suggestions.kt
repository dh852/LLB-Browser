package app.learnbrowser.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import app.learnbrowser.ai.await
import app.learnbrowser.web.addressToUrl
import app.learnbrowser.web.displayAddress
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A line under the address field. [text] goes into the field, [url] opens. */
data class Suggestion(val text: String, val url: String, val isSite: Boolean, val title: String? = null)

/** What the reader may be about to type: sites that were open before, and what others search for. */
class Suggestions(
    private val settings: Settings,
    private val sites: Sites,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val address: String = "https://www.google.com/complete/search",
) {
    var shown by mutableStateOf(emptyList<Suggestion>())
        private set
    var isOn by mutableStateOf(settings.suggestsSearches)
        private set

    /** The last answer of the search engine. */
    private var found = emptyList<Suggestion>()

    fun turn(on: Boolean) {
        isOn = on
        settings.suggestsSearches = on
    }

    /** Is cancelled when the text changes. Nothing from private tabs goes to the search engine. */
    suspend fun typed(input: String, isPrivate: Boolean) {
        val text = input.trim()
        val isAsking = isOn && !isPrivate && text.length <= MAX_LENGTH && !isAddress(text)
        // The older answer stays until the new one comes, so that the lines do not blink.
        found = if (isAsking && text.isNotEmpty()) found.filter { it.text.startsWith(text, ignoreCase = true) } else emptyList()
        if (text.isEmpty()) {
            shown = emptyList()
            return
        }
        val near = sites.near(text)
        shown = together(text, near)
        if (!isAsking) return
        delay(PAUSE_MS)
        found = ask(text) ?: return
        shown = together(text, near)
    }

    /** The site whose name goes on after [text]. The lines may still belong to the letters before. */
    fun complete(text: String): Suggestion? =
        if (text.isBlank()) null else shown.firstOrNull { it.isSite && it.title == null && it.text.length > text.length && it.text.startsWith(text, ignoreCase = true) }

    private fun together(text: String, near: List<Suggestion>): List<Suggestion> {
        val typed = Suggestion(text, addressToUrl(text)!!, isSite = isAddress(text))
        val places = near + found.filter { it.isSite }
        val all = if (typed.isSite) listOf(typed) + places else places.take(2) + typed
        return (all + found.filter { !it.isSite }).distinctBy { it.isSite to it.text.lowercase() }.take(MAX_SHOWN)
    }

    private fun isAddress(text: String) = "://" in text || text.isNotEmpty() && !addressToUrl(text)!!.startsWith(SEARCH)

    private suspend fun ask(text: String): List<Suggestion>? = try {
        val url = address.toHttpUrl().newBuilder()
            .addQueryParameter("client", "chrome").addQueryParameter("ie", "utf-8").addQueryParameter("oe", "utf-8")
            .addQueryParameter("hl", Locale.getDefault().language).addQueryParameter("q", text).build()
        client.newCall(Request.Builder().url(url).build()).await().use { answer ->
            if (answer.isSuccessful) withContext(io) { read(answer.body.string()) } else null
        }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    /** ["what was typed", ["suggestion", …], […], […], {"google:suggesttype": ["QUERY", …]}] */
    private fun read(answer: String): List<Suggestion> {
        val all = JSONArray(answer)
        val texts = all.getJSONArray(1)
        val kinds = all.optJSONObject(4)?.optJSONArray("google:suggesttype")
        return (0 until texts.length()).mapNotNull { i ->
            val text = texts.getString(i).trim()
            when (kinds?.optString(i).orEmpty()) {
                "NAVIGATION" -> text.takeIf { it.startsWith("http") }?.let { siteAt(it) }
                "", "QUERY" -> text.takeIf { it.isNotEmpty() }?.let { Suggestion(it, SEARCH + URLEncoder.encode(it, "UTF-8"), isSite = false) }
                else -> null
            }
        }
    }

    companion object {
        private const val SEARCH = "https://www.google.com/search?q="
        private const val PAUSE_MS = 150L
        private const val MAX_SHOWN = 8
        private const val MAX_LENGTH = 100
        private val client by lazy { OkHttpClient.Builder().callTimeout(4, TimeUnit.SECONDS).build() }

        internal fun siteAt(url: String, title: String? = null) = displayAddress(url).let { (host, rest) -> Suggestion(host + rest, url, isSite = true, title) }

        /** First the sites whose name begins with [text], then one page with these words. */
        internal fun near(text: String, places: List<Pair<String, String>>): List<Suggestion> {
            val start = text.lowercase()
            fun nameOf(url: String) = SiteStore.hostOf(url).removePrefix("m.")
            val site = places.map { it.first }.firstOrNull { nameOf(it).startsWith(start) }
                ?.let { Suggestion(nameOf(it), it.substringBefore("://") + "://" + it.toUri().authority + "/", isSite = true) }
            val words = start.split(' ').filter { it.isNotEmpty() }
            // One letter fits almost any page.
            val page = if (start.length < 2) null else places.firstOrNull { (url, title) ->
                val where = "$title ${displayAddress(url).run { first + second }}".lowercase()
                words.all { it in where } && url.trimEnd('/') != site?.url?.trimEnd('/') && !url.startsWith(SEARCH)
            }
            return listOfNotNull(site, page?.let { (url, title) -> siteAt(url, title.ifBlank { null }) })
        }
    }
}
