package app.learnbrowser.adblock

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.learnbrowser.R
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.data.SiteStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Free lists of advertising that people all over the world keep up to date. Their order is a part of the saved choice. */
enum class FilterList(val key: String, val address: String, @StringRes val title: Int, @StringRes val note: Int, val counts: Counted) {
    ADS("easylist", "$GITHUB/easylist/easylist/gh-pages/easylist.txt", R.string.filter_ads, R.string.filter_ads_note, Counted.ADS),
    RUSSIAN(
        "ruadlist", "$GITHUB/dimisa-RUAdList/RUAdListCDN/main/lists/ruadlist.ubo.min.txt", R.string.filter_russian, R.string.filter_russian_note, Counted.ADS,
    ),
    TRACKERS("easyprivacy", "$GITHUB/easylist/easylist/gh-pages/easyprivacy.txt", R.string.filter_trackers, R.string.filter_trackers_note, Counted.TRACKERS),
    COOKIES(
        "cookies", "$GITHUB/uBlockOrigin/uAssets/master/thirdparties/easylist/easylist-cookies.txt", R.string.filter_cookies, R.string.filter_cookies_note,
        Counted.ADS,
    ),
}

private const val GITHUB = "https://raw.githubusercontent.com"

enum class Counted { ADS, POPUPS, TRACKERS }

