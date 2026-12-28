package app.learnbrowser

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.learnbrowser.ui.App
import app.learnbrowser.ui.AppTheme

class MainActivity : ComponentActivity() {
    private val model: BrowserViewModel by viewModels()
    private var linkToOpen by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) open(intent)
        setContent {
            AppTheme { App(model, linkToOpen, onLinkOpened = { linkToOpen = null }) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) {
        val file = intent.data?.takeIf { it.scheme == "content" }
        if (file != null) model.addBook(file) else linkToOpen = linkFrom(intent)
    }

    private fun linkFrom(intent: Intent): String? =
        intent.dataString?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
}
