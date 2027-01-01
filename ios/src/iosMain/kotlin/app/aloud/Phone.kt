package app.learnbrowser.aloud

import android.content.Context
import android.net.Uri
import app.learnbrowser.data.AudioRoom
import app.learnbrowser.data.Language
import app.learnbrowser.data.wavOf
import java.io.File
import kotlinx.cinterop.get
import kotlinx.cinterop.pointed
import kotlinx.cinterop.value
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechUtterance
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import shim.toNSData

/** Where the sound goes. */
fun interface Output {
    /** Returns when the sound has ended. Cancelling stops it at once. [onPosition] gets the sample being heard. */
    suspend fun play(sound: Sound, from: Int, speed: Float, onPosition: (Int) -> Unit)
}

/** Plays with another speed, but the same height of the voice. */
object PhoneOutput : Output {
    override suspend fun play(sound: Sound, from: Int, speed: Float, onPosition: (Int) -> Unit) {
        if (from >= sound.samples.size) return
        AudioRoom.open()
        val player = AVAudioPlayer(data = wavOf(sound.samples.copyOfRange(from, sound.samples.size), sound.rate).toNSData(), error = null)
        player.enableRate = true
        player.rate = speed
        try {
            if (!player.play()) return
            while (player.playing) {
                onPosition(minOf(from + (player.currentTime * sound.rate).toInt(), sound.samples.size))
                delay(40)
            }
        } finally {
            player.stop()
        }
    }
}

/** The speech of the phone, made into sound beforehand, so that pauses, speed and the marks of words work as with other voices. */
class PhoneAloudVoice(@Suppress("UNUSED_PARAMETER") context: Context) : AloudVoice {
    private val oneAtATime = Mutex()
    private var engine: AVSpeechSynthesizer? = null

    override suspend fun make(text: String, language: Language, voice: Int): Sound? = oneAtATime.withLock {
        val speaker = AudioRoom.voiceFor(language) ?: return null
        val done = CompletableDeferred<Unit>()
        val parts = ArrayList<ShortArray>()
        var rate = 0
        withContext(Dispatchers.Main) {
            val engine = engine ?: AVSpeechSynthesizer().also { engine = it }
            engine.writeUtterance(AVSpeechUtterance.speechUtteranceWithString(text).also { it.voice = speaker }) { buffer ->
                val part = buffer as? AVAudioPCMBuffer
                val count = part?.frameLength?.toInt() ?: 0
                if (part == null || count == 0) {
                    done.complete(Unit)
                    return@writeUtterance
                }
                rate = part.format.sampleRate.toInt()
                val whole = part.int16ChannelData?.get(0)
                val floats = part.floatChannelData?.get(0)
                val wide = part.int32ChannelData?.get(0)
                parts += ShortArray(count) {
                    when {
                        whole != null -> whole[it]
                        floats != null -> (floats[it].coerceIn(-1f, 1f) * 32767).toInt().toShort()
                        wide != null -> (wide[it] shr 16).toShort()
                        else -> 0
                    }
                }
            }
        }
        if (withTimeoutOrNull(20_000L) { done.await() } == null || parts.isEmpty() || rate <= 0) {
            close()
            return null
        }
        val samples = ShortArray(parts.sumOf { it.size })
        var at = 0
        for (part in parts) at += part.size.also { part.copyInto(samples, at) }
        Sound(samples, rate, guessMarks(text, samples.size))
    }

    override fun close() {
        engine?.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        engine = null
    }
}

/** Own voices need sherpa-onnx, which this app does not have yet. The settings do not offer them. */
class OwnVoices(@Suppress("UNUSED_PARAMETER") context: Context) {
    val all = emptyList<OwnVoice>()
    val isAdding = false
    val problem: OwnProblem? = null
    fun folderOf(id: Int) = File("/none/$id")
    suspend fun add(files: List<Uri>, language: Language): OwnVoice? = null
    suspend fun remove(voice: OwnVoice) = Unit
    fun forgetProblem() = Unit
}

class OwnAloudVoice(folder: File, threads: Int) {
    fun speak(text: String, language: Language): Sound? = null
    fun close() = Unit
}

/** Shows the reading on the locked screen, where headphones control it too. */
object AloudService {
    const val BACK = 15f
    const val FORWARD = 30f
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reader: ReadAloud? = null
    private var following: Job? = null
    private var interrupted = false

    fun start(context: Context, reader: ReadAloud) {
        val isFirst = this.reader == null
        this.reader = reader
        if (isFirst) listen()
        following?.cancel()
        following = scope.launch { reader.state.collect(::show) }
    }

    private fun listen() {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        fun on(command: platform.MediaPlayer.MPRemoteCommand, action: (ReadAloud) -> Unit) {
            command.addTargetWithHandler { reader?.let(action); MPRemoteCommandHandlerStatusSuccess }
        }
        on(center.playCommand) { it.play() }
        on(center.pauseCommand) { it.pause() }
        on(center.togglePlayPauseCommand) { it.toggle() }
        center.skipBackwardCommand.preferredIntervals = listOf(BACK.toDouble())
        center.skipForwardCommand.preferredIntervals = listOf(FORWARD.toDouble())
        on(center.skipBackwardCommand) { it.skip(-BACK) }
        on(center.skipForwardCommand) { it.skip(FORWARD) }
        center.changePlaybackPositionCommand.addTargetWithHandler { event ->
            (event as? MPChangePlaybackPositionCommandEvent)?.let { reader?.goTo(it.positionTime.toFloat()) }
            MPRemoteCommandHandlerStatusSuccess
        }
        val news = NSNotificationCenter.defaultCenter
        news.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { note ->
            val isStart = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.intValue == 1
            if (isStart && reader?.state?.value?.isPlaying == true) { reader?.pause(); interrupted = true }
            else if (!isStart && interrupted) { interrupted = false; reader?.play() }
        }
        news.addObserverForName(AVAudioSessionRouteChangeNotification, null, NSOperationQueue.mainQueue) { note ->
            // The headphones were pulled out.
            if ((note?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.intValue == 2) reader?.pause()
        }
    }

    private fun show(state: AloudState?) {
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = state?.let {
            mapOf(
                MPMediaItemPropertyTitle to it.title, MPMediaItemPropertyPlaybackDuration to it.length.toDouble(),
                MPNowPlayingInfoPropertyElapsedPlaybackTime to it.position.toDouble(), MPNowPlayingInfoPropertyPlaybackRate to if (it.isPlaying) 1.0 else 0.0,
            )
        }
    }
}
