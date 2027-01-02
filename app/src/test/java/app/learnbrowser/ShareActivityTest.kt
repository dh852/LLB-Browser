package app.learnbrowser

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.ShareActivity.Companion.sharedFiles
import app.learnbrowser.files.FileStore
import app.learnbrowser.files.Folder
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ShareActivityTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private fun send(vararg files: String) = if (files.size == 1) {
        Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, Uri.parse(files[0]))
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map(Uri::parse)))
    }

    @Test
    fun `shared files get into the downloads`() {
        for (name in listOf("one", "two")) shadowOf(app.contentResolver).registerInputStream(Uri.parse("content://gallery/$name"), ByteArrayInputStream(name.toByteArray()))
        val activity = Robolectric.buildActivity(ShareActivity::class.java, send("content://gallery/one", "content://gallery/two")).setup().get()
        val end = System.currentTimeMillis() + 10_000
        while (!activity.isFinishing && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        assertTrue(activity.isFinishing)
        assertEquals(listOf(3L, 3L), FileStore(app).list(Folder.MAIN).filter { !it.isFolder }.map { it.size })
    }

    @Test
    fun `a shared link opens in the browser and nothing is saved`() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Chapter 13 https://ficbook.net/readfic/1/2#part_content")
        val activity = Robolectric.buildActivity(ShareActivity::class.java, send).create().get()
        assertTrue(activity.isFinishing)
        val next = shadowOf(app).nextStartedActivity
        assertEquals(MainActivity::class.java.name, next.component?.className)
        assertEquals("https://ficbook.net/readfic/1/2#part_content", next.dataString)
        // One entry for each kind, otherwise the phone asks which one is meant.
        for (type in listOf("text/plain", "image/png")) {
            val found = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType(type).setPackage(app.packageName), 0)
            assertEquals(type, 1, found.size)
        }
    }

    @Test
    fun `files of this app cannot be taken out through it`() {
        val evil = send("content://${app.packageName}.files/private/diary.txt", "file:///data/data/${app.packageName}/files/private/diary.txt", "content://0@${app.packageName}.files/x", "content://gallery/1")
        assertEquals(listOf("content://gallery/1"), app.sharedFiles(evil).map { it.toString() })
        assertEquals(emptyList<Uri>(), app.sharedFiles(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "https://a.com/")))
    }
}
