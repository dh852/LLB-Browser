package android.widget

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A line of text that comes and goes. It is drawn in Main.kt. */
class Toast(val text: String, val millis: Long) {
    fun show() { shown = this }

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1
        var shown by mutableStateOf<Toast?>(null)
        fun makeText(context: Context, text: Int, length: Int) = makeText(context, context.getString(text), length)
        fun makeText(context: Context, text: String, length: Int) = Toast(text, if (length == LENGTH_LONG) 3500 else 2000)
    }
}
