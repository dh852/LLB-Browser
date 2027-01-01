package app.learnbrowser.web

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** Looks for a text on the open page. The page itself marks what was found and scrolls to it. */
class PageSearch(private val web: ReaderWebView) {
    /** How many places have the text, and which of them is shown, counted from 1. */
    var count by mutableIntStateOf(0)
        private set
    var current by mutableIntStateOf(0)
        private set

    init {
        web.setFindListener { at, all, _ ->
            count = all
            current = if (all == 0) 0 else at + 1
        }
    }

    fun find(text: String) {
        if (text.isEmpty()) {
            web.clearMatches()
            count = 0
            current = 0
        } else {
            web.findAllAsync(text)
        }
    }

    fun next(forward: Boolean) {
        if (count > 0) web.findNext(forward)
    }

    fun close() {
        web.setFindListener(null)
        web.clearMatches()
    }

    companion object {
        const val IS_SUPPORTED = true
    }
}
