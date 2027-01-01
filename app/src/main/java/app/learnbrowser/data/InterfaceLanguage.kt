package app.learnbrowser.data

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit

/** The language of the app's own texts. Since Android 13 the system keeps it; for older versions the app does. */
class InterfaceLanguage(private val context: Context) {
    private val prefs = context.getSharedPreferences("interface", Context.MODE_PRIVATE)

    /** Null for the language of the system. */
    val chosen: Language?
        get() = if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.let { Language(it[0].language) }
        } else prefs.getString("language", null)?.let(::Language)

    /** On older versions [apply] is to be called afterwards. */
    fun choose(language: Language?) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                language?.let { LocaleList.forLanguageTags(it.code) } ?: LocaleList.getEmptyLocaleList()
        } else prefs.edit(commit = true) { putString("language", language?.code) }
    }

    /** Gives the texts of [context] the chosen language where the system does not do it. */
    @Suppress("DEPRECATION") // The new way needs a new activity, which would close the incognito tabs.
    fun apply() {
        if (Build.VERSION.SDK_INT >= 33) return
        val locales = chosen?.let { LocaleList.forLanguageTags(it.code) } ?: Resources.getSystem().configuration.locales
        LocaleList.setDefault(locales)
        val resources = context.resources
        if (resources.configuration.locales == locales) return
        resources.updateConfiguration(Configuration(resources.configuration).apply { setLocales(locales) }, resources.displayMetrics)
    }

    companion object {
        /** The languages that the app is translated into. */
        val ALL = listOf(Language("en"), Language("ru"))
    }
}
