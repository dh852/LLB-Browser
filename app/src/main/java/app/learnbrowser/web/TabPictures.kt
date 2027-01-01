package app.learnbrowser.web

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** Keeps the pictures of the tabs while the app is closed. They are not copied to other phones with a backup. */
class TabPictures(context: Context) {
    private val folder = File(context.noBackupFilesDir, "tabs")

    /** One after another, so that an older picture never comes after a newer one. */
    private val queue = Executors.newSingleThreadExecutor()
    private val dispatcher = queue.asCoroutineDispatcher()

    fun save(key: String, picture: Bitmap) = queue.execute {
        val fresh = File(folder, "$key.new")
        try {
            folder.mkdirs()
            fresh.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            // The app can be closed in the middle of writing.
            fresh.renameTo(file(key))
        } catch (_: IOException) {
            // No room: the tab will have its icon instead.
            fresh.delete()
        }
    }

    suspend fun load(key: String): Bitmap? = withContext(dispatcher) { file(key).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }

    fun forget(key: String) = queue.execute { file(key).delete() }

    /** Removes what is left of other tabs. */
    fun keepOnly(keys: Set<String>) = queue.execute { folder.listFiles()?.filter { it.nameWithoutExtension !in keys }?.forEach { it.delete() } }

    private fun file(key: String) = File(folder, "$key.jpg")
}
