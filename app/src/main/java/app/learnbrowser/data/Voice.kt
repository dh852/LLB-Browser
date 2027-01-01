package app.learnbrowser.data

import android.content.Context
import android.speech.tts.TextToSpeech
import android.widget.Toast
import app.learnbrowser.R
import java.util.Locale

/** Reads words aloud. */
interface Voice {
    /** With [isAsked] false the app speaks by itself, so it does not complain when there is no voice. */
    fun say(text: String, language: Language, isAsked: Boolean = true)

    /** What is not heard yet is not needed any more. */
    fun forget() = Unit

    /** Nothing may be heard now: the microphone is on. */
    fun stop() = forget()

    /** The text that was asked for and is not heard yet. Can be observed by the screen. */
    val making: String? get() = null

    /** The reader is about to look up words. */
    fun warmUp(language: Language) = Unit

    /** The reader sees this text and may ask to say it. */
    fun prepare(text: String, language: Language) = Unit

    /** The voice of the phone, whatever voice is chosen. */
    fun sayByPhone(text: String, language: Language) = say(text, language)
    fun close()
}

/** The speech of the phone itself: free, and works offline once the voice is on the phone. */
class PhoneVoice(private val context: Context) : Voice {
    private var engine: TextToSpeech? = null
    private var ready = false

    /** Asked for while the engine was still starting. */
    private var waiting: Triple<String, Language, Boolean>? = null

    override fun say(text: String, language: Language, isAsked: Boolean) {
        if (ready) return speak(text, language, isAsked)
        waiting = Triple(text, language, isAsked)
        if (engine == null) engine = TextToSpeech(context, ::started)
    }

    override fun forget() {
        waiting = null
    }

    override fun stop() {
        forget()
        engine?.stop()
    }

    private fun started(status: Int) {
        val asked = waiting
        waiting = null
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            asked?.let { (text, language, isAsked) -> speak(text, language, isAsked) }
        } else {
            // Forgotten, so that the next press tries again.
            engine?.shutdown()
            engine = null
            asked?.let { (_, language, isAsked) -> if (isAsked) complain(language) }
        }
    }

    private fun speak(text: String, language: Language, isAsked: Boolean) {
        val engine = engine ?: return
        if (engine.setLanguage(localeOf(language)) < TextToSpeech.LANG_AVAILABLE) {
            if (isAsked) complain(language)
            return
        }
        val result = engine.speak(spoken(text, language), TextToSpeech.QUEUE_FLUSH, null, "word")
        if (result != TextToSpeech.SUCCESS && isAsked) complain(language)
    }

    private fun complain(language: Language) =
        Toast.makeText(context, context.getString(R.string.no_voice, language.displayName()), Toast.LENGTH_LONG).show()

    override fun close() {
        engine?.shutdown()
        engine = null
        ready = false
    }

    internal companion object {
        fun localeOf(language: Language): Locale = Locale.forLanguageTag(
            when (language.code) {
                "no" -> "nb"
                "tl" -> "fil"
                else -> language.code
            },
        )

        /** Dictionary shorthand is read in full. */
        fun spoken(text: String, language: Language) = if (language.code != "en") text else text
            .replace(Regex("\\bsth\\b"), "something").replace(Regex("\\bsb\\b"), "somebody")
    }
}
