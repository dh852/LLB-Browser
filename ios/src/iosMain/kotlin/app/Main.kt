package app.learnbrowser

import android.widget.Toast
import androidx.activity.compose.BackSteps
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.files.Load
import app.learnbrowser.files.Loader
import app.learnbrowser.data.SavedFile
import app.learnbrowser.ui.App
import app.learnbrowser.ui.AppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSURL
import platform.UIKit.UIViewController

/** Called by the Swift part once. */
fun startApp(host: Host): UIViewController {
    Shell.host = host
    InterfaceLanguage(Shell.application).apply()
    val model = BrowserViewModel(Shell.application)
    Shell.onBook = model::addBook
    return ComposeUIViewController({ enforceStrictPlistSanityCheck = false }) {
        AppTheme {
            Box(Modifier.fillMaxSize()) {
                App(model, Shell.link) { Shell.link = null }
                ShortNews(Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

/** An iPhone has no Back button, there a movement from the left edge means the same. */
fun goBack() { BackSteps.back() }

/** A link or a book from another app. */
fun openAddress(url: NSURL) {
    val text = url.absoluteString ?: return
    if (text.startsWith("http")) {
        Shell.link = text
    } else if (url.fileURL) {
        // The system has put a copy into the folder that the reader sees; it does not belong there.
        val from = java.io.File(url.path ?: return)
        val file = java.io.File(java.io.File(Shell.application.cacheDir, "opened").apply { mkdirs() }, from.name)
        file.delete()
        if (from.renameTo(file)) Shell.onBook(android.net.Uri.fromFile(file))
    }
}

/** The place of Android's toasts. */
@Composable
private fun ShortNews(modifier: Modifier) {
    val now = Toast.shown
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    LaunchedEffect(now) {
        now ?: return@LaunchedEffect
        delay(now.millis)
        if (Toast.shown === now) Toast.shown = null
    }
    AnimatedVisibility(now != null, modifier.safeDrawingPadding().padding(horizontal = 32.dp, vertical = 72.dp), fadeIn(), fadeOut()) {
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
            Text(last?.text.orEmpty(), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
