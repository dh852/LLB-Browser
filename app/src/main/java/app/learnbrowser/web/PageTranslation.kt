package app.learnbrowser.web

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.ai.LanguagePair
import app.learnbrowser.aloud.languageOf
import app.learnbrowser.data.Language
import app.learnbrowser.data.QuickTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Texts of the page with the numbers of the lines they come from. */
class PageTexts(val ids: String, val texts: List<String>)

/** What the page says about its language and some of its text. */
class PageSample(val text: String, val language: Language?)

/** A page whose text can be replaced by a translation. */
interface TranslatedPage {
    /** Whether the user can see the page now. */
    val isWatched: Boolean

    /** Null when the page has no text yet. */
    suspend fun startTranslation(native: Language): PageSample?

    /** Nothing in it when all is translated, or null when another page was opened. */
    suspend fun nextTexts(): PageTexts?
    fun putTexts(ids: String, texts: List<String?>)
    fun showOriginal()
}

/**
 * Translates one page as a whole, on the phone. What is on the screen comes first. Later it looks
 * for text that the page adds. Another page in the same tab is shown as it is.
 */
class PageTranslation(
    private val scope: CoroutineScope,
    private val page: TranslatedPage,
    private val translator: QuickTranslator,
    private val likely: () -> List<Language>,
    private val native: Language,
    private val onProblem: (Problem) -> Unit,
) {
    enum class State { OFF, WORKING, DONE }
    enum class Problem { NOTHING, ALREADY_NATIVE, FAILED }

    var state by mutableStateOf(State.OFF)
        private set
    private var job: Job? = null

    fun start() {
        job?.cancel()
        state = State.WORKING
        job = scope.launch {
            val problem = try {
                translate()
            } catch (_: TimeoutCancellationException) {
                Problem.FAILED
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("PageTranslation", e)
                Problem.FAILED
            }
            state = State.OFF
            if (problem != null) {
                page.showOriginal()
                onProblem(problem)
            }
        }
    }

    fun showOriginal() {
        cancel()
        page.showOriginal()
    }

    /** The page is gone. */
    fun cancel() {
        job?.cancel()
        state = State.OFF
    }

    /** Waits until all the text is translated; false when that did not work. */
    suspend fun finish(): Boolean {
        while (state == State.WORKING) delay(200)
        return state == State.DONE
    }

    private suspend fun translate(): Problem? {
        val sample = page.startTranslation(native) ?: return Problem.NOTHING
        if (sample.text.isBlank()) return Problem.NOTHING
        val source = languageOf(sample.text, sample.language, likely())
        if (source.code == native.code) return Problem.ALREADY_NATIVE
        val pair = LanguagePair(source, native)
        // The language pack may have to be downloaded first; without a connection that never ends.
        withTimeout(PREPARE_MS) { translator.prepare(pair) }
        while (true) {
            // Nothing to see, so nothing to look for.
            if (state == State.DONE && !page.isWatched) {
                delay(LOOK_MS)
                continue
            }
            val next = page.nextTexts() ?: return null
            if (next.ids.isEmpty()) {
                state = State.DONE
                delay(LOOK_MS)
                continue
            }
            page.putTexts(next.ids, next.texts.map { text ->
                // Some of the page may be in the native language already.
                if (languageOf(text, source, likely()).code == native.code) null else translator.translate(text, pair)
            })
        }
    }

    private companion object {
        const val PREPARE_MS = 180_000L
        const val LOOK_MS = 1_500L
    }
}
