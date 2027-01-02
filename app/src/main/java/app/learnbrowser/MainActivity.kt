package app.learnbrowser

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.files.Folder
import app.learnbrowser.ui.App
import app.learnbrowser.ui.AppTheme

class MainActivity : ComponentActivity() {
    private val model: BrowserViewModel by viewModels()
    private var linkToOpen by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        InterfaceLanguage(this).apply()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            model.startsAtHome = true
            open(intent)
        }
        setContent {
            AppTheme { App(model, linkToOpen, onLinkOpened = { linkToOpen = null }) }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Build.VERSION.SDK_INT < 33) showLanguage()
    }

    /** Older versions of Android do not tell the screens about the language that was chosen in the app. */
    fun showLanguage() {
        InterfaceLanguage(application).apply()
        InterfaceLanguage(this).apply()
        window.decorView.dispatchConfigurationChanged(resources.configuration)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) {
        if (intent.action == OPEN_DOWNLOADS) return model.openDownloads(intent.getStringExtra(FOLDER)?.let(Folder::parse) ?: Folder.MAIN)
        val file = intent.data?.takeIf { it.scheme == "content" }
        if (file != null) return model.addBook(file)
        linkToOpen = linkFrom(intent) ?: return
        model.showPage()
    }

    private fun linkFrom(intent: Intent): String? =
        intent.dataString?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

    companion object {
        /** From the notifications of downloads. */
        const val OPEN_DOWNLOADS = "app.learnbrowser.OPEN_DOWNLOADS"
        const val FOLDER = "folder"
    }
}
