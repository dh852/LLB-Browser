package app.learnbrowser.files

import android.content.Context
import android.widget.Toast
import app.learnbrowser.R
import app.learnbrowser.data.SavedFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid

/** Says that a file has arrived. */
class DownloadNews(private val context: Context) {
    fun tell(load: Load) {
        // The names of private files are nobody's business.
        val name = if (load.target.area == Area.PRIVATE) context.getString(R.string.private_file) else load.name
        val what = context.getString(if (load.state == SavedFile.State.DONE) R.string.file_done else R.string.file_failed)
        CoroutineScope(Dispatchers.Main).launch { Toast.makeText(context, "$name\n$what", Toast.LENGTH_LONG).show() }
    }
}

/** Asks the system for some time when the app is left while files are loaded. An iPhone gives about half a minute. */
object DownloadService {
    private var telling: Job? = null

    fun start(context: Context) {
        val scope = CoroutineScope(Dispatchers.Main)
        val loader = Loader.of(context)
        if (telling == null) telling = scope.launch { for (load in loader.news) DownloadNews(context).tell(load) }
        scope.launch {
            var task = UIBackgroundTaskInvalid
            task = UIApplication.sharedApplication.beginBackgroundTaskWithExpirationHandler {
                UIApplication.sharedApplication.endBackgroundTask(task)
                task = UIBackgroundTaskInvalid
            }
            delay(500)
            loader.loads.first { loads -> loads.none { it.isActive } }
            if (task != UIBackgroundTaskInvalid) UIApplication.sharedApplication.endBackgroundTask(task)
        }
    }
}
