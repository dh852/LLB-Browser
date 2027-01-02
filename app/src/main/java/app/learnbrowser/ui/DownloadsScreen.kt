package app.learnbrowser.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.data.SavedFile
import app.learnbrowser.files.Area
import app.learnbrowser.files.Entry
import app.learnbrowser.files.FilesModel
import app.learnbrowser.files.Folder
import app.learnbrowser.files.PrivateLock
import app.learnbrowser.files.Sorting
import kotlinx.coroutines.delay

@Composable
fun DownloadsScreen(model: BrowserViewModel, onBack: () -> Unit) {
    val files = model.files
    LaunchedEffect(Unit) {
        while (true) {
            files.refresh()
            delay(5000)
        }
    }
    DisposableEffect(Unit) { onDispose(files::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { files.onHidden() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { files.onShown() }
    if (files.folder.area == Area.PRIVATE && files.hasPin) HiddenFromOthers()
    DownloadsContent(files, onBack)
}

/** Keeps the private folder out of screenshots and of the system's list of recent apps. */
@Composable
private fun HiddenFromOthers() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
internal fun Notices(files: FilesModel) {
    val context = LocalContext.current
    LaunchedEffect(files.notice) {
        val text = when (files.notice ?: return@LaunchedEffect) {
            FilesModel.Notice.SAVED -> R.string.file_saved
            FilesModel.Notice.NOT_SAVED -> R.string.file_not_saved
            FilesModel.Notice.NOT_MOVED -> R.string.not_moved
            FilesModel.Notice.NOT_DELETED -> R.string.not_deleted
            FilesModel.Notice.NAME_TAKEN -> R.string.name_taken
            FilesModel.Notice.NOT_OPENED -> R.string.file_not_opened
            FilesModel.Notice.APP_ELSEWHERE -> R.string.app_elsewhere
        }
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        files.notice = null
    }
}

/** What is being asked about, one thing at a time. */
private sealed interface Ask {
    data object NewFolder : Ask
    data object EmptyTrash : Ask
    data object Pin : Ask
    data object ForgottenPin : Ask
    data class Rename(val entry: Entry) : Ask
    data class Move(val what: List<Entry>) : Ask
    data class Delete(val what: List<Entry>) : Ask
    data class Book(val entry: Entry) : Ask
}

@Composable
fun DownloadsContent(files: FilesModel, onBack: () -> Unit) {
    var ask by remember { mutableStateOf<Ask?>(null) }
    val context = LocalContext.current
    val isLocked = files.folder.area == Area.PRIVATE && !files.isUnlocked && files.search == null

    // Before Android 10 the common folder has to be asked for.
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGiven ->
        if (isGiven) afterPermission?.invoke() else Toast.makeText(context, R.string.device_permission, Toast.LENGTH_LONG).show()
        afterPermission = null
    }
    fun withDevice(action: () -> Unit) {
        if (!files.deviceNeedsPermission) return action()
        afterPermission = action
        permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    @Composable
    fun Actions(what: List<Entry>, onClose: () -> Unit) = EntryActions(files, what, onClose, { ask = it }, ::withDevice)

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.navigationBarsPadding().imePadding()) {
            when {
                files.chosen != null -> ChoosingBar(files) { close -> Actions(files.chosenEntries, close) }
                files.search != null -> SearchBar(files)
                else -> FolderBar(files, isLocked, onBack) { ask = it }
            }
            if (files.isBusy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.working), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AnimatedContent(
                files.folder to isLocked, Modifier.weight(1f), transitionSpec = { fadeIn(Motion.quick()) togetherWith fadeOut(Motion.fade()) }, label = "folder",
            ) { (folder, locked) ->
                if (locked) PinGate(files) { ask = Ask.ForgottenPin }
                // While the old folder fades out, the model already holds the new one.
                else if (folder == files.folder) Entries(files, { ask = it }, ::withDevice) { entry, close -> Actions(listOf(entry), close) }
                else Box(Modifier.fillMaxSize())
            }
        }
    }

    val close = { ask = null }
    when (val now = ask) {
        null -> Unit
        Ask.NewFolder -> NameDialog(R.string.new_folder, R.string.folder_name, R.string.create, onClose = close) { files.createFolder(files.folder, it) }
        Ask.EmptyTrash -> Question(R.string.empty_trash, R.string.empty_trash_text, R.string.empty_trash, close, files::emptyTrash)
        Ask.Pin -> NewPinDialog(close, files::setPin)
        Ask.ForgottenPin -> Question(R.string.pin_forgotten, R.string.pin_reset_text, R.string.pin_reset, close, files::deletePrivate)
        is Ask.Rename -> NameDialog(R.string.rename, R.string.file_name, R.string.rename, now.entry.name, close) { files.rename(now.entry, it) }
        is Ask.Move -> FolderPicker(files, files.folder, now.what, close) { files.move(now.what, it) }
        is Ask.Delete -> Question(
            R.string.delete_forever_question, if (now.what.any { it.folder.area == Area.PRIVATE }) R.string.delete_private_text else R.string.delete_forever_text,
            R.string.delete_forever, close,
        ) { files.delete(now.what) }
        is Ask.Book -> Question(R.string.private_book, R.string.private_book_text, R.string.add, close) { files.openFile(now.entry) }
    }
}

@Composable
private fun Bar(color: Color, onLeave: () -> Unit, isBack: Boolean, middle: @Composable () -> Unit, buttons: @Composable () -> Unit) =
    Surface(color = color) {
        Row(Modifier.statusBarsPadding().fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(if (isBack) R.drawable.ic_back else R.drawable.ic_close, if (isBack) R.string.back else R.string.cancel, onClick = onLeave)
            Box(Modifier.weight(1f).padding(horizontal = 4.dp)) { middle() }
            buttons()
        }
    }

/** The button with three dots and its menu. */
@Composable
private fun More(isEnabled: Boolean = true, items: @Composable (close: () -> Unit) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        BarButton(R.drawable.ic_more, R.string.menu, isEnabled) { isOpen = true }
        DropdownMenu(isOpen, { isOpen = false }) { items { isOpen = false } }
    }
}

