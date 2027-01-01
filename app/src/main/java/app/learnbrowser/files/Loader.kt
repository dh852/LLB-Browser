package app.learnbrowser.files

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import androidx.core.content.edit
import app.learnbrowser.data.FileOffer
import app.learnbrowser.data.SavedFile
import app.learnbrowser.web.Pictures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A file on its way. [version] is how the site names this state of the file, so that a broken load goes on where it stopped. */
data class Load(
    val id: Long, val url: String, val name: String, val type: String, val userAgent: String, val page: String?, val target: Folder,
    val state: SavedFile.State = SavedFile.State.WAITING, val done: Long = 0, val size: Long = 0, val version: String? = null,
) {
    val isActive get() = state == SavedFile.State.RUNNING || state == SavedFile.State.WAITING
}

/**
 * Loads files from sites and puts them where the reader wants them. The app does it itself, because the system's
 * own loader speaks to the reader in its own name. [DownloadService] keeps the app alive meanwhile.
 */
class Loader(
    private val context: Context, private val store: FileStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val pauses: List<Long> = listOf(2, 5, 15, 30, 60, 60).map { it * 1000L },
    private val onWork: () -> Unit = { DownloadService.start(context) },
) {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("loads", Context.MODE_PRIVATE)
    private val parts = File(context.getExternalFilesDir(null) ?: context.filesDir, "loading")
    private val jobs = HashMap<Long, Job>()
    private val calls = ConcurrentHashMap<Long, Call>()
    private val places = Semaphore(AT_ONCE)

    private val list = MutableStateFlow(read())
    val loads: StateFlow<List<Load>> = list

    private val endings = MutableSharedFlow<Load>(extraBufferCapacity = 64)

    /** Files that have arrived or failed. */
    val ended: SharedFlow<Load> = endings

    /** The same for the notifications. A small file is here before the service that tells about it, so they wait for it. */
    val news = Channel<Load>(Channel.UNLIMITED)

    /** Of private tabs. They are not written down. */
    private val cookies = HashMap<Long, String>()

    private fun read(): List<Load> = runCatching {
        val saved = JSONArray(prefs.getString("list", "[]"))
        List(saved.length()) { index ->
            saved.getJSONObject(index).run {
                val id = getLong("id")
                Load(
                    id, getString("url"), getString("name"), getString("type"), getString("agent"), optString("page").ifEmpty { null },
                    Folder.parse(getString("target")) ?: Folder.MAIN, if (getBoolean("failed")) SavedFile.State.FAILED else SavedFile.State.WAITING,
                    part(id).length(), getLong("size"), optString("version").ifEmpty { null },
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun write() = prefs.edit {
        putString(
            "list",
            JSONArray(
                list.value.map {
                    JSONObject().put("id", it.id).put("url", it.url).put("name", it.name).put("type", it.type).put("agent", it.userAgent).put("page", it.page)
                        .put("target", it.target.toString()).put("failed", it.state == SavedFile.State.FAILED).put("size", it.size).put("version", it.version)
                },
            ).toString(),
        )
    }

    private fun part(id: Long) = File(parts, "$id")

    private fun change(id: Long, isWritten: Boolean = true, how: (Load) -> Load) {
        list.update { all -> all.map { if (it.id == id) how(it) else it } }
        if (isWritten) write()
    }

    @Synchronized
    fun nextId(): Long {
        val id = (list.value.maxOfOrNull { it.id } ?: 0).coerceAtLeast(prefs.getLong("last", 0)) + 1
        prefs.edit { putLong("last", id) }
        return id
    }

    @Synchronized
    fun start(offer: FileOffer, target: Folder) {
        val id = nextId()
        offer.cookies?.let { cookies[id] = it }
        list.update { listOf(Load(id, offer.url, offer.name, offer.type, offer.userAgent, offer.page, target, size = offer.size.coerceAtLeast(0))) + it }
        write()
        run(id)
    }

    /** Goes on with what was interrupted when the app was closed. */
    @Synchronized
    fun resume() = list.value.filter { it.isActive && it.id !in jobs }.forEach { run(it.id) }

    @Synchronized
    fun retry(id: Long) {
        if (id in jobs) return
        change(id) { it.copy(state = SavedFile.State.WAITING) }
        run(id)
    }

    @Synchronized
    fun stop(id: Long) {
        val job = jobs.remove(id)
        list.update { all -> all.filter { it.id != id } }
        write()
        scope.launch {
            job?.cancel()
            calls[id]?.cancel()
            job?.join()
            part(id).delete()
        }
    }

    private fun run(id: Long) {
        jobs[id] = scope.launch {
            val isDone = try {
                places.withPermit { load(id) }
            } catch (_: IOException) {
                false
            }
            val load = list.value.firstOrNull { it.id == id } ?: return@launch
            synchronized(this@Loader) { jobs.remove(id) }
            if (isDone) {
                list.update { all -> all.filter { it.id != id } }
                write()
            } else {
                change(id) { it.copy(state = SavedFile.State.FAILED) }
            }
            val end = load.copy(state = if (isDone) SavedFile.State.DONE else SavedFile.State.FAILED)
            news.send(end)
            endings.emit(end)
        }
        onWork()
    }

    private suspend fun load(id: Long): Boolean {
        parts.mkdirs()
        var tries = 0
        while (true) {
            val before = part(id).length()
            try {
                change(id) { it.copy(state = SavedFile.State.RUNNING) }
                val isComplete = request(id)
                if (!isComplete) return false
                val load = list.value.firstOrNull { it.id == id } ?: return false
                return store.receive(part(id), load.name, load.target)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // While something comes in, a bad connection is only slow.
                if (part(id).length() > before) tries = 0
                val pause = pauses.getOrNull(tries++) ?: throw e
                change(id) { it.copy(state = SavedFile.State.WAITING) }
                delay(pause)
            }
        }
    }

    /** False when the site refuses to give the file. */
    private suspend fun request(id: Long): Boolean {
        val load = list.value.firstOrNull { it.id == id } ?: throw CancellationException()
        val file = part(id)
        // Without the version it is not known whether the rest belongs to the same file.
        val from = if (load.version != null) file.length() else 0
        val request = try {
            Request.Builder().url(load.url).header("User-Agent", load.userAgent).header("Accept-Encoding", "identity").apply {
                load.page?.takeIf { it.startsWith("http") }?.let { header("Referer", Pictures.refererFor(it, load.url)) }
                (cookies[id] ?: runCatching { CookieManager.getInstance().getCookie(load.url) }.getOrNull())?.let { header("Cookie", it) }
                if (from > 0) header("Range", "bytes=$from-").header("If-Range", load.version!!)
            }.build()
        } catch (_: IllegalArgumentException) {
            return false
        }
        val call = http.newCall(request)
        calls[id] = call
        try {
            currentCoroutineContext().ensureActive()
            call.execute().use { answer ->
                if (answer.code == 416) {
                    file.delete()
                    change(id) { it.copy(version = null, done = 0) }
                    throw IOException("start again")
                }
                if (answer.code >= 500 || answer.code == 429) throw IOException("answer ${answer.code}")
                if (!answer.isSuccessful) return false
                val isRest = answer.code == 206 && from > 0
                val length = answer.body.contentLength()
                // Weak versions cannot be used to go on.
                val version = answer.header("ETag")?.takeIf { !it.startsWith("W/") } ?: answer.header("Last-Modified")
                var done = if (isRest) from else 0
                val size = if (length >= 0) done + length else 0
                change(id) { it.copy(size = size, done = done, version = version) }
                var shown = 0L
                FileOutputStream(file, isRest).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    val source = answer.body.byteStream()
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        currentCoroutineContext().ensureActive()
                        out.write(buffer, 0, count)
                        done += count
                        val now = System.nanoTime() / 1_000_000
                        if (now - shown > 400) {
                            shown = now
                            change(id, isWritten = false) { it.copy(done = done) }
                        }
                    }
                }
                if (size > 0 && done != size) throw IOException("not complete")
                return true
            }
        } finally {
            calls.remove(id)
        }
    }

    companion object {
        private const val AT_ONCE = 3

        @SuppressLint("StaticFieldLeak") // Holds only the application.
        private var instance: Loader? = null

        /** One for the screens and the service. */
        @Synchronized
        fun of(context: Context): Loader = instance ?: context.applicationContext.let { Loader(it, FileStore(it)) }.also { instance = it }
    }
}
