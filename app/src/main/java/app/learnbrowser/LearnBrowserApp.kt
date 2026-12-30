package app.learnbrowser

import android.app.Application
import android.content.res.Configuration
import app.learnbrowser.data.InterfaceLanguage

class LearnBrowserApp : Application() {
    override fun onCreate() {
        super.onCreate()
        InterfaceLanguage(this).apply()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        InterfaceLanguage(this).apply()
    }
}
