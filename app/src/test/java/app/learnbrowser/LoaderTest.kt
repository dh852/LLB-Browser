package app.learnbrowser

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.data.Downloads
import app.learnbrowser.data.SavedFile
import app.learnbrowser.files.Area
import app.learnbrowser.files.FileStore
import app.learnbrowser.files.Folder
import app.learnbrowser.files.Load
import app.learnbrowser.files.Loader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LoaderTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val server = MockWebServer()
    private val scope = CoroutineScope(Dispatchers.IO)
    private val content = ByteArray(300_000) { (it * 7).toByte() }
    private val main = File(app.getExternalFilesDir(null), "files")
    private val books = Folder(Area.MAIN, "Books")

    @Before fun start() = server.start()

    @After fun stop() {
        scope.cancel()
        server.close()
    }

    private fun loader(pauses: List<Long> = listOf(1, 1)) = Loader(app, FileStore(app), scope, pauses) {}
    private fun offer(path: String = "/story.epub") = Downloads.offer(server.url(path).toString(), null, null, 0, "Agent", "https://site.com/page")
    private fun Loader.end(): Load = runBlocking { withTimeout(20_000) { news.receive() } }
    private fun answer(body: ByteArray = content, code: Int = 200, change: MockResponse.Builder.() -> Unit = {}) =
        server.enqueue(MockResponse.Builder().code(code).body(Buffer().write(body)).apply(change).build())

    @Test
    fun `a file comes to its folder and leaves the list`() {
        answer()
        val loader = loader()
        loader.start(offer(), books)
        assertEquals(SavedFile.State.DONE, loader.end().state)
        assertArrayEquals(content, File(main, "Books/story.epub").readBytes())
        assertEquals(emptyList<Load>(), loader.loads.value)
        val request = server.takeRequest()
        assertEquals("Agent", request.headers["User-Agent"])
        assertEquals("https://site.com/", request.headers["Referer"])
    }

    @Test
    fun `a broken load goes on where it stopped`() {
        server.setDispatcherForRest()
        val loader = loader(List(6) { 1 })
        loader.start(offer(), books)
        assertEquals(SavedFile.State.DONE, loader.end().state)
        assertArrayEquals(content, File(main, "Books/story.epub").readBytes())
    }

    /** Answers like a site that can go on from any place. */
    private fun MockWebServer.setDispatcherForRest() {
        var count = 0
        dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                val from = request.headers["Range"]?.let { Regex("bytes=(\\d+)-").find(it)!!.groupValues[1].toInt() }
                val body = Buffer().write(content, from ?: 0, content.size - (from ?: 0))
                val answer = MockResponse.Builder().code(if (from == null) 200 else 206).addHeader("ETag", "\"1\"").body(body)
                return when (count++) {
                    0 -> answer.onResponseBody(SocketEffect.CloseSocket()).build()
                    1 -> MockResponse.Builder().code(503).build()
                    else -> {
                        if (from != null) assertEquals("\"1\"", request.headers["If-Range"])
                        answer.build()
                    }
                }
            }
        }
    }

    @Test
    fun `what the site refuses has failed and can be tried again`() {
        answer(code = 403)
        val loader = loader()
        loader.start(offer(), Folder.MAIN)
        assertEquals(SavedFile.State.FAILED, loader.end().state)
        val failed = loader.loads.value.single()
        assertEquals("it is still known after a restart", SavedFile.State.FAILED, loader().loads.value.single().state)
        answer()
        loader.retry(failed.id)
        assertEquals(SavedFile.State.DONE, loader.end().state)
        assertTrue(File(main, "story.epub").exists())
    }

    @Test
    fun `after a restart the files are loaded on`() {
        app.getSharedPreferences("loads", 0).edit().putString(
            "list", """[{"id":5,"url":"${server.url("/a.fb2")}","name":"Новая.fb2","type":"","agent":"A","target":"MAIN/Books","failed":false,"size":0}]""",
        ).commit()
        answer()
        val loader = loader()
        loader.resume()
        loader.end()
        assertArrayEquals(content, File(main, "Books/Новая.fb2").readBytes())
    }

    @Test
    fun `a stopped file leaves nothing behind`() {
        answer { throttleBody(1000, 100, java.util.concurrent.TimeUnit.MILLISECONDS) }
        val loader = loader()
        loader.start(offer(), Folder.MAIN)
        server.takeRequest()
        loader.stop(loader.loads.value.single().id)
        assertEquals(emptyList<Load>(), loader.loads.value)
        Thread.sleep(500)
        assertNull(loader.news.tryReceive().getOrNull())
        assertEquals(0, File(app.getExternalFilesDir(null), "loading").listFiles().orEmpty().size)
        assertTrue(!File(main, "story.epub").exists())
    }
}
