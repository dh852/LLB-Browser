package app.learnbrowser.web

/** Not made for the iPhone yet, so the menu does not offer it. */
class PageSearch(@Suppress("UNUSED_PARAMETER") web: ReaderWebView) {
    val count = 0
    val current = 0

    fun find(@Suppress("UNUSED_PARAMETER") text: String) = Unit
    fun next(@Suppress("UNUSED_PARAMETER") forward: Boolean) = Unit
    fun close() = Unit

    companion object {
        const val IS_SUPPORTED = false
    }
}
