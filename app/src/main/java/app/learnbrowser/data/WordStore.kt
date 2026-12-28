package app.learnbrowser.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

enum class WordStatus { KNOWN, LEARNING }

data class SavedWord(
    /** As it stood in the text when it was saved. */
    val word: String,
    val language: Language,
    val translation: String,
    val sentence: String,
    val status: WordStatus,
    /** Dictionary form of the word or of the phrase it belongs to. Null when AI has not looked at it. */
    val dictionaryForm: String? = null,
    val progress: Progress = Progress(),
) {
    /** What is being learned: "have to" rather than "to". */
    val title: String get() = dictionaryForm ?: word

    /** The dictionary form if it belongs to the word itself and not to a phrase. */
    val base: String? get() = dictionaryForm?.takeIf { form -> form.none { it.isWhitespace() } }
}

/** Words the user marked as known or being learned. */
class WordStore(context: Context) : SQLiteOpenHelper(context, "words.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
        """CREATE TABLE words (
            word TEXT NOT NULL, language TEXT NOT NULL, translation TEXT NOT NULL,
            sentence TEXT NOT NULL, status TEXT NOT NULL, updated INTEGER NOT NULL,
            dictionary_form TEXT, step INTEGER NOT NULL DEFAULT 0, due INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY (word, language))""",
    )

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE words ADD COLUMN dictionary_form TEXT")
            db.execSQL("ALTER TABLE words ADD COLUMN step INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE words ADD COLUMN due INTEGER NOT NULL DEFAULT 0")
        }
    }

    fun save(word: SavedWord) {
        val values = ContentValues().apply {
            put("word", key(word.word))
            put("language", word.language.code)
            put("translation", word.translation)
            put("sentence", word.sentence)
            put("status", word.status.name)
            put("updated", System.currentTimeMillis())
            put("dictionary_form", word.dictionaryForm)
            put("step", word.progress.step)
            put("due", word.progress.due)
        }
        writableDatabase.insertWithOnConflict("words", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun remove(word: String, language: Language) {
        writableDatabase.delete("words", "word = ? AND language = ?", arrayOf(key(word), language.code))
    }

    /** Changes a word if it is still there, and leaves its place in the list. */
    fun update(word: String, language: Language, status: WordStatus? = null, progress: Progress? = null) =
        change(word, language) {
            status?.let { put("status", it.name) }
            progress?.let { put("step", it.step); put("due", it.due) }
        }

    fun describe(word: String, language: Language, translation: String, dictionaryForm: String?) =
        change(word, language) {
            put("translation", translation)
            put("dictionary_form", dictionaryForm)
        }

    private fun change(word: String, language: Language, change: ContentValues.() -> Unit) {
        val values = ContentValues().apply(change)
        writableDatabase.update("words", values, "word = ? AND language = ?", arrayOf(key(word), language.code))
    }

    fun find(word: String, language: Language): SavedWord? =
        query("word = ? AND language = ?", key(word), language.code).firstOrNull()

    fun all(language: Language): List<SavedWord> = query("language = ?", language.code)

    /** Words to repeat on this day, the longest waiting first. */
    fun due(language: Language, today: Long): List<SavedWord> = all(language)
        .filter { it.status == WordStatus.LEARNING && it.translation.isNotBlank() && it.progress.due <= today }
        .sortedBy { it.progress.due }

    private fun query(where: String, vararg args: String): List<SavedWord> =
        readableDatabase.query("words", null, where, args, null, null, "updated DESC").use { c ->
            fun text(column: String) = c.getString(c.getColumnIndexOrThrow(column))
            fun number(column: String) = c.getLong(c.getColumnIndexOrThrow(column))
            buildList {
                while (c.moveToNext()) {
                    add(
                        SavedWord(
                            text("word"), Language(text("language")), text("translation"),
                            text("sentence"), WordStatus.valueOf(text("status")),
                            text("dictionary_form"), Progress(number("step").toInt(), number("due")),
                        ),
                    )
                }
            }
        }

    private fun key(word: String) = word.trim().lowercase()
}