/** Stops advertising by [FilterList]s, which are downloaded and renewed by themselves. */
class AdBlocker(
    context: Context,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val address: (FilterList) -> String = FilterList::address,
    private val now: () -> Long = System::currentTimeMillis,
    /** What the reader has allowed on one site. */
    private val rule: (host: String, SiteAccess) -> Boolean = { _, _ -> false },
) {
    /** One after another, so that two loads never write the same file. */
    private val queue = io.limitedParallelism(1)

    private val prefs = context.getSharedPreferences("adblock", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "filters")

    var isOn by mutableStateOf(prefs.getBoolean("on", true))
        private set
    var stopsPopups by mutableStateOf(prefs.getBoolean("popups", true))
        private set
    var stopsApps by mutableStateOf(prefs.getBoolean("apps", true))
        private set
    var lists by mutableStateOf(FilterList.entries.filter { prefs.getBoolean("list_${it.key}", it != FilterList.COOKIES) }.toSet())
        private set
    val counts = mutableStateMapOf<Counted, Int>().apply { Counted.entries.forEach { put(it, prefs.getInt("count_$it", 0)) } }

    /** When the lists were last renewed, or null. */
    var renewedAt by mutableStateOf(prefs.getLong("renewed", 0).takeIf { it > 0 })
        private set
    var isLoading by mutableStateOf(false)
        private set
    var hasFailed by mutableStateOf(false)
        private set

    @Volatile
    private var engine: FilterEngine? = null
    /** Pages opened at the very start wait a moment for the lists. */
    private var isReady = CountDownLatch(1)
    private var work: Job? = null

    /** Until this call nothing is loaded. */
    fun start() = renew(isForced = false, isSame = true)

    fun turn(on: Boolean) {
        isOn = on
        prefs.edit { putBoolean("on", on) }
        renew(isForced = false)
    }

    fun stopPopups(on: Boolean) {
        stopsPopups = on
        prefs.edit { putBoolean("popups", on) }
    }

    fun stopApps(on: Boolean) {
        stopsApps = on
        prefs.edit { putBoolean("apps", on) }
    }

    fun choose(list: FilterList, on: Boolean) {
        lists = if (on) lists + list else lists - list
        prefs.edit { putBoolean("list_${list.key}", on) }
        renew(isForced = false)
    }

    /** Loads what is missing or old, or with [isForced] everything, and starts to use it. With [isSame] the choice has not changed. */
    fun renew(isForced: Boolean, isSame: Boolean = false) {
        work?.cancel()
        isLoading = false
        if (!isOn) {
            engine = null
            isReady.countDown()
            return
        }
        val wanted = lists
        work = scope.launch {
            // What is there already works while the rest comes.
            if (!isSame || engine == null) build(wanted)
            val time = now()
            val old = wanted.filter { isForced || !fileOf(it).exists() || time - fileOf(it).lastModified() > MAX_AGE_MS }
            hasFailed = false
            if (old.isEmpty()) return@launch
            isLoading = true
            try {
                val loaded = withContext(queue) { old.map { ensureActive(); load(it, time) } }
                hasFailed = false in loaded
                if (true !in loaded) return@launch
                renewedAt = time
                prefs.edit { putLong("renewed", time) }
                build(wanted)
            } finally {
                // A newer load may be running already.
                if (work === coroutineContext.job) isLoading = false
            }
        }
    }

    private suspend fun build(wanted: Set<FilterList>) {
        engine = withContext(queue) {
            val start = SystemClock.elapsedRealtime()
            val builder = FilterEngine.Builder()
            for (list in wanted) {
                try {
                    fileOf(list).takeIf { it.exists() }?.useLines { builder.add(it, list.ordinal) }
                } catch (e: IOException) {
                    Log.w("AdBlocker", e)
                }
            }
            builder.build().also { Log.i("AdBlocker", "${it.size} rules in ${SystemClock.elapsedRealtime() - start} ms") }
        }
        isReady.countDown()
    }

    private fun fileOf(list: FilterList) = File(folder, "${list.key}.txt")

    private fun load(list: FilterList, time: Long): Boolean = try {
        client.newCall(Request.Builder().url(address(list)).build()).execute().use { answer ->
            if (!answer.isSuccessful) return false
            folder.mkdirs()
            val part = File(folder, "${list.key}.part")
            part.outputStream().use { answer.body.byteStream().copyTo(it) }
            // A page of a hotel's Wi-Fi is not a list.
            if (part.useLines { lines -> lines.firstOrNull()?.startsWith("[") != true }) return false
            part.setLastModified(time)
            part.renameTo(fileOf(list))
        }
    } catch (_: IOException) {
        false
    }

    /** On the thread of the page. Tells whether the page should do without this, and counts it. */
    fun stops(url: String, page: String, accept: String?): Boolean {
        if (!isOn || !page.startsWith("http")) return false
        if (engine == null) isReady.await(START_MS, TimeUnit.MILLISECONDS)
        val engine = engine ?: return false
        if (engine.allowsPage(page) || allows(page, SiteAccess.ADS)) return false
        val list = engine.blocks(url, page, Load.guess(url, accept)) ?: return false
        count(FilterList.entries[list].counts)
        return true
    }

    fun allows(page: String, what: SiteAccess): Boolean = rule(SiteStore.hostOf(page), what)

    val isBuilt get() = engine != null

    /** The places of ads on this page are hidden too. */
    fun hides(page: String) = isOn && page.startsWith("http") && !allows(page, SiteAccess.ADS)

    /** A new window that the reader has asked for leads to advertising. */
    fun stopsWindow(url: String, page: String): Boolean = isOn && engine?.blocksPopup(url, page) == true

    /** Rules that hide the rest of the ads on this page. */
    fun hidden(page: String): List<String> = if (hides(page)) engine?.hidden(page).orEmpty() else emptyList()
    fun hidden(page: String, names: List<String>): List<String> = if (hides(page)) engine?.hidden(page, names).orEmpty() else emptyList()

    private val news = Counted.entries.associateWith { AtomicInteger() }
    private val isSaving = AtomicInteger()

    /** Pages stop dozens of requests a second, so they are written down together. */
    fun count(what: Counted) {
        news.getValue(what).incrementAndGet()
        if (isSaving.getAndSet(1) == 1) return
        scope.launch {
            delay(SAVE_MS)
            isSaving.set(0)
            for ((kind, more) in news) counts[kind] = counts.getValue(kind) + more.getAndSet(0)
            prefs.edit { counts.forEach { (kind, count) -> putInt("count_$kind", count) } }
        }
    }

    private companion object {
        const val MAX_AGE_MS = 4 * 24 * 3600_000L
        const val START_MS = 3_000L
        const val SAVE_MS = 700L
        val client by lazy { OkHttpClient.Builder().callTimeout(2, TimeUnit.MINUTES).build() }
    }
}
