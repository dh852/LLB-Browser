package app.learnbrowser.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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

/** The folders as a tree, the chosen one filled with colour. [moved] cannot be put into themselves. */
@Composable
internal fun FolderTree(files: FilesModel, chosen: Folder, moved: List<Entry> = emptyList(), modifier: Modifier = Modifier, onChoose: (Folder) -> Unit) {
    fun isOpen(folder: Folder) = folder.area == Area.MAIN || folder.area == Area.PRIVATE && files.isUnlocked
    var expanded by remember { mutableStateOf(generateSequence(chosen) { it.parent }.toSet() + Folder.MAIN) }
    val inside = remember { mutableStateMapOf<Folder, List<Folder>>() }
    val rows = buildList {
        fun add(folder: Folder, depth: Int) {
            add(folder to depth)
            if (folder !in expanded) return
            if (folder == Folder.MAIN) listOfNotNull(Folder.PRIVATE, Folder.DEVICE.takeIf { !files.deviceNeedsPermission }).forEach { add(it, 1) }
            inside[folder]?.forEach { add(it, depth + 1) }
        }
        add(Folder.MAIN, 0)
    }
    // Also for closed folders, to know which of them can be opened. A new folder changes the version.
    LaunchedEffect(rows, files.folderVersion) {
        for ((folder, _) in rows) if (isOpen(folder)) inside[folder] = files.foldersIn(folder).filter { it !in moved }.map { it.place }
    }
    LaunchedEffect(chosen) { expanded = expanded + generateSequence(chosen.parent) { it.parent } + Folder.MAIN }
    // With many folders the remembered one may lie far below.
    val list = rememberLazyListState()
    var isFound by remember { mutableStateOf(false) }
    val place = rows.indexOfFirst { it.first == chosen }
    LaunchedEffect(place) {
        if (isFound || place < 0) return@LaunchedEffect
        isFound = true
        list.scrollToItem((place - 2).coerceAtLeast(0))
    }
    LazyColumn(modifier.fillMaxWidth(), list) {
        items(rows, key = { it.first.toString() }) { (folder, depth) ->
            val isChosen = folder == chosen
            val isExpanded = folder in expanded
            Row(
                Modifier.animateItem().fillMaxWidth().background(if (isChosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .selectable(isChosen, role = Role.RadioButton) {
                        // The first tap chooses and opens, the next ones close and open.
                        expanded = if (isChosen && isExpanded) expanded - folder else expanded + folder
                        onChoose(folder)
                    }.padding(start = 24.dp + 20.dp * depth.coerceAtMost(5), end = 16.dp).heightIn(min = 52.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(
                        when (folder) {
                            Folder.DEVICE -> R.drawable.ic_download
                            Folder.PRIVATE -> R.drawable.ic_lock
                            else -> R.drawable.ic_folder
                        },
                    ),
                    null, tint = MaterialTheme.colorScheme.primary,
                )
                Text(titleOf(folder), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                if (folder == Folder.MAIN || !inside[folder].isNullOrEmpty()) {
                    val turn by animateFloatAsState(if (isExpanded) 180f else 0f, Motion.quick(), label = "turn")
                    Icon(painterResource(R.drawable.ic_expand), null, Modifier.graphicsLayer { rotationZ = turn }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** A sheet from below with the tree of folders. [top] comes before it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaceSheet(
    files: FilesModel, title: Int, start: Folder, action: Int, moved: List<Entry>, onClose: () -> Unit, onDone: (Folder) -> Unit, top: @Composable () -> Unit = {},
) = ModalBottomSheet(onClose, Modifier.statusBarsPadding(), rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    PlaceForm(files, title, start, action, moved, onClose, onDone, top)
}

@Composable
internal fun PlaceForm(
    files: FilesModel, title: Int, start: Folder, action: Int, moved: List<Entry>, onClose: () -> Unit, onDone: (Folder) -> Unit, top: @Composable () -> Unit = {},
) = Column(Modifier.imePadding().navigationBarsPadding()) {
    var folder by remember { mutableStateOf(start) }
    var naming by remember { mutableStateOf(false) }
    Text(stringResource(title), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
    top()
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(stringResource(R.string.place), style = MaterialTheme.typography.titleSmall)
        val canAdd = folder.area == Area.MAIN || folder.area == Area.PRIVATE && files.isUnlocked
        TextButton({ naming = true }, enabled = canAdd) { Text(stringResource(R.string.new_folder)) }
    }
    FolderTree(files, folder, moved, Modifier.weight(1f, fill = false).heightIn(max = 380.dp)) { folder = it }
    Button({ onClose(); onDone(folder) }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) { Text(stringResource(action)) }
    if (naming) NameDialog(R.string.new_folder, R.string.folder_name, R.string.create, onClose = { naming = false }) { name ->
        files.createFolder(folder, name) { folder = it }
    }
}

@Composable
internal fun FolderPicker(files: FilesModel, start: Folder, moved: List<Entry>, onClose: () -> Unit, onPick: (Folder) -> Unit) =
    PlaceSheet(files, R.string.move, if (start.area == Area.DEVICE) Folder.DEVICE else start, R.string.move_here, moved, onClose, onPick)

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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileOfferSheet(offer: FileOffer, files: FilesModel, onDecide: (Folder?, name: String) -> Unit) {
    if (!offer.canBeSaved) return AlertDialog(
        onDismissRequest = { onDecide(null, "") },
        icon = { Icon(painterResource(R.drawable.ic_download), null) },
        title = { Text(stringResource(R.string.file_cannot_be_saved)) },
        text = { Text(stringResource(R.string.file_cannot_be_saved_text)) },
        confirmButton = { TextButton({ onDecide(null, "") }) { Text(stringResource(R.string.close)) } },
    )
    ModalBottomSheet({ onDecide(null, "") }, Modifier.statusBarsPadding(), rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        FileOfferForm(offer, files, onDecide)
    }
}

@Composable
internal fun FileOfferForm(offer: FileOffer, files: FilesModel, onDecide: (Folder?, name: String) -> Unit) {
    val context = LocalContext.current
    var name by remember(offer) { mutableStateOf(offer.name) }
    val start = remember(offer) { files.targetFor(offer) }
    var place by remember { mutableStateOf(start) }
    fun save() {
        if (offer.ready == null) Toast.makeText(context, R.string.file_started, Toast.LENGTH_LONG).show()
        onDecide(place, Entry.fileName(name, offer.name))
    }
    // Without it the file is loaded all the same, only silently.
    val mayTell = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { save() }
    PlaceForm(files, R.string.save_file, start, R.string.save, emptyList(), onClose = {}, onDone = { folder ->
        place = folder
        val isAllowed = Build.VERSION.SDK_INT < 33 || offer.ready != null ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (isAllowed) save() else mayTell.launch(Manifest.permission.POST_NOTIFICATIONS)
    }) {
        OutlinedTextField(
            name, { name = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), label = { Text(stringResource(R.string.name)) }, singleLine = true,
            supportingText = if (offer.size > 0) ({ Text(Formatter.formatShortFileSize(context, offer.size)) }) else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )
    }
}