@Composable
private fun Item(text: Int, onClose: () -> Unit, icon: Int? = null, onClick: () -> Unit) = DropdownMenuItem(
    { Text(stringResource(text)) }, { onClose(); onClick() }, trailingIcon = icon?.let { { Icon(painterResource(it), null) } },
)

@Composable
private fun FolderBar(files: FilesModel, isLocked: Boolean, onBack: () -> Unit, onAsk: (Ask) -> Unit) = Bar(
    MaterialTheme.colorScheme.surface, onBack, isBack = true,
    { Text(titleOf(files.folder), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge) },
) {
    if (isLocked) return@Bar
    val area = files.folder.area
    if (area == Area.TRASH) {
        if (!files.entries.isNullOrEmpty()) More { close ->
            Item(R.string.choose, close) { files.startChoosing() }
            Item(R.string.empty_trash, close) { onAsk(Ask.EmptyTrash) }
        }
        return@Bar
    }
    BarButton(R.drawable.ic_search, R.string.search_files) { files.look("") }
    var isSorting by remember { mutableStateOf(false) }
    Box {
        More { close ->
            // The Download folder of the phone belongs to all apps; folders are made in the app's own places.
            if (area != Area.DEVICE) Item(R.string.new_folder, close) { onAsk(Ask.NewFolder) }
            Item(R.string.sorting, close) { isSorting = true }
            if (!files.entries.isNullOrEmpty()) Item(R.string.choose, close) { files.startChoosing() }
            if (files.folder == Folder.PRIVATE) {
                Item(if (files.hasPin) R.string.pin_change else R.string.pin_set, close) { onAsk(Ask.Pin) }
                if (files.hasPin) Item(R.string.pin_remove, close) { files.setPin(null) }
            }
            if (area == Area.MAIN) Item(R.string.trash, close) { files.go(Folder.TRASH) }
        }
        DropdownMenu(isSorting, { isSorting = false }) {
            for ((order, name) in listOf(Sorting.DATE to R.string.by_date, Sorting.NAME to R.string.by_name, Sorting.SIZE to R.string.by_size)) {
                Item(name, { isSorting = false }, R.drawable.ic_check.takeIf { order == files.sorting }) { files.sort(order) }
            }
        }
    }
}

@Composable
private fun ChoosingBar(files: FilesModel, actions: @Composable (close: () -> Unit) -> Unit) =
    Bar(MaterialTheme.colorScheme.primaryContainer, { files.back() }, isBack = false, {
        Text("${files.chosen.orEmpty().size}", style = MaterialTheme.typography.titleLarge)
    }) {
        TextButton(files::chooseAll) { Text(stringResource(R.string.choose_all), color = MaterialTheme.colorScheme.onPrimaryContainer) }
        More(isEnabled = files.chosenEntries.isNotEmpty() && !files.isBusy, actions)
    }

