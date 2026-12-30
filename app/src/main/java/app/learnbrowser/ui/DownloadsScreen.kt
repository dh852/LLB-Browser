package app.learnbrowser.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.data.FileOffer
import app.learnbrowser.data.SavedFile
import kotlinx.coroutines.delay

@Composable
fun DownloadsScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.downloads), onBack) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        while (true) {
            model.refreshDownloads()
            delay(1000)
        }
    }
    DownloadsContent(
        model.files,
        onOpen = { if (!model.openFile(it)) Toast.makeText(context, R.string.file_not_opened, Toast.LENGTH_LONG).show() },
        model::removeFile,
    )
}

@Composable
fun DownloadsContent(files: List<SavedFile>, onOpen: (SavedFile) -> Unit, onRemove: (SavedFile) -> Unit) {
    if (files.isEmpty()) {
        Text(stringResource(R.string.no_downloads), Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        return
    }
    LazyColumn {
        items(files, key = { it.id }) { file ->
            val isDone = file.state == SavedFile.State.DONE
            ListItem(
                headlineContent = { Text(file.name) },
                leadingContent = {
                    Icon(painterResource(if (file.isBook) R.drawable.ic_book else R.drawable.ic_file), null, tint = MaterialTheme.colorScheme.primary)
                },
                supportingContent = {
                    Column {
                        Text(stateText(file), color = if (file.state == SavedFile.State.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (file.state == SavedFile.State.RUNNING) {
                            val line = Modifier.fillMaxWidth().padding(top = 6.dp)
                            if (file.size > 0) LinearProgressIndicator({ file.done / file.size.toFloat() }, line) else LinearProgressIndicator(line)
                        }
                    }
                },
                trailingContent = {
                    if (isDone) BarButton(R.drawable.ic_delete, R.string.delete) { onRemove(file) }
                    else BarButton(R.drawable.ic_close, R.string.cancel) { onRemove(file) }
                },
                modifier = Modifier.animateItem().clickable(enabled = isDone, role = Role.Button) { onOpen(file) },
            )
        }
    }
}

@Composable
private fun stateText(file: SavedFile): String {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    return when (file.state) {
        SavedFile.State.DONE -> size(maxOf(file.size, file.done))
        SavedFile.State.FAILED -> stringResource(R.string.file_failed)
        SavedFile.State.WAITING -> stringResource(R.string.file_waiting)
        SavedFile.State.RUNNING ->
            if (file.size > 0) stringResource(R.string.file_running, size(file.done), size(file.size)) else size(file.done)
    }
}

/** Sites can offer files without being asked, so nothing is saved before the reader agrees. */
@Composable
fun FileOfferDialog(offer: FileOffer, onDecide: (Boolean) -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { onDecide(false) },
        icon = { Icon(painterResource(R.drawable.ic_download), null) },
        title = { Text(stringResource(if (offer.canBeSaved) R.string.save_file else R.string.file_cannot_be_saved)) },
        text = {
            Text(
                if (!offer.canBeSaved) stringResource(R.string.file_cannot_be_saved_text)
                else if (offer.size > 0) "${offer.name}\n${Formatter.formatShortFileSize(context, offer.size)}" else offer.name,
            )
        },
        confirmButton = {
            TextButton({
                if (offer.canBeSaved) Toast.makeText(context, R.string.file_started, Toast.LENGTH_LONG).show()
                onDecide(true)
            }) { Text(stringResource(if (offer.canBeSaved) R.string.save else R.string.close)) }
        },
        dismissButton = if (offer.canBeSaved) ({ TextButton({ onDecide(false) }) { Text(stringResource(R.string.cancel)) } }) else null,
    )
}
