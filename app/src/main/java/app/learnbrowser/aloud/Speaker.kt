package app.learnbrowser.aloud

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the sound goes. */
fun interface Output {
    /** Returns when the sound has ended. Cancelling stops it at once. [onPosition] gets the sample being heard. */
    suspend fun play(sound: Sound, from: Int, speed: Float, onPosition: (Int) -> Unit)
}

val SPEECH: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

/** Plays with another speed, but the same height of the voice. */
object PhoneOutput : Output {
    override suspend fun play(sound: Sound, from: Int, speed: Float, onPosition: (Int) -> Unit) {
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sound.rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        // About a second, so that a busy phone does not break the sound.
        val buffer = 2 * AudioTrack.getMinBufferSize(sound.rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(sound.rate)
        val track = AudioTrack.Builder().setAudioAttributes(SPEECH).setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(buffer).build()
        if (speed != 1f) track.playbackParams = track.playbackParams.setSpeed(speed)
        val length = sound.samples.size - from
        try {
            coroutineScope {
                val writer = launch(Dispatchers.IO) { feed(track, sound.samples, from) }
                track.play()
                var last = 0
                var movedAt = SystemClock.elapsedRealtime()
                while (true) {
                    val heard = track.playbackHeadPosition
                    // A little of the silence too, because what was taken from the buffer is not heard at once.
                    if (heard >= length + sound.rate / 10) break
                    onPosition(minOf(from + heard, sound.samples.size))
                    val now = SystemClock.elapsedRealtime()
                    if (heard != last) {
                        last = heard
                        movedAt = now
                    } else if (now - movedAt > STUCK_MS) {
                        // Better to lose the end of a sentence than to be silent for ever.
                        break
                    }
                    delay(STEP_MS)
                }
                writer.cancelAndJoin()
            }
        } finally {
            track.pause()
            track.release()
        }
    }

    /** Silence follows for as long as the track plays: it pushes the end of the sound out of the buffer. */
    private suspend fun feed(track: AudioTrack, samples: ShortArray, from: Int) {
        val silence = ShortArray(track.sampleRate / 10)
        var next = from
        while (true) {
            val count = if (next < samples.size) {
                track.write(samples, next, samples.size - next, AudioTrack.WRITE_NON_BLOCKING).also { if (it > 0) next += it }
            } else {
                track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
            }
            if (count < 0) return
            if (count == 0 || next >= samples.size) delay(STEP_MS)
        }
    }

    private const val STUCK_MS = 3_000L
    private const val STEP_MS = 40L
}
