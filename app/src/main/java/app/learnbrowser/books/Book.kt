package app.learnbrowser.books

import org.json.JSONArray
import org.json.JSONObject

/** One page of a book. [path] is its file inside the book; a page without a title is not in the contents. */
data class Chapter(val path: String, val title: String?)

data class BookInfo(val title: String, val author: String, val chapters: List<Chapter>)

data class Book(val id: String, val info: BookInfo, val added: Long) {
    fun toJson(): String = JSONObject()
        .put("title", info.title).put("author", info.author).put("added", added)
        .put("chapters", JSONArray(info.chapters.map { JSONObject().put("path", it.path).putOpt("title", it.title) }))
        .toString()

    companion object {
        fun fromJson(id: String, json: String): Book = JSONObject(json).run {
            val chapters = getJSONArray("chapters")
            Book(
                id,
                BookInfo(
                    getString("title"), getString("author"),
                    List(chapters.length()) { i ->
                        chapters.getJSONObject(i).run { Chapter(getString("path"), optString("title").ifEmpty { null }) }
                    },
                ),
                getLong("added"),
            )
        }
    }
}

class BookException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { UNKNOWN_FORMAT, PROTECTED, BROKEN, TOO_BIG }
}
