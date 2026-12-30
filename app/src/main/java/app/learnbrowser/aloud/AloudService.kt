package app.learnbrowser.aloud

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.learnbrowser.MainActivity
import app.learnbrowser.R
import app.learnbrowser.data.InterfaceLanguage
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the reading alive while the screen is off, and lets headphones and the notification control it. */
class AloudService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession
    private lateinit var focus: AudioFocusRequest
    private lateinit var wakeLock: PowerManager.WakeLock
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var wasPlaying = false
    /** Something else is heard for a moment, such as a call. */
    private var interrupted = false
    private var shownTitle: String? = null
    private var shownLength = 0f

    /** The headphones were pulled out. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { reader?.pause() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        InterfaceLanguage(this).apply()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.read_aloud), NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "aloud").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { reader?.play() }
                override fun onPause() { reader?.pause() }
                override fun onStop() { reader?.pause() }
                override fun onRewind() { reader?.skip(-BACK) }
                override fun onFastForward() { reader?.skip(FORWARD) }
                override fun onSkipToPrevious() { reader?.skip(-BACK) }
                override fun onSkipToNext() { reader?.skip(FORWARD) }
                override fun onSeekTo(pos: Long) { reader?.goTo(pos / 1000f) }
            })
            isActive = true
        }
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(SPEECH).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> if (interrupted) { interrupted = false; reader?.play() }
                    AudioManager.AUDIOFOCUS_LOSS -> { interrupted = false; reader?.pause() }
                    else -> if (reader?.state?.value?.isPlaying == true) { reader?.pause(); interrupted = true }
                }
            }.build()
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:aloud")
            .apply { setReferenceCounted(false) }
        registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            TOGGLE -> reader?.toggle()
            REWIND -> reader?.skip(-BACK)
            SKIP -> reader?.skip(FORWARD)
        }
        val state = reader?.state?.value
        show(notification(state))
        if (state == null) stopSelf() else if (shownTitle == null) scope.launch { reader?.state?.collect(::update) }
        return START_NOT_STICKY
    }

    private fun show(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, notification)
        }
    }

    @SuppressLint("WakelockTimeout") // Books are long; it is released with every pause.
    private fun update(state: AloudState?) {
        if (state == null) return stopSelf()
        val isNew = state.title != shownTitle
        // The length is a guess that gets better while the text is being read.
        if (isNew || abs(state.length - shownLength) > 5) {
            shownLength = state.length
            session.setMetadata(
                MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, state.title)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, (state.length * 1000).toLong()).build(),
            )
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT,
                )
                .setState(if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (state.position * 1000).toLong(), 1f)
                .build(),
        )
        if (state.isPlaying != wasPlaying) {
            wasPlaying = state.isPlaying
            if (state.isPlaying) {
                interrupted = false
                wakeLock.acquire()
                if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) reader?.pause()
            } else {
                wakeLock.release()
            }
            show(notification(state))
        } else if (isNew) {
            show(notification(state))
        }
        shownTitle = state.title
    }

    private fun notification(state: AloudState?): Notification {
        fun action(icon: Int, text: Int, action: String) = Notification.Action.Builder(
            Icon.createWithResource(this, icon), getString(text),
            PendingIntent.getService(this, 0, Intent(this, AloudService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val isPlaying = state?.isPlaying == true
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_headphones)
            .setContentTitle(state?.title.orEmpty())
            .setContentText(getString(R.string.read_aloud))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .addAction(action(R.drawable.ic_back_15, R.string.aloud_back, REWIND))
            .addAction(if (isPlaying) action(R.drawable.ic_pause, R.string.aloud_pause, TOGGLE) else action(R.drawable.ic_play, R.string.aloud_play, TOGGLE))
            .addAction(action(R.drawable.ic_forward_30, R.string.aloud_forward, SKIP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    /** The app was swiped away, so there is no page to read any more. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        reader?.stop()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(unplugged)
        audio.abandonAudioFocusRequest(focus)
        wakeLock.release()
        session.release()
        super.onDestroy()
    }

    companion object {
        const val BACK = 15f
        const val FORWARD = 30f
        private const val CHANNEL = "aloud"
        private const val ID = 7
        private const val TOGGLE = "toggle"
        private const val REWIND = "rewind"
        private const val SKIP = "skip"

        /** The service and the screen live in one process, so it is handed over directly. */
        private var reader: ReadAloud? = null

        /** Call it while the app is on the screen. */
        fun start(context: Context, reader: ReadAloud) {
            this.reader = reader
            context.startForegroundService(Intent(context, AloudService::class.java))
        }
    }
}
