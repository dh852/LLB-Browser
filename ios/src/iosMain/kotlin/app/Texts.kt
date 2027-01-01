package app.learnbrowser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import shim.format

/** The texts of the app, taken from the resources of the Android app. */
object Texts {
    /** A change of it draws the screens anew. */
    var language by mutableStateOf("en")
    private val isRussian get() = language == "ru"

    fun get(id: Int, vararg args: Any?): String =
        (if (isRussian) russian else english)[id].let { if (args.isEmpty()) it else it.format(*args) }

    fun plural(id: Int, count: Int, vararg args: Any?): String {
        val forms = (if (isRussian) russianPlurals else englishPlurals)[id]
        val kind = when {
            !isRussian -> if (count == 1) "one" else "other"
            count % 10 == 1 && count % 100 != 11 -> "one"
            count % 10 in 2..4 && count % 100 !in 12..14 -> "few"
            else -> "many"
        }
        return (forms[kind] ?: forms.getValue("other")).format(*args)
    }
}
