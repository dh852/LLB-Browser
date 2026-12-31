package app.learnbrowser.data

import android.content.Context
import android.util.Base64
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import shim.synchronized

/** Rows kept in one file, which is written as a whole after a change. */
private class Rows(private val file: File) {
    val all: MutableList<JSONObject> = try {
        if (!file.exists()) mutableListOf() else JSONArray(file.readText()).let { list -> MutableList(list.length(), list::getJSONObject) }
    } catch (_: Exception) {
        mutableListOf()
    }

    fun save() {
        try {
            val part = File(file.path + ".part")
            part.writeText(JSONArray(all).toString())
            part.renameTo(file)
        } catch (_: IOException) {
            // No space. What was changed lives until the app is closed.
        }
    }
}

/** Words the user marked as known or being learned. */
class WordStore(context: Context) {
    private val rows = Rows(File(context.filesDir, "words.json"))

    fun save(word: SavedWord) = synchronized(rows) {
        rows.all.removeAll { it.isWord(word.word, word.language) }
        // The newest first.
        rows.all.add(
            0,
            JSONObject().put("word", key(word.word)).put("language", word.language.code).put("translation", word.translation).put("sentence", word.sentence)
                .put("status", word.status.name).putOpt("form", word.dictionaryForm).put("step", word.progress.step).put("due", word.progress.due),
        )
        rows.save()
    }

    fun remove(word: String, language: Language) = synchronized(rows) {
        rows.all.removeAll { it.isWord(word, language) }
        rows.save()
    }

    fun update(word: String, language: Language, status: WordStatus? = null, progress: Progress? = null) = change(word, language) {
        status?.let { put("status", it.name) }
        progress?.let { put("step", it.step); put("due", it.due) }
    }

    fun describe(word: String, language: Language, translation: String, dictionaryForm: String?) = change(word, language) {
        put("translation", translation)
        if (dictionaryForm == null) remove("form") else put("form", dictionaryForm)
    }

    private fun change(word: String, language: Language, change: JSONObject.() -> Unit) = synchronized(rows) {
        rows.all.firstOrNull { it.isWord(word, language) }?.let(change)
        rows.save()
    }

    fun find(word: String, language: Language): SavedWord? = synchronized(rows) { rows.all.firstOrNull { it.isWord(word, language) }?.read() }

    fun all(language: Language): List<SavedWord> = synchronized(rows) { rows.all.filter { it.getString("language") == language.code }.map { it.read() } }

    /** Words to repeat on this day, the longest waiting first. */
    fun due(language: Language, today: Long): List<SavedWord> = all(language)
        .filter { it.status == WordStatus.LEARNING && it.translation.isNotBlank() && it.progress.due <= today }
        .sortedBy { it.progress.due }

    fun close() = Unit

    private fun JSONObject.isWord(word: String, language: Language) = getString("word") == key(word) && getString("language") == language.code

    private fun JSONObject.read() = SavedWord(
        getString("word"), Language(getString("language")), getString("translation"), getString("sentence"), WordStatus.valueOf(getString("status")),
        if (has("form")) getString("form") else null, Progress(getInt("step"), optLong("due", 0)),
    )

    private fun key(word: String) = word.trim().lowercase()
}

/** History, bookmarks, the icons of sites and what each site is allowed to do. */
class SiteStore(context: Context) {
    private val folder = File(context.filesDir, "sites").apply { mkdirs() }
    private val visits = Rows(File(folder, "visits.json"))
    private val hosts = Rows(File(folder, "hosts.json"))
    private val marks = Rows(File(folder, "bookmarks.json"))
    private val rules = Rows(File(folder, "rules.json"))
    private val icons = File(folder, "icons").apply { mkdirs() }

    fun visited(url: String, host: String, title: String, time: Long, day: (Long) -> Long) = synchronized(this) {
        visits.all.removeAll { it.getString("url") == url }
        visits.all.add(0, JSONObject().put("url", url).put("title", title).put("time", time))
        while (visits.all.size > MAX_VISITS) visits.all.removeAt(visits.all.lastIndex)
        visits.save()
        val old = hosts.all.firstOrNull { it.getString("host") == host }
        val last = old?.optLong("last", 0)
        val before = if (last != null && day(last) != day(time)) last else old?.takeIf { it.has("before") }?.optLong("before", 0)
        hosts.all.remove(old)
        hosts.all.add(JSONObject().put("host", host).put("last", time).putOpt("before", before))
        hosts.save()
    }

