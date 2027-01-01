package app.learnbrowser.web

import android.content.Context
import android.graphics.Bitmap

/** Not made for the iPhone yet: there the pictures live until the app is closed. */
class TabPictures(@Suppress("UNUSED_PARAMETER") context: Context) {
    fun save(@Suppress("UNUSED_PARAMETER") key: String, @Suppress("UNUSED_PARAMETER") picture: Bitmap) = Unit
    suspend fun load(@Suppress("UNUSED_PARAMETER") key: String): Bitmap? = null
    fun forget(@Suppress("UNUSED_PARAMETER") key: String) = Unit
    fun keepOnly(@Suppress("UNUSED_PARAMETER") keys: Set<String>) = Unit
}
