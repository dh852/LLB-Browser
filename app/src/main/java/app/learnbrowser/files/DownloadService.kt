package app.learnbrowser.files

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import androidx.core.app.ServiceCompat
import app.learnbrowser.MainActivity
import app.learnbrowser.R
import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.data.SavedFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/** Keeps the app working while files are loaded, and tells about them in the notifications. */
class DownloadService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private val loader by lazy { Loader.of(this) }
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        InterfaceLanguage(this).apply()
        notifications.createNotificationChannel(NotificationChannel(GOING, getString(R.string.downloads_going), NotificationManager.IMPORTANCE_LOW))
        notifications.createNotificationChannel(NotificationChannel(ENDED, getString(R.string.downloads_ended), NotificationManager.IMPORTANCE_DEFAULT))
        showGoing(loader.loads.value)
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "learnbrowser:download").apply { acquire(LONGEST) }
        scope.launch { for (load in loader.news) showEnded(load) }
        scope.launch {
            loader.loads.collect { loads ->
                if (loads.none { it.isActive }) {
                    // The last ending may still be on its way.
                    kotlinx.coroutines.delay(300)
                    if (loader.loads.value.none { it.isActive }) stopSelf()
                }
            }
        }
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        scope.launch { loader.loads.sample(700).collect { loads -> if (loads.any { it.isActive }) showGoing(loads) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Each start has to be answered with a notification, also when the service is on already.
        showGoing(loader.loads.value)
        if (intent?.action == STOP) loader.stop(intent.getLongExtra(ID, 0))
        return START_NOT_STICKY
    }

    /** Since Android 15 the system limits such work to six hours a day. The rest is loaded when the app is opened again. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        awake?.takeIf { it.isHeld }?.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    /** The names of private files are nobody's business. */
    private fun nameOf(load: Load) = if (load.target.area == Area.PRIVATE) getString(R.string.private_file) else load.name

    private fun showGoing(loads: List<Load>) {
        val active = loads.filter { it.isActive }
        val one = active.singleOrNull()
        val done = active.sumOf { it.done }
        val size = if (active.any { it.size == 0L }) 0 else active.sumOf { it.size }
        fun bytes(count: Long) = Formatter.formatShortFileSize(this, count)
        val builder = Notification.Builder(this, GOING).setSmallIcon(R.drawable.ic_download).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle(one?.let(::nameOf) ?: getString(R.string.files_going, active.size))
            .setContentText(
                when {
                    active.isNotEmpty() && active.all { it.state == SavedFile.State.WAITING } -> getString(R.string.file_waiting)
                    size > 0 -> getString(R.string.file_running, bytes(done), bytes(size))
                    else -> bytes(done)
                },
            )
            .setProgress(100, if (size > 0) (100 * done / size).toInt() else 0, size == 0L)
            .setContentIntent(open(Folder.MAIN, 0))
        if (one != null) {
            val stop = PendingIntent.getService(
                this, one.id.toInt(), Intent(this, DownloadService::class.java).setAction(STOP).putExtra(ID, one.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_close), getString(R.string.cancel), stop).build())
        }
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        try {
            ServiceCompat.startForeground(this, GOING_ID, builder.build(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        } catch (_: IllegalStateException) {
            // The system does not allow it now. The files are loaded as long as the app lives.
        }
    }

    private fun showEnded(load: Load) {
        val isDone = load.state == SavedFile.State.DONE
        val id = ENDED_ID + load.id.toInt()
        notifications.notify(
            id,
            Notification.Builder(this, ENDED).setSmallIcon(if (isDone) R.drawable.ic_check else R.drawable.ic_download).setAutoCancel(true)
                .setContentTitle(nameOf(load)).setContentText(getString(if (isDone) R.string.file_done else R.string.file_failed))
                .setContentIntent(open(if (isDone) load.target else Folder.MAIN, id)).build(),
        )
    }

    private fun open(folder: Folder, code: Int) = PendingIntent.getActivity(
        this, code, Intent(this, MainActivity::class.java).setAction(MainActivity.OPEN_DOWNLOADS).putExtra(MainActivity.FOLDER, folder.toString()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val GOING = "downloads"
        private const val ENDED = "downloads-ended"
        private const val GOING_ID = 20
        private const val ENDED_ID = 1000
        private const val STOP = "stop"
        private const val ID = "id"
        private const val LONGEST = 6 * 3600 * 1000L

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, DownloadService::class.java))
            } catch (_: IllegalStateException) {
                // From the background it is not allowed; the files are loaded as long as the app lives.
            }
        }
    }
}
