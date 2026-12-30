package app.learnbrowser.aloud

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
        // Twice what speed 1 needs, because a quicker one takes the sound out sooner.
        val buffer = 2 * AudioTrack.getMinBufferSize(sound.rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(sound.rate / 5)
        val track = AudioTrack.Builder().setAudioAttributes(SPEECH).setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(buffer).build()
        try {
            if (speed != 1f) track.playbackParams = track.playbackParams.setSpeed(speed)
            track.play()
            val length = sound.samples.size - from
            // Silence behind the sound pushes its end out of the buffer.
            val silence = ShortArray(track.bufferSizeInFrames)
            var written = 0
            var quiet = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                withContext(Dispatchers.IO) {
                    if (written < length) {
                        val count = track.write(sound.samples, from + written, length - written, AudioTrack.WRITE_NON_BLOCKING)
                        if (count > 0) written += count
                    }
                    if (written >= length && quiet < silence.size) {
                        val count = track.write(silence, quiet, silence.size - quiet, AudioTrack.WRITE_NON_BLOCKING)
                        if (count > 0) quiet += count
                    }
                }
                val heard = track.playbackHeadPosition
                // A little of the silence too, because what was taken from the buffer is not heard at once.
                if (heard >= length + sound.rate / 10) return
                onPosition(minOf(from + heard, sound.samples.size))
                delay(STEP_MS)
            }
        } finally {
            track.pause()
            track.release()
        }
    }

    private const val STEP_MS = 40L
}
