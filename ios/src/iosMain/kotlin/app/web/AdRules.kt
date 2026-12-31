package app.learnbrowser.web

import android.util.Log
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import platform.WebKit.WKContentRuleList
import platform.WebKit.WKContentRuleListStore
import platform.WebKit.WKUserContentController

/**
 * An iPhone does not ask the app about every file of a page. It takes the rules beforehand and stops the
 * files itself, so the lists are rewritten for it. Rules that it cannot express are left out.
 */
internal object AdRules {
    private var lists = emptyList<WKContentRuleList>()
    private var name = ""

    /** [files] with a word that changes together with their content. */
    suspend fun build(files: List<File>, version: String) {
        if (version == name) return
        val store = WKContentRuleListStore.defaultStore() ?: return
        val parts = withContext(Dispatchers.IO) { if (files.isEmpty()) 0 else null } ?: PARTS
        if (parts == 0) {
            lists = emptyList()
            name = version
            return
        }
        var found = (0 until PARTS).mapNotNull { find(store, "$version-$it") }
        if (found.isEmpty()) {
            val texts = withContext(Dispatchers.IO) { rewrite(files) }
            found = texts.mapIndexedNotNull { i, text -> make(store, "$version-$i", text) }
            // What the older lists were turned into is of no use any more.
            store.getAvailableContentRuleListIdentifiers { all ->
                all.orEmpty().map { it.toString() }.filter { !it.startsWith(version) }.forEach { store.removeContentRuleListForIdentifier(it) {} }
            }
        }
        lists = found
        name = version
    }

    fun applyTo(page: WKUserContentController, isOn: Boolean) {
        page.removeAllContentRuleLists()
        if (isOn) lists.forEach(page::addContentRuleList)
    }

    private suspend fun find(store: WKContentRuleListStore, id: String) = suspendCancellableCoroutine<WKContentRuleList?> { next ->
        store.lookUpContentRuleListForIdentifier(id) { list, _ -> next.resume(list) }
    }

    private suspend fun make(store: WKContentRuleListStore, id: String, text: String) = suspendCancellableCoroutine<WKContentRuleList?> { next ->
        store.compileContentRuleListForIdentifier(id, text) { list, problem ->
            if (problem != null) Log.w("AdRules", problem.localizedDescription)
            next.resume(list)
        }
    }

    private const val PARTS = 4
    private const val IN_PART = 40_000

    internal fun rewrite(files: List<File>): List<String> {
        val stops = LinkedHashSet<String>()
        val allows = LinkedHashSet<String>()
        for (file in files) file.useLines { lines ->
            for (line in lines) ruleOf(line.trim())?.let { (rule, isAllowed) -> if (isAllowed) allows += rule else stops += rule }
        }
        // An exception works only inside of its own part, so each part has all of them.
        val kept = allows.take(8_000)
        return stops.take(PARTS * IN_PART).chunked(IN_PART).map { part -> (part + kept).joinToString(",", "[", "]") }
    }

    private val KINDS = mapOf(
        "script" to "script", "image" to "image", "stylesheet" to "style-sheet", "font" to "font", "media" to "media", "xmlhttprequest" to "raw",
        "xhr" to "raw", "websocket" to "raw", "ping" to "raw", "other" to "raw", "subdocument" to "document",
    )
    private const val EVERYTHING = "[\"script\",\"image\",\"style-sheet\",\"font\",\"media\",\"raw\",\"svg-document\"]"
    private const val WITH_FRAMES = "[\"script\",\"image\",\"style-sheet\",\"font\",\"media\",\"raw\",\"svg-document\",\"document\"]"

    /** The rule for the phone and whether it is an exception, or null for one that cannot be said there. */
    internal fun ruleOf(line: String): Pair<String, Boolean>? {
        if (line.length < 4 || line[0] == '!' || line[0] == '[' || "#@" in line || "##" in line || "#?#" in line || "#$" in line) return null
        val isAllowed = line.startsWith("@@")
        val text = if (isAllowed) line.substring(2) else line
        if (text.startsWith("/") && text.endsWith("/")) return null
        val cut = text.lastIndexOf('$')
        val pattern = if (cut >= 0) text.substring(0, cut) else text
        var types: MutableSet<String>? = null
        var load = ""
        var sites = emptyList<String>()
        var others = emptyList<String>()
        if (cut >= 0) for (option in text.substring(cut + 1).split(',')) when {
            option == "third-party" || option == "3p" -> load = ",\"load-type\":[\"third-party\"]"
            option == "~third-party" || option == "1p" -> load = ",\"load-type\":[\"first-party\"]"
            option in KINDS -> types = (types ?: linkedSetOf()).apply { add(KINDS.getValue(option)) }
            option.startsWith("domain=") -> {
                val all = option.substring(7).split('|')
                if (all.any { '*' in it || '/' in it }) return null
                sites = all.filter { !it.startsWith("~") }
                others = all.filter { it.startsWith("~") }.map { it.substring(1) }
                // Both together cannot be said.
                if (sites.isNotEmpty()) others = emptyList()
            }
            option == "important" || option == "all" -> Unit
            else -> return null
        }
        val filter = filterOf(pattern) ?: return null
        val isWhole = pattern.startsWith("||") && pattern.indexOf('/') < 0
        val kinds = types?.joinToString(",", "[", "]") { "\"$it\"" } ?: if (isWhole) WITH_FRAMES else EVERYTHING
        // A site itself is never stopped, only what other sites take from it.
        val foreign = if (load.isEmpty() && !isAllowed && (types == null || "document" in types)) ",\"load-type\":[\"third-party\"]" else load
        // One rule that the phone does not understand spoils the whole list.
        fun isPlain(site: String) = site.isNotEmpty() && site.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
        if (sites.isNotEmpty()) sites = sites.map { it.lowercase() }.filter(::isPlain).ifEmpty { return null }
        others = others.map { it.lowercase() }.filter(::isPlain)
        fun list(name: String, all: List<String>) = if (all.isEmpty()) "" else all.joinToString(",", ",\"$name\":[", "]") { "\"*$it\"" }
        return "{\"trigger\":{\"url-filter\":${JSONObject.quote(filter)},\"resource-type\":$kinds$foreign${list("if-domain", sites)}${list("unless-domain", others)}}," +
            "\"action\":{\"type\":\"${if (isAllowed) "ignore-previous-rules" else "block"}\"}}" to isAllowed
    }

    private fun filterOf(pattern: String): String? {
        if (pattern.any { it.code !in 33..126 } || pattern.trim('*', '|', '^').length < 3) return null
        val isHost = pattern.startsWith("||")
        val isStart = !isHost && pattern.startsWith("|")
        val isEnd = pattern.endsWith("|") && pattern.length > 2
        val body = pattern.trimStart('|').let { if (isEnd) it.dropLast(1) else it }.trimStart('*').trimEnd('*')
        val out = StringBuilder(if (isHost) "^[a-z-]+://([^/]+\\.)?" else if (isStart) "^" else "")
        for ((i, c) in body.withIndex()) when (c) {
            '*' -> out.append(".*")
            // The end of the address counts too, which cannot be said, so at the end of a rule for a whole site it is a slash or a port.
            '^' -> out.append(if (i == body.lastIndex && !isHost) "[/:?=&]" else "[/:?=&]")
            '.', '?', '+', '(', ')', '[', ']', '{', '}', '\\', '$', '|' -> out.append('\\').append(c)
            else -> out.append(c)
        }
        if (isEnd) out.append('$')
        return out.toString()
    }
}
