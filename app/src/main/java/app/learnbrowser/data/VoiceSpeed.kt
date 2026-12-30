package app.learnbrowser.data

import android.os.SystemClock

/** How many seconds this phone needs with [threads] threads for ten seconds of speech. Below ten it can read without stops. */
data class VoiceSpeed(val threads: Int, val seconds: Float)

/** Tries the natural voice on a piece of a story. [start] gets the number of threads. */
fun measureVoice(
    speaker: Speaker, start: (Int) -> Speaking, clock: () -> Long = SystemClock::elapsedRealtime,
): List<VoiceSpeed> = listOf(2, 4).mapNotNull { threads ->
    val engine = start(threads)
    try {
        // The first sentence is always slower.
        engine.speak("Hello.", speaker)
        val before = clock()
        val speech = engine.speak(STORY, speaker) ?: return@mapNotNull null
        val spent = (clock() - before) / 1000f
        VoiceSpeed(threads, spent / (speech.samples.size.toFloat() / speech.rate) * 10)
    } finally {
        engine.close()
    }
}

private const val STORY = "She closed the door behind her and listened to the rain on the roof. " +
    "The house was quiet, and the lamp by the window was still burning."
