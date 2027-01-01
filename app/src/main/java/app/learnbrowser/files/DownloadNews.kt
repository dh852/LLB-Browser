package app.learnbrowser.files

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.learnbrowser.MainActivity
import app.learnbrowser.R
import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.data.SavedFile

/** Tells in the notifications that a file has arrived or failed. */
class DownloadNews(private val context: Context) {
    private val notifications = context.getSystemService(NotificationManager::class.java)

    fun tell(load: Load) {
        InterfaceLanguage(context).apply()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.downloads_ended), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val isDone = load.state == SavedFile.State.DONE
        val id = FIRST_ID + load.id.toInt()
        notifications.notify(
            id,
            Notification.Builder(context, CHANNEL).setSmallIcon(if (isDone) R.drawable.ic_check else R.drawable.ic_download).setAutoCancel(true)
                .setContentTitle(nameOf(load)).setContentText(context.getString(if (isDone) R.string.file_done else R.string.file_failed))
                .setContentIntent(open(if (isDone) load.target else Folder.MAIN, id)).build(),
        )
    }

    /** The names of private files are nobody's business. */
    fun nameOf(load: Load): String = if (load.target.area == Area.PRIVATE) context.getString(R.string.private_file) else load.name

    fun open(folder: Folder, code: Int): PendingIntent = PendingIntent.getActivity(
        context, code, Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_DOWNLOADS).putExtra(MainActivity.FOLDER, folder.toString()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val CHANNEL = "downloads-ended"
        const val FIRST_ID = 1000
    }
}
