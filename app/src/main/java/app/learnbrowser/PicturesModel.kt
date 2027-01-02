package app.learnbrowser

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.data.FileOffer
import app.learnbrowser.files.Entry
import app.learnbrowser.files.addressOf
import app.learnbrowser.web.PagePicture
import app.learnbrowser.web.Pictures
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What happens after a long press on a picture. */
class PicturesModel(
    private val application: Application, private val scope: CoroutineScope, private val io: CoroutineDispatcher,
    private val pictures: Pictures = Pictures(application), private val onOffer: (FileOffer) -> Unit,
    private val onSee: (Entry) -> Unit = {},
) {
    enum class Notice { FAILED, COPIED }

    /** The picture whose menu is open. */
    var held by mutableStateOf<PagePicture?>(null)

    /** The picture that fills the screen. */
    var shown by mutableStateOf<Uri?>(null)
        private set

    /** The pictures to leaf through, [shown] among them. */
    var album by mutableStateOf<List<Uri>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)
    private var job: Job? = null
    private var files = emptyList<Entry>()

    /** The last picture stays at hand: a second choice from the menu does not load it again. */
    private var last: Pair<PagePicture, File>? = null

    private fun withFile(action: (File) -> Unit) {
        val picture = held ?: return
        held = null
        job?.cancel()
        isLoading = true
        job = scope.launch {
            try {
                val file = last?.takeIf { it.first == picture && it.second.exists() }?.second ?: withContext(io) { pictures.load(picture) }
                last = picture to file
                isLoading = false
                action(file)
            } catch (_: IOException) {
                isLoading = false
                notice = Notice.FAILED
            }
        }
    }

    fun show() = withFile { view(Uri.fromFile(it)) }

    /** From the downloads, where [entries] lie next to it. */
    fun open(entry: Entry, entries: List<Entry>) {
        files = entries
        view(entry.address ?: return, entries.filter { it.isPicture }.mapNotNull { it.address })
    }

    /** The reader has leafed to this one. */
    fun see(picture: Uri) {
        files.firstOrNull { it.address == picture }?.let(onSee)
    }

    private fun view(picture: Uri, others: List<Uri> = emptyList()) {
        album = others.takeIf { picture in it } ?: listOf(picture)
        shown = picture
    }

    fun close() {
        shown = null
    }

    fun download() {
        val picture = held ?: return
        withFile { onOffer(FileOffer(picture.url, it.name, it.length(), Entry.typeOf(it.name), picture.userAgent, picture.page, ready = it)) }
    }

    fun copy() = withFile { file ->
        val address = addressOf(application, file) ?: return@withFile
        application.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newUri(application.contentResolver, file.name, address))
        notice = Notice.COPIED
    }

    fun share() = withFile { file ->
        val address = addressOf(application, file) ?: return@withFile
        val send = Intent(Intent.ACTION_SEND).setType(Entry.typeOf(file.name)).putExtra(Intent.EXTRA_STREAM, address)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, address)
        application.startActivity(shareChooser(application, send).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
