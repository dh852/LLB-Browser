package app.learnbrowser.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.data.FileOffer
import app.learnbrowser.files.Area
import app.learnbrowser.files.Entry
import app.learnbrowser.files.FilesModel
import app.learnbrowser.files.Folder
import app.learnbrowser.files.PrivateLock

@Composable
internal fun titleOf(folder: Folder) = if (folder.path.isNotEmpty() && folder.area != Area.TRASH) folder.name else stringResource(
    when (folder.area) {
        Area.MAIN -> R.string.downloads
        Area.PRIVATE -> R.string.private_files
        Area.DEVICE -> R.string.device_downloads
        Area.TRASH -> R.string.trash
    },
)

@Composable
internal fun Question(title: Int, text: Int, action: Int, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(title)) },
    text = { Text(stringResource(text)) },
    confirmButton = { TextButton({ onClose(); onYes() }) { Text(stringResource(action)) } },
    dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
)

@Composable
internal fun NameDialog(title: Int, label: Int, action: Int, old: String = "", onClose: () -> Unit, onName: (String) -> Unit) {
    var text by remember { mutableStateOf(old) }
    val name = Entry.cleanName(text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun done() {
        if (name == null) return
        onClose()
        onName(name)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(label)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() },
            )
        },
        confirmButton = { TextButton(::done, enabled = name != null) { Text(stringResource(action)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** [moved] cannot be put into themselves. */
@Composable
internal fun FolderPicker(files: FilesModel, start: Folder, action: Int, moved: List<Entry> = emptyList(), onClose: () -> Unit, onPick: (Folder) -> Unit) {
    fun isOpen(folder: Folder) = folder.area == Area.MAIN || folder.area == Area.PRIVATE && files.isUnlocked
    var folder by remember { mutableStateOf(start.takeIf(::isOpen) ?: if (start.area == Area.MAIN) Folder.MAIN else start.copy(path = "")) }
    var inside by remember { mutableStateOf(emptyList<Folder>()) }
    var naming by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(folder, version) {
        inside = emptyList()
        if (isOpen(folder)) inside = files.foldersIn(folder).filter { it !in moved }.map { it.place }
    }
    val places = (if (folder == Folder.MAIN) listOfNotNull(Folder.DEVICE.takeIf { !files.deviceNeedsPermission }, Folder.PRIVATE) else emptyList()) + inside
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (folder != Folder.MAIN) BarButton(R.drawable.ic_back, R.string.up_folder) { folder = folder.parent ?: Folder.MAIN }
                Text(titleOf(folder), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
            }
        },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 360.dp)) {
                items(places, key = { it.toString() }) { place ->
                    PlaceRow(
                        when (place) {
                            Folder.DEVICE -> R.drawable.ic_download
                            Folder.PRIVATE -> R.drawable.ic_lock
                            else -> R.drawable.ic_folder
                        },
                        titleOf(place),
                    ) { folder = place }
                }
                if (isOpen(folder)) item { PlaceRow(R.drawable.ic_add, stringResource(R.string.new_folder)) { naming = true } }
            }
        },
        confirmButton = { TextButton({ onClose(); onPick(folder) }) { Text(stringResource(action)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
    if (naming) NameDialog(R.string.new_folder, R.string.folder_name, R.string.create, onClose = { naming = false }) { name ->
        files.createFolder(folder, name) { folder = it; version++ }
    }
}

@Composable
private fun PlaceRow(icon: Int, name: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
}

@Composable
internal fun PinField(value: String, label: Int, onValue: (String) -> Unit, modifier: Modifier = Modifier, isError: Boolean = false, onDone: () -> Unit = {}) =
    OutlinedTextField(
        value, { typed -> onValue(typed.filter { it in '0'..'9' }.take(PrivateLock.LONGEST_PIN)) }, modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) }, singleLine = true, isError = isError, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { onDone() },
    )

@Composable
internal fun NewPinDialog(onClose: () -> Unit, onPin: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val differs = again.length >= pin.length && again != pin && again.isNotEmpty()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.pin_set)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.pin_rules))
                PinField(pin, R.string.pin, { pin = it })
                PinField(again, R.string.pin_repeat, { again = it }, isError = differs)
                if (differs) Text(stringResource(R.string.pin_differ), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({ onClose(); onPin(pin) }, enabled = pin.length >= PrivateLock.SHORTEST_PIN && pin == again) { Text(stringResource(R.string.pin_set)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Sites can offer files without being asked, so nothing is saved before the reader agrees. */
@Composable
fun FileOfferDialog(offer: FileOffer, files: FilesModel, onDecide: (Folder?) -> Unit) {
    val context = LocalContext.current
    var folder by remember(offer) { mutableStateOf(files.targetFor(offer)) }
    var picking by remember { mutableStateOf(false) }
    if (picking) return FolderPicker(files, folder, R.string.save_here, onClose = { picking = false }) { folder = it }
    AlertDialog(
        onDismissRequest = { onDecide(null) },
        icon = { Icon(painterResource(R.drawable.ic_download), null) },
        title = { Text(stringResource(if (offer.canBeSaved) R.string.save_file else R.string.file_cannot_be_saved)) },
        text = {
            if (!offer.canBeSaved) return@AlertDialog Text(stringResource(R.string.file_cannot_be_saved_text))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (offer.size > 0) "${offer.name}\n${Formatter.formatShortFileSize(context, offer.size)}" else offer.name)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.change_folder)) { picking = true }.padding(vertical = 12.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_folder), null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.save_to, titleOf(folder)), Modifier.weight(1f), MaterialTheme.colorScheme.primary)
                    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            TextButton({
                if (offer.canBeSaved) Toast.makeText(context, R.string.file_started, Toast.LENGTH_LONG).show()
                onDecide(folder)
            }) { Text(stringResource(if (offer.canBeSaved) R.string.save else R.string.close)) }
        },
        dismissButton = if (offer.canBeSaved) ({ TextButton({ onDecide(null) }) { Text(stringResource(R.string.cancel)) } }) else null,
    )
}