@Composable
private fun SearchBar(files: FilesModel) = Bar(MaterialTheme.colorScheme.surface, { files.look(null) }, isBack = true, {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        files.search.orEmpty(), files::look, Modifier.fillMaxWidth().focusRequester(focus), placeholder = { Text(stringResource(R.string.search_files)) },
        singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}) {
    if (!files.search.isNullOrEmpty()) BarButton(R.drawable.ic_close, R.string.cancel) { files.look("") }
}

/** What can be done with one entry or with all chosen ones. */
@Composable
private fun EntryActions(files: FilesModel, what: List<Entry>, onClose: () -> Unit, onAsk: (Ask) -> Unit, withDevice: (() -> Unit) -> Unit) {
    if (what.all { it.folder.area == Area.TRASH }) {
        Item(R.string.restore, onClose) { files.restore(what) }
        Item(R.string.delete_forever, onClose) { onAsk(Ask.Delete(what)) }
        return
    }
    val isOwn = what.all { it.isOwn }
    if (isOwn) {
        Item(R.string.move, onClose) { onAsk(Ask.Move(what)) }
        // The tree of folders shows the common folder only once it may be used.
        if (files.deviceNeedsPermission && what.any { it.folder.area != Area.DEVICE }) Item(R.string.move_to_device, onClose) { withDevice { files.move(what, Folder.DEVICE) } }
        what.singleOrNull()?.takeIf { it.folder.area != Area.DEVICE }?.let { Item(R.string.rename, onClose) { onAsk(Ask.Rename(it)) } }
    }
    what.singleOrNull()?.takeIf { it.isPicture || it.isVideo || it.isSound }?.let { Item(R.string.open_elsewhere, onClose) { files.openElsewhere(it) } }
    if (what.none { it.isFolder }) Item(R.string.share, onClose) { files.share(what) }
    if (!isOwn) Text(
        stringResource(R.string.foreign_file), Modifier.size(width = 260.dp, height = 88.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
    )
    else if (what.any { it.folder.area == Area.PRIVATE }) Item(R.string.delete_forever, onClose) { onAsk(Ask.Delete(what)) }
    else Item(R.string.move_to_trash, onClose) { files.moveToTrash(what) }
}

@Composable
private fun Entries(
    files: FilesModel, onAsk: (Ask) -> Unit, withDevice: (() -> Unit) -> Unit, actions: @Composable (Entry, close: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val folder = files.folder
    val entries = files.entries ?: return Box(Modifier.fillMaxSize())
    val isSearch = files.search != null
    val isHome = folder == Folder.MAIN && !isSearch
    val chosen = files.chosen
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (isHome) {
            items(files.loading, key = { "load ${it.isOld} ${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { LoadingRow(it, { files.stop(it) }, { files.retry(it) }, Modifier.animateItem()) }
            if (chosen == null) {
                item(key = "device") {
                    FileTile(
                        stringResource(R.string.device_downloads), files.deviceTile?.let { things(it.count) }.orEmpty(), Modifier.animateItem(), isFresh = files.isFresh(Entry(Folder.DEVICE, "", true)),
                        onClick = { withDevice { files.go(Folder.DEVICE) } },
                    ) { FolderFace(files.deviceTile?.inside.orEmpty(), R.drawable.ic_download) }
                }
                item(key = "private") {
                    FileTile(stringResource(R.string.private_files), "", Modifier.animateItem(), onClick = { files.go(Folder.PRIVATE) }) {
                        IconFace(if (files.hasPin) R.drawable.ic_lock else R.drawable.ic_lock_open, 48)
                    }
                }
            }
        }
        if (!isSearch && folder == Folder.DEVICE && files.deviceIsPartial) wide("partial") {
            Offer(R.string.device_partial, R.string.show_all_files) {
                val app = Uri.parse("package:${context.packageName}")
                // Some phones have no page for a single app.
                for (page in listOf(Intent(ALL_FILES_OF_APP, app), Intent(ALL_FILES))) try {
                    context.startActivity(page)
                    break
                } catch (_: ActivityNotFoundException) {
                }
            }
        }
        if (!isSearch && folder == Folder.PRIVATE && !files.hasPin) wide("pin") { Offer(R.string.pin_offer, R.string.pin_set) { onAsk(Ask.Pin) } }
        if (folder == Folder.TRASH && entries.isNotEmpty()) wide("trash") { Note(R.string.trash_note) }
        if (entries.isEmpty() && !(isSearch && files.search.isNullOrBlank())) wide("empty") {
            Note(
                when {
                    isSearch -> R.string.nothing_found
                    isHome -> R.string.no_downloads
                    folder == Folder.TRASH -> R.string.trash_empty
                    else -> R.string.folder_empty
                },
            )
        }
        if (isSearch && files.search.isNullOrBlank()) return@LazyVerticalGrid
        items(entries, key = { it.key }) { entry ->
            FileTile(
                entry.name,
                when {
                    isSearch -> titleOf(entry.folder)
                    entry.isFolder -> things(entry.count)
                    else -> Formatter.formatShortFileSize(context, entry.size)
                },
                Modifier.animateItem(),
                isChosen = if (chosen == null || !entry.isOwn) null else entry.key in chosen, isFresh = files.isFresh(entry),
                onClick = {
                    when {
                        chosen != null && !entry.isOwn -> Toast.makeText(context, R.string.foreign_file, Toast.LENGTH_LONG).show()
                        // In the trash a tap must not open what has been thrown away.
                        chosen != null || folder == Folder.TRASH -> files.choose(entry)
                        entry.isFolder -> files.go(entry.place)
                        entry.isBook && entry.folder.area == Area.PRIVATE -> onAsk(Ask.Book(entry))
                        else -> files.openFile(entry)
                    }
                },
                onLongClick = {
                    if (entry.isOwn) files.startChoosing(entry) else Toast.makeText(context, R.string.foreign_file, Toast.LENGTH_LONG).show()
                },
                menu = if (chosen != null) null else ({ More(isEnabled = !files.isBusy) { close -> actions(entry, close) } }),
            ) { if (entry.isFolder) FolderFace(entry.inside) else FileFace(entry) }
        }
    }
}

private const val ALL_FILES_OF_APP = Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
private const val ALL_FILES = Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION

private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) = item(key, { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun things(count: Int) = pluralStringResource(R.plurals.things, count, count)

@Composable
private fun Note(text: Int) = Text(stringResource(text), Modifier.padding(horizontal = 4.dp, vertical = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Offer(text: Int, action: Int, onClick: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
        Button(onClick) { Text(stringResource(action)) }
    }
}

@Composable
private fun PinGate(files: FilesModel, onForgotten: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    val wait = files.pinWait
    LaunchedEffect(wait) {
        files.updateWait()
        if (wait > 0) {
            delay(1000)
            files.updateWait()
        }
    }
    LaunchedEffect(files.pinIsWrong) { if (files.pinIsWrong) pin = "" }
    val canTry = pin.length >= PrivateLock.SHORTEST_PIN && wait == 0
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.pin_closed), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        PinField(pin, R.string.pin, { pin = it; if (it.isNotEmpty()) files.forgetPinProblem() }, isError = files.pinIsWrong) { if (canTry) files.unlock(pin) }
        if (wait > 0) Text(stringResource(R.string.pin_wait, wait), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        else if (files.pinIsWrong) Text(stringResource(R.string.pin_wrong), color = MaterialTheme.colorScheme.error)
        Button({ files.unlock(pin) }, Modifier.fillMaxWidth(), enabled = canTry) { Text(stringResource(R.string.pin_open)) }
        TextButton(onForgotten) { Text(stringResource(R.string.pin_forgotten)) }
    }
}

@Composable
private fun LoadingRow(file: SavedFile, onStop: () -> Unit, onRetry: () -> Unit, modifier: Modifier) = ListItem(
    headlineContent = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    leadingContent = {
        Icon(painterResource(if (Entry.isBook(file.name, file.type)) R.drawable.ic_book else R.drawable.ic_file), null, tint = MaterialTheme.colorScheme.primary)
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
        Row {
            if (file.state == SavedFile.State.FAILED && !file.isOld) BarButton(R.drawable.ic_reload, R.string.retry, onClick = onRetry)
            BarButton(R.drawable.ic_close, R.string.cancel, onClick = onStop)
        }
    },
    modifier = modifier,
)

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
