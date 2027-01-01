package android.content

import android.net.Uri
import app.learnbrowser.R
import app.learnbrowser.Texts
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.util.Locale
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIImage
import platform.UIKit.UIPasteboard

/** What the shared code asks Android's context for. There is only one. */
open class Context {
    val applicationContext get() = this
    val packageName = "app.learnbrowser"
    val assets = Assets()
    val filesDir: File by lazy { folder(NSApplicationSupportDirectory) }
    val noBackupFilesDir get() = filesDir
    val cacheDir: File by lazy { folder(NSCachesDirectory) }
    /** Seen in the Files app. */
    val documents: File by lazy { folder(NSDocumentDirectory) }
    val contentResolver = ContentResolver()
    val resources = Resources()
    fun getExternalFilesDir(kind: String?): File? = filesDir

    private fun folder(kind: ULong) = File(NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).first() as String).apply { mkdirs() }

    fun getSharedPreferences(name: String, mode: Int) = SharedPreferences(name)
    fun getString(id: Int, vararg args: Any?): String = Texts.get(id, *args)
    fun startActivity(intent: Intent) = intent.start()

    companion object { const val MODE_PRIVATE = 0 }
}

class Resources { fun getString(id: Int, vararg args: Any?): String = Texts.get(id, *args) }

class Assets {
    fun open(name: String): InputStream {
        val file = File(NSBundle.mainBundle.resourcePath + "/assets/" + name)
        if (!file.exists()) throw IOException("no $name")
        return file.inputStream()
    }
    fun file(name: String) = File(NSBundle.mainBundle.resourcePath + "/assets/" + name)
}

/** All addresses here are those of files. */
class ContentResolver {
    fun openInputStream(address: Uri): InputStream? = File(address.path!!).inputStream()
}

class SharedPreferences(name: String) {
    private val store = NSUserDefaults(suiteName = "llb.$name")
    private fun read(name: String): Any? = store.objectForKey(name)
    fun contains(name: String) = read(name) != null
    fun getString(name: String, other: String?): String? = read(name) as? String ?: other
    fun getBoolean(name: String, other: Boolean) = if (contains(name)) store.boolForKey(name) else other
    fun getInt(name: String, other: Int) = if (contains(name)) store.integerForKey(name).toInt() else other
    fun getLong(name: String, other: Long) = if (contains(name)) store.integerForKey(name) else other
    fun getFloat(name: String, other: Float) = if (contains(name)) store.floatForKey(name) else other
    fun getStringSet(name: String, other: Set<String>?): Set<String>? = (read(name) as? List<*>)?.map { it.toString() }?.toSet() ?: other
    fun edit() = Editor()

    inner class Editor {
        private fun set(name: String, value: Any?) = apply { if (value == null) store.removeObjectForKey(name) else store.setObject(value, name) }
        fun putString(name: String, value: String?) = set(name, value)
        fun putBoolean(name: String, value: Boolean) = apply { store.setBool(value, name) }
        fun putInt(name: String, value: Int) = apply { store.setInteger(value.toLong(), name) }
        fun putLong(name: String, value: Long) = apply { store.setInteger(value, name) }
        fun putFloat(name: String, value: Float) = apply { store.setFloat(value, name) }
        fun putStringSet(name: String, value: Set<String>) = set(name, value.toList())
        fun remove(name: String) = set(name, null)
        fun clear() = apply { store.dictionaryRepresentation().keys.map { it.toString() }.filter { it in OWN }.forEach { store.removeObjectForKey(it) } }
    }

    private companion object {
        /** The only store that is ever emptied is that of the PIN. The system adds names of its own to the list. */
        val OWN = setOf("salt", "hash", "wrong", "until")
    }
}

class ActivityNotFoundException : RuntimeException()

/** Two kinds are known: sending something to another app and opening an address in one. */
class Intent(val action: String, var data: Uri? = null) {
    private val texts = mutableMapOf<String, String>()
    private var files = listOf<Uri>()
    var type: String? = null
    fun setType(value: String) = apply { type = value }
    fun putExtra(name: String, value: String) = apply { texts[name] = value }
    fun putExtra(name: String, value: Uri) = apply { files = listOf(value) }
    fun putFiles(value: List<Uri>) = apply { files = value }
    fun addFlags(value: Int) = this

    internal fun start() {
        val address = data
        if (action == ACTION_VIEW && address != null && address.scheme != "file") {
            val url = NSURL.URLWithString(address.toString()) ?: throw ActivityNotFoundException()
            UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
            return
        }
        val items = (listOfNotNull(address) + files).map { NSURL.fileURLWithPath(it.path!!) } +
            listOfNotNull(texts[EXTRA_TEXT]).map { text -> if (text.startsWith("http")) NSURL.URLWithString(text) ?: text else text }
        app.learnbrowser.present(UIActivityViewController(activityItems = items, applicationActivities = null))
    }

    companion object {
        const val ACTION_SEND = "send"
        const val ACTION_SEND_MULTIPLE = "send"
        const val ACTION_VIEW = "view"
        const val EXTRA_TEXT = "text"
        const val EXTRA_SUBJECT = "subject"
        const val EXTRA_STREAM = "stream"
        const val FLAG_GRANT_READ_URI_PERMISSION = 1
        const val FLAG_ACTIVITY_NEW_TASK = 2
        fun createChooser(intent: Intent, title: String?) = intent
    }
}
