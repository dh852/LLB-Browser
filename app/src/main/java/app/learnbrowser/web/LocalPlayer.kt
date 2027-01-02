package app.learnbrowser.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import app.learnbrowser.PlayerModel
import app.learnbrowser.files.Entry
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileInputStream
import java.security.SecureRandom
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Plays a video or a sound of the phone. The picture is drawn by the app, which knows many more kinds of files than a page does,
 * and over it lies a page without a background: player.js has all the buttons and subtitles there and takes this player for a usual video.
 * @param beside files with subtitles that lie next to this one
 */
@OptIn(UnstableApi::class)
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class LocalPlayer(
    context: Context, private val entry: Entry, private val beside: List<Entry>, target: String?, private val model: PlayerModel, private val onProblem: (Problem) -> Unit,
) : FrameLayout(context), Player.Listener {
    enum class Problem { NOT_PLAYED, NO_SOUND }

    private val player = ExoPlayer.Builder(
        context, DefaultRenderersFactory(context).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true),
        DefaultMediaSourceFactory(context, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)),
    ).setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(if (entry.isSound) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true).build()
    private val picture = TextureView(context)
    private val page = WebView(context)
    private var tell: ((JSONObject) -> Unit)? = null
    private val waiting = mutableListOf<JSONObject>()
    private var lastSeek = 0
    private var zoom = floatArrayOf(1f, 0f, 0f)
    @Volatile private var isClosed = false
    private val ticking = object : Runnable {
        override fun run() {
            tellState()
            postDelayed(this, 250)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        clipChildren = true
        addView(picture, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Without this height the page would take itself for an empty one and show nothing.
        addView(page, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        openPage()
        player.addListener(this)
        if (!entry.isSound) player.setVideoTextureView(picture)
        // Subtitles are read apart, see FileLines.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .apply { if (target != null) setPreferredAudioLanguage(target) }.build()
        player.setMediaItem(MediaItem.fromUri(entry.address!!))
        player.prepare()
        player.play()
        thread(isDaemon = true, name = "file lines") { readLines() }
    }

    fun pause() = player.pause()

    fun close() {
        isClosed = true
        removeCallbacks(ticking)
        player.release()
        page.destroy()
    }

    private fun openPage() {
        // Other apps and pages cannot know the address, and nothing is really there.
        val address = "http://127.0.0.1/${ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(Locale.ROOT, it) }}/"
        page.setBackgroundColor(Color.TRANSPARENT)
        page.settings.javaScriptEnabled = true
        page.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val isPage = request.url.toString() == address
                return WebResourceResponse("text/html", "utf-8", if (isPage) 200 else 404, if (isPage) "OK" else "No", mapOf("Cache-Control" to "no-store"), (if (isPage) html(entry.name, entry.isSound) else "").byteInputStream())
            }

            // The page has no links, so whatever wants to leave it is a mistake.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        PagePlayer.join(page) { message, isMain, reply ->
            if (isClosed) return@join
            if (message.optString("type") == "media") hear(message, reply) else model.hear(message, isMain, isLocal = true, reply)
        }
        page.loadUrl(address)
    }

    // -- What the page asks.

    private fun hear(message: JSONObject, reply: (JSONObject) -> Unit) {
        when (message.optString("action")) {
            "hello" -> {
                tell = reply
                waiting.forEach(reply)
                waiting.clear()
                tellSounds(player.currentTracks)
                removeCallbacks(ticking)
                ticking.run()
            }
            "play" -> {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.play()
            }
            "pause" -> player.pause()
            "seek" -> {
                lastSeek = message.optInt("number")
                player.seekTo((message.optDouble("time", 0.0) * 1000).toLong().coerceAtLeast(0))
            }
            "speed" -> player.setPlaybackSpeed(message.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 4f))
            "sound" -> sounds(player.currentTracks).getOrNull(message.optInt("index", -1))?.let {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)).build()
            }
            "zoom" -> {
                zoom = floatArrayOf(message.optDouble("scale", 1.0).toFloat().coerceIn(1f, 20f), message.optDouble("x", 0.0).toFloat(), message.optDouble("y", 0.0).toFloat())
                applyZoom()
            }
        }
    }

    // -- What the page is told.

    private fun send(message: JSONObject) {
        if (isClosed) return
        tell?.invoke(message) ?: waiting.add(message)
    }

    private fun tellState() {
        if (tell == null || isClosed) return
        val size = player.videoSize
        send(
            JSONObject().put("type", "media").put("time", player.currentPosition / 1000.0).put("seek", lastSeek)
                .put("duration", if (player.duration == C.TIME_UNSET) 0.0 else player.duration / 1000.0)
                .put("paused", !player.playWhenReady || player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE)
                .put("moves", player.isPlaying).put("ended", player.playbackState == Player.STATE_ENDED)
                .put("speed", player.playbackParameters.speed.toString().toDouble()).put("ready", player.bufferedPosition / 1000.0)
                .put("width", (size.width * size.pixelWidthHeightRatio).roundToInt()).put("height", size.height),
        )
    }

    private fun sounds(tracks: Tracks) = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }

    private fun tellSounds(tracks: Tracks) {
        val list = JSONArray()
        for (group in sounds(tracks)) {
            val format = group.getTrackFormat(0)
            list.put(JSONObject().put("language", format.language.orEmpty()).put("name", format.label.orEmpty()).put("isOn", group.isSelected))
        }
        send(JSONObject().put("type", "sounds").put("sounds", list))
    }

    override fun onEvents(player: Player, events: Player.Events) = tellState()

    override fun onVideoSizeChanged(size: VideoSize) = requestLayout()

    override fun onTracksChanged(tracks: Tracks) {
        if (tracks.isEmpty) return
        tellSounds(tracks)
        fun isLost(type: Int) = tracks.containsType(type) && !tracks.isTypeSupported(type, true)
        if (!entry.isSound && isLost(C.TRACK_TYPE_VIDEO) || !tracks.containsType(C.TRACK_TYPE_VIDEO) && isLost(C.TRACK_TYPE_AUDIO)) fail() else if (isLost(C.TRACK_TYPE_AUDIO)) onProblem(Problem.NO_SOUND)
    }

    override fun onPlayerError(error: PlaybackException) {
        Log.w("LocalPlayer", error)
        fail()
    }

    private fun fail() {
        player.pause()
        onProblem(Problem.NOT_PLAYED)
    }

    // -- Subtitles of the file itself and of the files beside it.

    private fun readLines() {
        fun put(message: JSONObject) = post { send(message) }
        for (file in beside) try {
            val text = context.contentResolver.openInputStream(file.address ?: continue)?.use { it.readBytes().takeIf { bytes -> bytes.size < 5_000_000 } } ?: continue
            put(JSONObject().put("type", "track").put("key", "beside ${file.name}").put("name", file.name).put("language", languageBetween(entry.name, file.name)).put("text", PlayerModel.decode(text)))
        } catch (e: Exception) {
            Log.w("LocalPlayer", e)
        }
        try {
            context.contentResolver.openFileDescriptor(entry.address ?: return, "r")?.use { file ->
                FileLines(
                    FileInputStream(file.fileDescriptor).channel,
                    { tracks ->
                        for (track in tracks) put(JSONObject().put("type", "track").put("key", "inside ${track.id}").put("name", track.name).put("language", track.language).put("isForced", track.isForced))
                    },
                    { id, lines -> put(JSONObject().put("type", "cues").put("key", "inside $id").put("cues", JSONArray(lines.map { JSONArray(listOf(it.start, it.end, it.text)) }))) },
                    { isClosed },
                ).read()
            }
        } catch (e: Exception) {
            // The film itself may still be fine.
            Log.w("LocalPlayer", e)
        }
        put(JSONObject().put("type", "lines-end"))
    }

    // -- The picture.

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val (w, h) = right - left to bottom - top
        val size = player.videoSize
        if (size.width == 0 || size.height == 0 || w == 0 || h == 0) return
        val shape = size.width * size.pixelWidthHeightRatio / size.height
        val width = minOf(w.toFloat(), h * shape).roundToInt()
        val height = minOf(h.toFloat(), w / shape).roundToInt()
        picture.layout((w - width) / 2, (h - height) / 2, (w + width) / 2, (h + height) / 2)
        applyZoom()
    }

    /** The place is counted in parts of the screen, from the middle. */
    private fun applyZoom() {
        picture.pivotX = picture.width / 2f
        picture.pivotY = picture.height / 2f
        picture.scaleX = zoom[0]
        picture.scaleY = zoom[0]
        picture.translationX = zoom[1] * width
        picture.translationY = zoom[2] * height
    }

    companion object {
        internal fun html(title: String, isSound: Boolean): String {
            val name = title.replace("&", "&amp;").replace("<", "&lt;")
            return """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><title>$name</title>
<style>html,body{margin:0;background:transparent;color:#ddd;font:20px sans-serif;overflow:hidden}p{position:fixed;inset:30% 24px auto;text-align:center;overflow-wrap:anywhere}video{position:fixed;inset:0;width:100%;height:100%}</style>
${if (isSound) "<p>$name</p><audio data-app></audio>" else "<video data-app></video>"}"""
        }

        private val LINES = Regex("\\.(srt|vtt)$", RegexOption.IGNORE_CASE)

        /** Files with subtitles for [entry]: "film.srt" and "film.en.srt" belong to "film.mp4". */
        fun besideOf(entry: Entry, others: List<Entry>): List<Entry> {
            val name = entry.name.substringBeforeLast('.')
            return others.filter { !it.isFolder && LINES.containsMatchIn(it.name) && it.name.startsWith(name, ignoreCase = true) && it.name.getOrNull(name.length)?.isLetterOrDigit() == false }
        }

        /** "en" in "film.en.srt", and nothing if there are only other words. */
        internal fun languageBetween(media: String, lines: String): String =
            Regex("(?:^|[._\\- ])([a-z]{2,3})(?:[-_][A-Za-z]{2,4})?$", RegexOption.IGNORE_CASE)
                .find(lines.substringBeforeLast('.').drop(media.substringBeforeLast('.').length))?.groupValues?.get(1)?.lowercase(Locale.ROOT)
                ?.let { code -> if (code.length == 2) code else Locale.getISOLanguages().firstOrNull { Locale.forLanguageTag(it).isO3Language == code } }.orEmpty()
    }
}