    fun rename(url: String, title: String) = synchronized(this) {
        visits.all.firstOrNull { it.getString("url") == url }?.put("title", title)
        visits.save()
    }

    fun visits(search: String = "", limit: Int = 500): List<Visit> {
        val words = search.lowercase().split(' ').filter { it.isNotEmpty() }
        return synchronized(this) { visits.all.map { Visit(it.getString("url"), it.getString("title"), it.optLong("time", 0)) } }.asSequence()
            .filter { visit -> val text = "${visit.title} ${visit.url}".lowercase(); words.all { it in text } }.take(limit).toList()
    }

    fun lastVisit(host: String): Long? = synchronized(this) { hosts.all.firstOrNull { it.getString("host") == host }?.takeIf { it.has("before") }?.optLong("before", 0) }

    fun forgetVisit(url: String) = synchronized(this) {
        visits.all.removeAll { it.getString("url") == url }
        visits.save()
    }

    /** The icons of bookmarks stay. */
    fun clearHistory() = synchronized(this) {
        visits.all.clear()
        hosts.all.clear()
        visits.save()
        hosts.save()
        val marked = bookmarks().map { fileOf(hostOf(it.url)).name }.toSet()
        icons.listFiles().orEmpty().forEach { if (it.name.substringBefore('.') !in marked) it.delete() }
    }

    fun bookmarks(): List<Bookmark> = synchronized(this) { marks.all.map { Bookmark(it.optLong("id", 0), it.getString("url"), it.getString("title")) } }

    fun addBookmark(url: String, title: String) = synchronized(this) {
        if (marks.all.any { it.getString("url") == url }) return@synchronized
        val id = (marks.all.maxOfOrNull { it.optLong("id", 0) } ?: 0) + 1
        marks.all.add(JSONObject().put("id", id).put("url", url).put("title", title))
        marks.save()
    }

    fun changeBookmark(bookmark: Bookmark) = synchronized(this) {
        if (marks.all.any { it.getString("url") == bookmark.url && it.optLong("id", 0) != bookmark.id }) return@synchronized
        marks.all.firstOrNull { it.optLong("id", 0) == bookmark.id }?.put("url", bookmark.url)?.put("title", bookmark.title)
        marks.save()
    }

    fun removeBookmark(id: Long) = synchronized(this) {
        marks.all.removeAll { it.optLong("id", 0) == id }
        marks.save()
    }

    private fun fileOf(host: String) = File(icons, Base64.encodeToString(host.encodeToByteArray(), Base64.NO_WRAP).replace('/', '_'))

    /** Keeps the biggest picture; [size] is its width. */
    fun saveIcon(host: String, size: Int, image: ByteArray) = synchronized(this) {
        val about = File(fileOf(host).path + ".size")
        val old = if (about.exists()) about.readText().toIntOrNull() ?: 0 else 0
        if (old > size) return@synchronized
        try {
            fileOf(host).writeBytes(image)
            about.writeText(size.toString())
        } catch (_: IOException) {
        }
    }

    fun icon(host: String): ByteArray? = fileOf(host).takeIf { it.exists() }?.readBytes()

    fun rules(): List<SiteRule> = synchronized(this) {
        rules.all.map { SiteRule(it.getString("host"), SiteAccess.valueOf(it.getString("access")), it.getBoolean("allowed")) }.sortedWith(compareBy({ it.host }, { it.access.name }))
    }

    /** Null in [isAllowed] means that the site has to ask again. */
    fun setRule(host: String, access: SiteAccess, isAllowed: Boolean?) = synchronized(this) {
        rules.all.removeAll { it.getString("host") == host && it.getString("access") == access.name }
        if (isAllowed != null) rules.all.add(JSONObject().put("host", host).put("access", access.name).put("allowed", isAllowed))
        rules.save()
    }

    companion object {
        private const val MAX_VISITS = 2000

        /** The site as people call it: "www." does not make another one. */
        fun hostOf(url: String): String = android.net.Uri.parse(url).host.orEmpty().lowercase().removePrefix("www.")
    }
}
