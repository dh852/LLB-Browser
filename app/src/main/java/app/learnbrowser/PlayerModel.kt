package app.learnbrowser

import android.app.Application
import android.net.Uri
import android.util.Log
import android.view.View
import android.webkit.WebChromeClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.ai.PageContext
import app.learnbrowser.data.Language
import app.learnbrowser.data.LanguageFinder
import app.learnbrowser.data.QuickTranslator
import app.learnbrowser.data.Settings
import app.learnbrowser.files.Entry
import app.learnbrowser.web.LearningWord
import app.learnbrowser.web.PageText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** The page has taken the whole screen, usually for a video. */
class FullScreen(val view: View, private val callback: WebChromeClient.CustomViewCallback) {
    fun leave() = callback.onCustomViewHidden()
}

/** What the app does for the player, which itself lives in the pages (player.js). */
class PlayerModel(
    private val application: Application, private val scope: CoroutineScope, private val io: CoroutineDispatcher,
    private val settings: Settings, private val translator: QuickTranslator, private val finder: LanguageFinder,
    private val languages: () -> LanguagePair?, private val learning: () -> List<LearningWord>, private val onWord: (PageText) -> Unit, private val onClose: () -> Unit,
) {
    var isOn by mutableStateOf(settings.hasPlayer)
        private set

    /** How many lines of subtitles are shown: none, the original, or the translation too. */
    var lines by mutableStateOf(settings.subtitleLines)
        private set

    var full by mutableStateOf<FullScreen?>(null)

    /** Whether the reader has turned the picture. */
    var isTurned by mutableStateOf(false)

    /** A video or a sound from the downloads. */
    var shown by mutableStateOf<Entry?>(null)

    /** The files of its folder: there may be subtitles among them. */
    var others = emptyList<Entry>()
        private set

    /** The language that is being learned. A film can have several voices. */
    val target get() = languages()?.target?.code

    fun show(entry: Entry, others: List<Entry>) {
        this.others = others
        shown = entry
    }

    /** The player waits for a file with subtitles. */
    var fileWanted by mutableStateOf<((JSONObject) -> Unit)?>(null)
        private set

    /** What has been said until the tapped word; null when the last word came from the text of a page. */
    var context: PageContext? = null
    private var goOn: (() -> Unit)? = null

    fun turnOn(value: Boolean) {
        settings.hasPlayer = value
        isOn = value
    }

    fun showLines(value: Int) {
        settings.subtitleLines = value.coerceIn(0, 2)
        lines = settings.subtitleLines
    }

    /** What the player asks and tells. [isMain] is false for a frame inside of a page. */
    fun hear(message: JSONObject, isMain: Boolean, isLocal: Boolean, reply: (JSONObject) -> Unit) {
        when (message.optString("type")) {
            "setup" -> reply(setup(isLocal))
            "lines" -> showLines(message.optInt("lines"))
            "speed" -> settings.playerSpeed = message.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 4f)
            "turn" -> isTurned = !isTurned
            "close" -> onClose()
            "leave" -> if (isLocal) shown = null
            "word" -> {
                val sentence = message.optString("sentence")
                val text = message.optString("text").take(MAX_WORD)
                if (text.isBlank()) return
                context = PageContext(message.optString("title"), message.optString("heard").takeLast(MAX_HEARD), truncated = true)
                goOn = { reply(JSONObject().put("type", "resume")) }
                onWord(PageText(text, sentence.take(MAX_LINE), placeOf(message, isMain), message.optInt("at").coerceIn(0, sentence.length)))
            }
            "translate" -> scope.launch {
                val texts = message.optJSONArray("texts") ?: JSONArray()
                val lines = List(texts.length().coerceAtMost(MAX_LINES)) { texts.optString(it).take(MAX_LINE) }
                val done = translate(message.optString("language"), message.optString("sample"), lines)
                reply(JSONObject().put("id", message.optInt("id")).putOpt("texts", done?.let(::JSONArray)))
            }
            "file" -> fileWanted = { file -> reply(file.put("id", message.optInt("id"))) }
        }
    }

    /** Where a frame lies on the page is not known, so its words are explained in the middle, unless it has the whole screen. */
    private fun placeOf(message: JSONObject, isMain: Boolean): android.graphics.RectF {
        val rect = message.optJSONObject("rect")
        if (rect == null || !isMain && !message.optBoolean("full")) return android.graphics.RectF(0.4f, 0.45f, 0.6f, 0.5f)
        fun side(name: String) = rect.optDouble(name, 0.5).toFloat().coerceIn(0f, 1f)
        return android.graphics.RectF(side("left"), side("top"), side("right"), side("bottom"))
    }

    private fun setup(isLocal: Boolean): JSONObject {
        val pair = languages()
        val words = learning().flatMap { listOfNotNull(it.word, it.base) }.map { it.lowercase() }.distinct()
        val texts = JSONObject()
        for ((name, text) in TEXTS) texts.put(name, application.getString(text))
        if (isLocal) texts.put("no_subtitles", application.getString(R.string.subtitles_none_in_file))
        return JSONObject().put("type", "setup").put("isOn", (isOn || isLocal) && pair != null).put("lines", lines).put("speed", settings.playerSpeed.toString().toDouble())
            .put("native", pair?.native?.code).put("target", pair?.target?.code).put("ui", application.resources.configuration.locales[0].language)
            .put("words", JSONArray(words)).put("texts", texts).put("fills", isLocal)
    }

    /** The word is understood, so the video goes on. */
    fun goOn() {
        goOn?.invoke()
        goOn = null
    }

    /** Null when it does not work now, for example without a connection the first time. */
    private suspend fun translate(language: String, sample: String, lines: List<String>): List<String>? {
        val pair = languages() ?: return null
        val declared = language.takeIf { it.matches(CODE) }?.let(::Language)
        val source = finder.find(sample.take(MAX_LINE), declared, listOf(pair.target, pair.native)).language
        // Two equal lines help nobody.
        if (source == pair.native) return lines.map { "" }
        return try {
            withTimeout(PREPARE_MS) { translator.prepare(LanguagePair(source, pair.native)) }
            lines.map { translator.translate(it, LanguagePair(source, pair.native)) }
        } catch (_: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PlayerModel", e)
            null
        }
    }

    /** [address] is null when the reader has changed their mind. */
    fun fileChosen(address: Uri?) {
        val answer = fileWanted ?: return
        fileWanted = null
        scope.launch {
            val file = JSONObject()
            if (address != null) try {
                withContext(io) {
                    val resolver = application.contentResolver
                    val bytes = resolver.openInputStream(address)?.use { it.readNBytesUpTo(MAX_FILE) } ?: throw IOException()
                    val name = resolver.query(address, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                    file.put("name", name ?: "").put("text", decode(bytes))
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w("PlayerModel", e)
            }
            answer(file)
        }
    }

    private fun java.io.InputStream.readNBytesUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val count = read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_WORD = 100
        private const val MAX_LINE = 1_000
        private const val MAX_LINES = 40
        private const val MAX_HEARD = 8_000
        private const val MAX_FILE = 5_000_000
        private const val PREPARE_MS = 180_000L
        private val CODE = Regex("[a-z]{2,3}")
        private val TEXTS = mapOf(
            "subtitles" to R.string.player_subtitles, "speed" to R.string.player_speed, "close" to R.string.close_panel, "site_player" to R.string.player_site, "own_player" to R.string.player_own,
            "play" to R.string.player_play, "pause" to R.string.player_pause, "back" to R.string.player_back, "forward" to R.string.player_forward,
            "place" to R.string.player_place, "again" to R.string.player_again, "turn" to R.string.player_turn, "full" to R.string.player_full,
            "off" to R.string.subtitles_off, "one_line" to R.string.subtitles_one, "two_lines" to R.string.subtitles_two,
            "no_subtitles" to R.string.subtitles_none, "not_loaded" to R.string.subtitles_failed, "first_line" to R.string.subtitles_first,
            "second_line" to R.string.subtitles_second, "app_translation" to R.string.subtitles_app, "open_file" to R.string.subtitles_file,
            "automatic" to R.string.subtitles_automatic, "sound_language" to R.string.player_sound, "unknown_language" to R.string.subtitles_unknown, "usual_size" to R.string.player_usual_size,
        )

        /** Old Russian subtitles are often not in UTF-8. */
        internal fun decode(bytes: ByteArray): String = when {
            bytes.size > 1 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16)
            bytes.size > 1 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16)
            else -> try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, Charset.forName("windows-1251"))
            }
        }
    }
}
