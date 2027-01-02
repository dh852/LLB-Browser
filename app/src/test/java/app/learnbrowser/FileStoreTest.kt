package app.learnbrowser

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.data.Downloads
import app.learnbrowser.files.Area
import app.learnbrowser.files.Entry
import app.learnbrowser.files.FileStore
import app.learnbrowser.files.FilesModel
import app.learnbrowser.files.Folder
import app.learnbrowser.files.FreshFiles
import app.learnbrowser.files.PrivateLock
import app.learnbrowser.files.Sorting
import app.learnbrowser.files.inFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** On Android 9, where the Download folder is a plain folder; the newer way was checked on an emulator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FileStoreTest {
    private val app = ApplicationProvider.getApplicationContext<Application>().also {
        shadowOf(it).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    private val store = FileStore(app)

    /** The provider remembers folders from the test before. */
    @Before
    fun forgetFolders() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        cache.clear()
    }

    private val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
    private val main = File(app.getExternalFilesDir(null), "files").apply { mkdirs() }

    private fun names(folder: Folder) = store.list(folder).map { it.name }.sorted()
    private fun find(folder: Folder, name: String) = store.list(folder).first { it.name == name }
    private fun make(path: String, text: String = path) = File(main, path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test
    fun `files and folders go everywhere and back with what is in them`() {
        make("a.txt", "first")
        make("Books/English/b.epub", "second")
        for (place in listOf(Folder.PRIVATE, Folder.DEVICE)) {
            assertEquals(emptyList<Entry>(), store.move(store.list(Folder.MAIN), place))
            assertEquals(emptyList<String>(), names(Folder.MAIN))
            assertEquals(listOf("Books", "a.txt"), names(place))
            assertEquals(1, find(place, "Books").count)
            assertEquals(emptyList<Entry>(), store.move(store.list(place), Folder.MAIN))
            assertEquals(emptyList<String>(), names(place))
        }
        assertEquals("first", File(main, "a.txt").readText())
        assertEquals("second", File(main, "Books/English/b.epub").readText())
    }

    @Test
    fun `a saved file is new until it is opened, and the dot goes with a look at the list`() {
        FreshFiles.reset()
        make("old.txt")
        val files = FilesModel(app, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, onBook = {})
        store.add("old.txt", Folder.MAIN) { it.writeText("new") }
        store.add("b.txt", Folder.MAIN / "Books") { it.writeText("new") }
        assertTrue(files.fresh.hasDot)
        files.open()
        assertFalse(files.fresh.hasDot)
        fun fresh() = files.entries!!.filter(files::isFresh).map { it.name }.toSet()
        assertEquals(setOf("old (2).txt", "Books"), fresh())
        store.add("c.txt", Folder.MAIN) { it.writeText("new") }
        assertFalse("the reader is looking at the list", files.fresh.hasDot)
        files.see(files.entries!!.first { it.name == "old (2).txt" })
        assertEquals(setOf("Books"), fresh())
        files.close()
        FreshFiles.reset()
        assertEquals("it is remembered", setOf("MAIN/Books/b.txt", "MAIN/c.txt"), FreshFiles.of(app).state.value.files)
    }

    @Test
    fun `nothing is overwritten`() {
        make("a.txt", "old")
        make("Notes/a.txt", "new")
        assertNotNull(store.createFolder(Folder.MAIN, "Empty"))
        assertNull(store.createFolder(Folder.MAIN, "Notes"))
        store.move(store.list(Folder(Area.MAIN, "Notes")), Folder.MAIN)
        assertEquals("old", File(main, "a.txt").readText())
        assertEquals("new", File(main, "a (2).txt").readText())
        assertFalse(store.rename(find(Folder.MAIN, "a (2).txt"), "a.txt"))
        assertTrue(store.rename(find(Folder.MAIN, "a (2).txt"), "b.txt"))
        assertEquals("old", File(main, "a.txt").readText())
    }

    @Test
    fun `a folder does not go into itself`() {
        make("A/B/c.txt")
        val folder = find(Folder.MAIN, "A")
        assertEquals(listOf(folder), store.move(listOf(folder), Folder(Area.MAIN, "A/B")))
        assertEquals(listOf(folder), store.move(listOf(folder), Folder(Area.MAIN, "A")))
        assertTrue(File(main, "A/B/c.txt").exists())
        assertTrue(Folder(Area.MAIN, "AB").isIn(Folder.MAIN) && !Folder(Area.MAIN, "AB").isIn(Folder(Area.MAIN, "A")))
    }

    @Test
    fun `files of other apps are seen but not touched`() {
        val foreign = File(download, "photo.jpg").apply { writeText("not ours") }
        File(download, "Mixed").mkdirs()
        File(download, "Mixed/theirs.txt").writeText("not ours")
        make("ours.txt")
        store.move(store.list(Folder.MAIN), Folder.DEVICE)
        val all = store.list(Folder.DEVICE)
        assertEquals(mapOf("photo.jpg" to false, "Mixed" to false, "ours.txt" to true), all.associate { it.name to it.isOwn })
        val others = all.filter { !it.isOwn }
        assertEquals(others, store.move(others, Folder.MAIN))
        assertEquals(others, store.moveToTrash(others))
        assertEquals(others, store.delete(others))
        assertTrue(foreign.exists() && File(download, "Mixed/theirs.txt").exists())
        assertEquals("not ours", foreign.readText())
        assertEquals(emptyList<Entry>(), store.moveToTrash(all.filter { it.isOwn }))
        assertFalse(File(download, "ours.txt").exists())
    }

    @Test
    fun `the trash remembers where things were`() {
        make("Books/a.epub", "book")
        store.moveToTrash(store.list(Folder(Area.MAIN, "Books")))
        make("b.txt", "text")
        store.moveToTrash(store.list(Folder.MAIN).filter { !it.isFolder })
        assertEquals(listOf("a.epub", "b.txt"), names(Folder.TRASH))
        // Even when the folder is gone in the meantime.
        store.delete(listOf(find(Folder.MAIN, "Books")))
        store.restore(listOf(find(Folder.TRASH, "a.epub")))
        assertEquals("book", File(main, "Books/a.epub").readText())
        assertEquals(listOf("b.txt"), names(Folder.TRASH))
        store.emptyTrash()
        assertEquals(emptyList<String>(), names(Folder.TRASH))
    }

    @Test
    fun `private files never show up in the trash or in a search`() {
        make("secret.txt")
        store.move(store.list(Folder.MAIN), Folder.PRIVATE)
        assertEquals(emptyList<Entry>(), store.find("secret", withPrivate = false))
        assertEquals(1, store.find("SECRET", withPrivate = true).size)
        store.moveToTrash(store.list(Folder.PRIVATE))
        assertEquals(emptyList<String>(), names(Folder.TRASH) + names(Folder.PRIVATE))
    }

    @Test
    fun `folders of the phone are put together from the paths of files`() {
        fun file(path: String, name: String, isOwn: Boolean = true) = path to Entry(Folder(Area.DEVICE, path), name, false, isOwn = isOwn)
        val all = listOf(file("", "a"), file("A", "b"), file("A/B/C", "c", isOwn = false), file("AB", "d"))
        assertEquals(listOf("A", "AB", "a"), inFolder(all, "").map { it.name })
        val folder = inFolder(all, "").first()
        assertEquals(2, folder.count)
        assertFalse(folder.isOwn)
        assertEquals(listOf("B", "b"), inFolder(all, "A").map { it.name })
        assertEquals(listOf("C"), inFolder(all, "A/B").map { it.name })
        assertEquals(Folder(Area.DEVICE, "A/B"), inFolder(all, "A/B").single().folder)
    }

    @Test
    fun `folders come first and names lose what paths cannot hold`() {
        val list = listOf(Entry(Folder.MAIN, "b", false, 1, 5), Entry(Folder.MAIN, "A", false, 9, 1), Entry(Folder.MAIN, "z", true))
        assertEquals(listOf("z", "b", "A"), Sorting.DATE.sort(list).map { it.name })
        assertEquals(listOf("z", "A", "b"), Sorting.NAME.sort(list).map { it.name })
        assertEquals(listOf("z", "A", "b"), Sorting.SIZE.sort(list).map { it.name })
        assertEquals("evil", Entry.cleanName("../ evil "))
        assertNull(Entry.cleanName(" /.. "))
    }

    @Test
    fun `a new name keeps the ending that apps need`() {
        assertEquals("Моя книга.epub", Entry.fileName("Моя книга", "x.epub"))
        assertEquals("a.pdf", Entry.fileName(" a.pdf ", "x.epub"))
        assertEquals("x.epub", Entry.fileName(" ", "x.epub"))
        assertEquals("a b.epub", Entry.fileName("a/b.", "x.epub"))
        assertEquals("a", Entry.fileName("a", "noext"))
    }

    @Test
    fun `the last folder is offered again until it is gone or closed`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        fun model() = FilesModel(app, scope, Dispatchers.Unconfined, onBook = {})
        val offer = Downloads.offer("https://a.com/b.epub", null, null, 0, "", null)
        val model = model()
        assertEquals(Folder.MAIN, model.targetFor(offer))
        val books = store.createFolder(Folder.MAIN, "Books")!!
        val english = store.createFolder(books, "English")!!
        val file = File(app.cacheDir, "b.epub").apply { writeText("b") }
        model.save(offer.copy(ready = file), english)
        assertEquals(listOf("b.epub"), names(english))
        fun told() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.map { it.extras.getString(Notification.EXTRA_TITLE) }
        assertEquals("a file that was here already is told about like any other", listOf("b.epub"), told())
        assertEquals(english, model().targetFor(offer))
        assertEquals("apps can be installed only from there", Folder.DEVICE, model.targetFor(Downloads.offer("https://a.com/b.apk", null, null, 0, "", null)))
        model.rename(find(Folder.MAIN, "Books"), "Книги")
        assertEquals(Folder(Area.MAIN, "Книги/English"), model.target)
        store.delete(store.list(Folder(Area.MAIN, "Книги")))
        assertEquals(Folder(Area.MAIN, "Книги"), model.target)
        val secret = store.createFolder(Folder.PRIVATE, "Secret")!!
        model.save(offer.copy(ready = file), secret)
        assertEquals(secret, model.target)
        assertEquals("the name of a private file is not told", listOf("b.epub", app.getString(R.string.private_file)).sorted(), told().sortedBy { it })
        PrivateLock(app).set("1234")
        assertEquals("its name is not shown while it is closed", Folder.PRIVATE, model().target)
    }

    @Test
    fun `the pin opens the folder and too many wrong ones cost time`() {
        var now = 1_000_000L
        val lock = PrivateLock(app) { now }
        assertFalse(lock.hasPin)
        lock.set("1234")
        assertTrue(lock.hasPin && lock.check("1234") && !lock.check("1235"))
        assertFalse("the pin is not kept", app.getSharedPreferences("private", 0).all.values.any { "1234" in it.toString() })
        lock.check("1234")
        repeat(5) { assertFalse(lock.check("0000")) }
        assertEquals(30, lock.wait)
        assertFalse("not even the right one", lock.check("1234"))
        now += 30_000
        assertFalse(lock.check("0000"))
        assertEquals("the next pause is longer", 60, lock.wait)
        now += 60_000
        assertTrue(lock.check("1234"))
        lock.remove()
        assertFalse(PrivateLock(app).hasPin)
    }
}
