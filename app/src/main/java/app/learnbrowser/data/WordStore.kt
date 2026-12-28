package app.learnbrowser.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

enum class WordStatus { KNOWN, LEARNING }

data class SavedWord(
    val word: String,
    val language: Language,
    val translation: String,
    val sentence: String,
    val status: WordStatus,
)

/** Words the user marked as known or being learned. */
class WordStore(context: Context) : SQLiteOpenHelper(context, "words.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
        """CREATE TABLE words (
            word TEXT NOT NULL, language TEXT NOT NULL, translation TEXT NOT NULL,
            sentence TEXT NOT NULL, status TEXT NOT NULL, updated INTEGER NOT NULL,
            PRIMARY KEY (word, language))""",
    )

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun save(word: SavedWord) {
        val values = ContentValues().apply {
            put("word", key(word.word))
            put("language", word.language.code)
            put("translation", word.translation)
            put("sentence", word.sentence)
            put("status", word.status.name)
            put("updated", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("words", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun remove(word: String, language: Language) {
        writableDatabase.delete("words", "word = ? AND language = ?", arrayOf(key(word), language.code))
    }

    fun find(word: String, language: Language): SavedWord? =
        query("word = ? AND language = ?", key(word), language.code).firstOrNull()

    fun all(language: Language): List<SavedWord> = query("language = ?", language.code)

    private fun query(where: String, vararg args: String): List<SavedWord> =
        readableDatabase.query("words", null, where, args, null, null, "updated DESC").use { c ->
            fun text(column: String) = c.getString(c.getColumnIndexOrThrow(column))
            buildList {
                while (c.moveToNext()) {
                    add(
                        SavedWord(
                            text("word"), Language(text("language")), text("translation"),
                            text("sentence"), WordStatus.valueOf(text("status")),
                        ),
                    )
                }
            }
        }

    private fun key(word: String) = word.trim().lowercase()
}
