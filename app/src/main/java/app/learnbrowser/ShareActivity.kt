package app.learnbrowser

import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.data.SavedFile
import app.learnbrowser.files.DownloadNews
import app.learnbrowser.files.Entry
import app.learnbrowser.files.FileStore
import app.learnbrowser.files.Folder
import app.learnbrowser.files.Load
import app.learnbrowser.files.Loader
import app.learnbrowser.ui.AppTheme
import app.learnbrowser.web.sharedToUrl
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The list of apps for a file or a link of this one, which has no need to get it again. */
fun shareChooser(context: Context, send: Intent): Intent =
    Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, ShareActivity::class.java)))

/**
 * This app in the list that other apps show for sharing. A link opens in the browser. Files are saved to the downloads,
 * and the reader stays in that app, so there is hardly anything to see.
 *
 * Both are one entry of the list on purpose: with two of them the phone would ask which one is meant before a link opens.
 * The files can be read only while this screen lives.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        InterfaceLanguage(this).apply()
        super.onCreate(savedInstanceState)
        val shared = sharedFiles(intent)
        val link = if (shared.isEmpty()) intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { sharedToUrl(it.toString()) } else null
        if (link != null) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return finish()
        }
        setContent {
            // A picture is saved before anything could be read here.
            var isLong by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { delay(400); isLong = true }
            AppTheme {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    AnimatedVisibility(isLong) {
                        Surface(shape = RoundedCornerShape(20.dp), shadowElevation = 8.dp) {
                            Row(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                                Text(stringResource(R.string.saving_shared))
                            }
                        }
                    }
                }
            }
        }
        lifecycleScope.launch {
            val saved = shared.count { save(it) }
            val text = when {
                saved == 0 || saved < shared.size -> getString(R.string.file_not_saved)
                saved == 1 -> getString(R.string.saved_to_downloads)
                else -> getString(R.string.saved_many, saved)
            }
            Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private suspend fun save(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val name = nameOf(contentResolver, uri)
        val isSaved = FileStore(applicationContext).add(name, Folder.MAIN) { file ->
            val source = try {
                contentResolver.openInputStream(uri)
            } catch (e: SecurityException) {
                throw IOException(e)
            } ?: throw IOException("Nothing to read")
            source.use { from ->
                file.outputStream().use { to ->
                    val piece = ByteArray(256 * 1024)
                    while (true) {
                        ensureActive()
                        val count = from.read(piece)
                        if (count < 0) break
                        to.write(piece, 0, count)
                    }
                }
            }
        }
        val state = if (isSaved) SavedFile.State.DONE else SavedFile.State.FAILED
        val load = Load(Loader.of(applicationContext).nextId(), "", name, contentResolver.getType(uri).orEmpty(), "", null, Folder.MAIN, state)
        DownloadNews(applicationContext).tell(load)
        isSaved
    }

    companion object {
        internal fun Context.sharedFiles(intent: Intent): List<Uri> {
            val all = when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
                else -> emptyList()
            }
            // Another app could name a file of this one, even a private one, and get it copied to where everybody sees it.
            return all.filter { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.substringAfter('@')?.startsWith(packageName) == false }
        }

        internal fun nameOf(files: ContentResolver, uri: Uri): String {
            val given = runCatching {
                files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            val ending = runCatching { files.getType(uri) }.getOrNull()?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)
            val spare = "file" + ending?.let { ".$it" }.orEmpty()
            return Entry.fileName(given ?: return spare, if (given.contains('.')) given else spare)
        }
    }
}
