package app.learnbrowser.files

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.learnbrowser.data.FileOffer
import app.learnbrowser.data.SavedFile
import app.learnbrowser.shareChooser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the screen of downloads shows and does. */
class FilesModel(
    private val application: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val onBook: (Uri) -> Unit,
    /** Shows a picture, a video or a sound from the list it lies in; false when another app has to do it. */
    private val onShow: (Entry, List<Entry>) -> Boolean = { _, _ -> false },
) {
    enum class Notice { SAVED, NOT_SAVED, NOT_MOVED, NOT_DELETED, NAME_TAKEN, NOT_OPENED, APP_ELSEWHERE }

    private val store = FileStore(application)
    private val loader = Loader.of(application)
    private val lock = PrivateLock(application)
    private val freshFiles = FreshFiles.of(application)
    private var isOpen = false

    /** What the reader has not seen yet. */
    var fresh by mutableStateOf(freshFiles.state.value)
        private set
    private val prefs = application.getSharedPreferences("files", Context.MODE_PRIVATE)

    /** Two moves at once, or a list made in the middle of a move, would show things that are not true. */
    private val turn = Mutex()

    var folder by mutableStateOf(Folder.MAIN)
        private set

    /** Null until the folder has been read. */
    var entries by mutableStateOf<List<Entry>?>(null)
        private set
    private var oldLoads by mutableStateOf(emptyList<SavedFile>())
    private var loads by mutableStateOf(emptyList<Load>())

    /** Files on their way. */
    val loading get() = loads.map { SavedFile(it.id, it.name, it.state, it.done, it.size, it.type) } + oldLoads
    var deviceTile by mutableStateOf<Entry?>(null)
        private set
    var sorting by mutableStateOf(Sorting.entries.firstOrNull { it.name == prefs.getString("sorting", null) } ?: Sorting.DATE)
        private set
    var search by mutableStateOf<String?>(null)
        private set

    /** Keys of the chosen entries; null while nothing is being chosen. */
    var chosen by mutableStateOf<Set<String>?>(null)
        private set
    var isBusy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)

    var hasPin by mutableStateOf(lock.hasPin)
        private set
    var isUnlocked by mutableStateOf(!lock.hasPin)
        private set
    var pinWait by mutableStateOf(0)
        private set
    var pinIsWrong by mutableStateOf(false)
        private set

    val deviceIsPartial get() = store.deviceIsPartial
    val deviceNeedsPermission get() = store.deviceNeedsPermission

    /** Grows with every new folder. */
    var folderVersion by mutableStateOf(0)
        private set

    /** Where the last file was saved; the next one is offered the same place. */
    private var lastTarget: Folder
        get() = prefs.getString("target", null)?.let(Folder::parse) ?: Folder.MAIN
        set(value) = prefs.edit { putString("target", value.toString()) }

    /** The folder may be gone meanwhile, and names from the closed private folder are not shown. */
    val target: Folder
        get() {
            val last = lastTarget
            return when {
                last.area == Area.DEVICE -> if (deviceNeedsPermission) Folder.MAIN else Folder.DEVICE
                last.area == Area.PRIVATE && !isUnlocked -> Folder.PRIVATE
                else -> generateSequence(last) { it.parent }.first(store::exists)
            }
        }

    /** The remembered folder has a new name or place. */
    private fun followTarget(from: Folder, to: Folder) {
        val last = lastTarget
        if (last.isIn(from)) lastTarget = Folder(to.area, to.path + last.path.removePrefix(from.path))
    }

    /** The system installs an app only from the common folder. */
    fun targetFor(offer: FileOffer) =
        if (!deviceNeedsPermission && Entry(Folder.MAIN, offer.name, false, type = offer.type).isApp) Folder.DEVICE else target

    fun save(offer: FileOffer, to: Folder) {
        if (to != targetFor(offer)) lastTarget = to
        if (offer.ready == null) return loader.start(offer, to)
        scope.launch {
            turn.withLock {
                val isSaved = withContext(io) { store.add(offer.ready, offer.name, to) }
                notice = if (isSaved) Notice.SAVED else Notice.NOT_SAVED
                // The picture was here before the reader asked to save it, but it is a download like any other.
                val state = if (isSaved) SavedFile.State.DONE else SavedFile.State.FAILED
                DownloadNews(application).tell(Load(loader.nextId(), offer.url, offer.name, offer.type, offer.userAgent, offer.page, to, state))
            }
        }
    }

    init {
        loader.resume()
        scope.launch { loader.loads.collect { loads = it } }
        scope.launch { loader.ended.collect { refresh() } }
        scope.launch {
            freshFiles.state.collect {
                fresh = it
                // It has come into the list before the eyes of the reader.
                if (isOpen) freshFiles.look()
            }
        }
    }

    /** A folder is as new as what is in it. */
    fun isFresh(entry: Entry) = if (entry.isFolder) fresh.files.any { Folder.parse(it)?.isIn(entry.place) == true } else entry.key in fresh.files

    fun open(at: Folder = Folder.MAIN) {
        isOpen = true
        freshFiles.look()
        folder = at
        entries = null
        search = null
        chosen = null
        scope.launch {
            turn.withLock { withContext(io) { store.cleanUp() } }
            refresh()
        }
    }

    /** The private folder is closed again whenever the reader leaves the downloads. */
    fun close() {
        isOpen = false
        isUnlocked = !hasPin
        if (folder.area == Area.PRIVATE) folder = Folder.MAIN
        entries = null
        search = null
        chosen = null
    }

    suspend fun refresh() = turn.withLock { read() }

    private suspend fun read() {
        val (at, text, order) = Triple(folder, search, sorting)
        val canSeePrivate = isUnlocked
        val isHome = at == Folder.MAIN
        class Found(val loading: List<SavedFile>, val entries: List<Entry>, val device: Entry?)

        val found = withContext(io) {
            store.collect()
            Found(
                store.downloads.all().filter { it.state != SavedFile.State.DONE },
                when {
                    !text.isNullOrBlank() -> order.sort(store.find(text.trim(), canSeePrivate))
                    at.area == Area.PRIVATE && !canSeePrivate -> emptyList()
                    at.area == Area.TRASH -> store.list(at).sortedByDescending { it.folder.name }
                    else -> order.sort(store.list(at))
                },
                if (isHome && !store.deviceNeedsPermission) {
                    val all = Sorting.DATE.sort(store.list(Folder.DEVICE))
                    Entry(Folder.MAIN, "", true, count = all.size, inside = all.preview())
                } else null,
            )
        }
        // Meanwhile the reader may have gone to another folder, and what is private must not stay on the screen.
        if (at != folder || text != search || order != sorting || canSeePrivate != isUnlocked) return
        oldLoads = found.loading
        entries = found.entries
        deviceTile = found.device
        chosen = chosen?.let { keys -> keys intersect found.entries.mapTo(HashSet()) { it.key } }
    }

    private fun show(to: Folder) {
        folder = to
        entries = null
        chosen = null
        scope.launch { refresh() }
    }

    fun go(to: Folder) {
        search = null
        show(to)
    }

    /** False when there is nothing to go back from inside the downloads. */
    fun back(): Boolean {
        when {
            chosen != null -> chosen = null
            search != null -> look(null)
            folder == Folder.MAIN -> return false
            else -> go(folder.parent ?: Folder.MAIN)
        }
        return true
    }

    /** Null closes the search. */
    fun look(text: String?) {
        search = text
        chosen = null
        scope.launch { refresh() }
    }

    fun sort(by: Sorting) {
        sorting = by
        prefs.edit { putString("sorting", by.name) }
        entries = entries?.let(by::sort)
        scope.launch { refresh() }
    }

    fun startChoosing(first: Entry? = null) {
        chosen = setOfNotNull(first?.takeIf { it.isOwn }?.key)
    }

    fun choose(entry: Entry) {
        if (!entry.isOwn) return
        val now = chosen.orEmpty()
        chosen = if (entry.key in now) now - entry.key else now + entry.key
    }

    fun chooseAll() {
        val all = entries.orEmpty().filter { it.isOwn }.mapTo(HashSet()) { it.key }
        chosen = if (chosen == all) emptySet() else all
    }

    val chosenEntries get() = entries.orEmpty().filter { it.key in chosen.orEmpty() }

    /** [action] answers with what it could not do. */
    private fun work(problem: Notice, what: List<Entry> = emptyList(), action: () -> List<Entry>) {
        if (isBusy) return
        isBusy = true
        freshFiles.forget(what.map { it.place })
        scope.launch {
            try {
                turn.withLock {
                    val left = withContext(io) { action() }
                    if (left.isNotEmpty()) notice = problem
                    read()
                }
            } finally {
                isBusy = false
                chosen = null
            }
        }
    }

    fun move(what: List<Entry>, to: Folder) = work(Notice.NOT_MOVED, what) {
        store.move(what, to).also { left -> (what - left.toSet()).filter { it.isFolder }.forEach { followTarget(it.place, to / it.name) } }
    }
    fun moveToTrash(what: List<Entry>) = work(Notice.NOT_DELETED, what) { store.moveToTrash(what) }
    fun restore(what: List<Entry>) = work(Notice.NOT_MOVED) { store.restore(what) }
    fun delete(what: List<Entry>) = work(Notice.NOT_DELETED, what) { store.delete(what) }
    fun emptyTrash() = work(Notice.NOT_DELETED) { store.emptyTrash(); emptyList() }

    fun rename(entry: Entry, name: String) {
        if (name != entry.name) work(Notice.NAME_TAKEN, listOf(entry)) {
            if (!store.rename(entry, name)) return@work listOf(entry)
            if (entry.isFolder) followTarget(entry.place, entry.folder / name)
            emptyList()
        }
    }

    fun createFolder(parent: Folder, name: String, onMade: (Folder) -> Unit = {}) {
        scope.launch {
            turn.withLock {
                val made = withContext(io) { store.createFolder(parent, name) }
                folderVersion++
                if (made == null) notice = Notice.NAME_TAKEN else onMade(made)
                read()
            }
        }
    }

    /** Folders that something can be moved to. */
    suspend fun foldersIn(parent: Folder) = withContext(io) { Sorting.NAME.sort(store.list(parent).filter { it.isFolder }) }

    fun stop(file: SavedFile) {
        if (!file.isOld) return loader.stop(file.id)
        store.downloads.remove(file.id)
        oldLoads = oldLoads - file
    }

    fun retry(file: SavedFile) {
        if (!file.isOld) loader.retry(file.id)
    }

    fun see(entry: Entry) = freshFiles.forget(listOf(entry.place))

    /** Books open in the reader, other files in other apps. */
    fun openFile(entry: Entry) {
        see(entry)
        val address = entry.address ?: run {
            notice = Notice.NOT_OPENED
            return
        }
        when {
            entry.isBook -> onBook(address)
            // Only the system may offer to install an app, and it does so in its own list of files.
            entry.isApp && entry.folder.area != Area.DEVICE -> notice = Notice.APP_ELSEWHERE
            entry.isApp -> if (!start(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))) notice = Notice.NOT_OPENED
            (entry.isPicture || entry.isVideo || entry.isSound) && onShow(entry, entries.orEmpty()) -> Unit
            else -> openElsewhere(entry)
        }
    }

    /** In another app of the phone. */
    fun openElsewhere(entry: Entry) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(entry.address, entry.type.ifEmpty { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (entry.address == null || !start(view)) notice = Notice.NOT_OPENED
    }

    fun share(what: List<Entry>) {
        val files = ArrayList(what.mapNotNull { it.address })
        if (files.isEmpty()) return
        val send = if (files.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, files[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, files)
        send.type = what.map { it.type }.distinct().singleOrNull() ?: "*/*"
        send.clipData = ClipData.newRawUri(null, files[0]).apply { files.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!start(shareChooser(application, send))) notice = Notice.NOT_OPENED
        chosen = null
    }

    private fun start(intent: Intent) = try {
        application.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    fun unlock(pin: String) {
        scope.launch {
            val isRight = withContext(io) { lock.check(pin) }
            pinIsWrong = !isRight
            pinWait = lock.wait
            isUnlocked = isRight
            if (isRight) refresh()
        }
    }

    fun updateWait() {
        pinWait = lock.wait
    }

    fun forgetPinProblem() {
        pinIsWrong = false
    }

    /** Null takes the PIN away. Only for a reader who has the folder open. */
    fun setPin(pin: String?) {
        if (!isUnlocked) return
        scope.launch {
            withContext(io) { if (pin == null) lock.remove() else lock.set(pin) }
            hasPin = pin != null
        }
    }

    /** The only way back into the folder without the PIN: empty. */
    fun deletePrivate() {
        scope.launch {
            turn.withLock {
                val isEmpty = withContext(io) { store.deletePrivate().also { if (it) lock.remove() } }
                if (!isEmpty) notice = Notice.NOT_DELETED
                hasPin = lock.hasPin
                isUnlocked = !hasPin
                pinIsWrong = false
                pinWait = 0
                read()
            }
        }
    }

    private var leftAt: Long? = null

    /** The app went to the background, perhaps only to show a file in another one. */
    fun onHidden() {
        leftAt = clock()
    }

    fun onShown() {
        val away = clock() - (leftAt ?: return)
        leftAt = null
        if (hasPin && isUnlocked && away > OPEN_FOR) {
            isUnlocked = false
            chosen = null
            entries = null
        }
        // The reader may come back from the settings with a new permission.
        scope.launch { refresh() }
    }

    private companion object {
        /** Long enough to look at a file in another app. */
        const val OPEN_FOR = 60_000L
    }
}
