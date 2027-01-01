package app.learnbrowser.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Visit(val url: String, val title: String, val time: Long)

data class Bookmark(val id: Long, val url: String, val title: String)

/** What a site can be allowed to do. */
enum class SiteAccess {
    CAMERA, MICROPHONE, LOCATION, POPUPS, ADS;

    /** The site asks for it itself. The rest is stopped unless the settings or the reader say otherwise. */
    val isAsked get() = this < POPUPS
}

data class SiteRule(val host: String, val access: SiteAccess, val isAllowed: Boolean)

/** History, bookmarks, the icons of sites and what each site is allowed to do. */
class SiteStore(context: Context) : SQLiteOpenHelper(context, "sites.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE visits (url TEXT PRIMARY KEY, host TEXT NOT NULL, title TEXT NOT NULL, time INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX visits_time ON visits (time)")
        // `before` is the last visit on an earlier day than `last`.
        db.execSQL("CREATE TABLE hosts (host TEXT PRIMARY KEY, last INTEGER NOT NULL, before INTEGER)")
        db.execSQL("CREATE TABLE bookmarks (id INTEGER PRIMARY KEY, url TEXT NOT NULL UNIQUE, title TEXT NOT NULL)")
        db.execSQL("CREATE TABLE icons (host TEXT PRIMARY KEY, size INTEGER NOT NULL, image BLOB NOT NULL)")
        db.execSQL("CREATE TABLE rules (host TEXT, access TEXT, allowed INTEGER NOT NULL, PRIMARY KEY (host, access))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** [day] tells the visits of one day from those of another. */
    fun visited(url: String, host: String, title: String, time: Long, day: (Long) -> Long) {
        val db = writableDatabase
        db.insertWithOnConflict("visits", null, ContentValues().apply {
            put("url", url)
            put("host", host)
            put("title", title)
            put("time", time)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        val (last, before) = db.rawQuery("SELECT last, before FROM hosts WHERE host = ?", arrayOf(host)).use {
            if (it.moveToFirst()) it.getLong(0) to (if (it.isNull(1)) null else it.getLong(1)) else null to null
        }
        db.insertWithOnConflict("hosts", null, ContentValues().apply {
            put("host", host)
            put("last", time)
            put("before", if (last != null && day(last) != day(time)) last else before)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("visits", "url NOT IN (SELECT url FROM visits ORDER BY time DESC LIMIT $MAX_VISITS)", null)
    }

    /** Pages often tell their title after they were opened. */
    fun rename(url: String, title: String) {
        writableDatabase.update("visits", ContentValues().apply { put("title", title) }, "url = ?", arrayOf(url))
    }

    /** The newest first. [search] looks in titles and addresses. */
    fun visits(search: String = "", limit: Int = 500): List<Visit> {
        // LIKE knows only Latin capitals, so the letters are compared here.
        val words = search.lowercase().split(' ').filter { it.isNotEmpty() }
        return readableDatabase.rawQuery("SELECT url, title, time FROM visits ORDER BY time DESC", null).use { c ->
            buildList {
                while (size < limit && c.moveToNext()) {
                    val visit = Visit(c.getString(0), c.getString(1), c.getLong(2))
                    val text = "${visit.title} ${visit.url}".lowercase()
                    if (words.all { it in text }) add(visit)
                }
            }
        }
    }

    /** When the site was last open before today, or null. */
    fun lastVisit(host: String): Long? = readableDatabase.rawQuery("SELECT before FROM hosts WHERE host = ?", arrayOf(host))
        .use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    fun forgetVisit(url: String) {
        writableDatabase.delete("visits", "url = ?", arrayOf(url))
    }

    /** The icons of bookmarks stay. */
    fun clearHistory() = with(writableDatabase) {
        delete("visits", null, null)
        delete("hosts", null, null)
        val marked = bookmarks().map { hostOf(it.url) }.toSet()
        for (host in list("SELECT host FROM icons") { it.getString(0) }) {
            if (host !in marked) delete("icons", "host = ?", arrayOf(host))
        }
    }

    fun bookmarks() = readableDatabase.list("SELECT id, url, title FROM bookmarks ORDER BY id") {
        Bookmark(it.getLong(0), it.getString(1), it.getString(2))
    }

    fun addBookmark(url: String, title: String) {
        writableDatabase.insertWithOnConflict("bookmarks", null, values(url, title), SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun changeBookmark(bookmark: Bookmark) {
        writableDatabase.updateWithOnConflict(
            "bookmarks", values(bookmark.url, bookmark.title), "id = ?", arrayOf(bookmark.id.toString()), SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    fun removeBookmark(id: Long) {
        writableDatabase.delete("bookmarks", "id = ?", arrayOf(id.toString()))
    }

    private fun values(url: String, title: String) = ContentValues().apply {
        put("url", url)
        put("title", title)
    }

    /** Keeps the biggest picture; [size] is its width. */
    fun saveIcon(host: String, size: Int, image: ByteArray) {
        val old = readableDatabase.rawQuery("SELECT size FROM icons WHERE host = ?", arrayOf(host)).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        if (old > size) return
        writableDatabase.insertWithOnConflict("icons", null, ContentValues().apply {
            put("host", host)
            put("size", size)
            put("image", image)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun icon(host: String): ByteArray? = readableDatabase.rawQuery("SELECT image FROM icons WHERE host = ?", arrayOf(host))
        .use { if (it.moveToFirst()) it.getBlob(0) else null }

    fun rules() = readableDatabase.list("SELECT host, access, allowed FROM rules ORDER BY host, access") {
        SiteRule(it.getString(0), SiteAccess.valueOf(it.getString(1)), it.getInt(2) != 0)
    }

    /** Null in [isAllowed] means that the site has to ask again. */
    fun setRule(host: String, access: SiteAccess, isAllowed: Boolean?) {
        writableDatabase.delete("rules", "host = ? AND access = ?", arrayOf(host, access.name))
        if (isAllowed == null) return
        writableDatabase.insert("rules", null, ContentValues().apply {
            put("host", host)
            put("access", access.name)
            put("allowed", if (isAllowed) 1 else 0)
        })
    }

    private fun <T> SQLiteDatabase.list(query: String, read: (Cursor) -> T): List<T> =
        rawQuery(query, null).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    companion object {
        private const val MAX_VISITS = 5000

        /** The site as people call it: "www." does not make another one. */
        fun hostOf(url: String): String =
            android.net.Uri.parse(url).host.orEmpty().lowercase().removePrefix("www.")
    }
}
