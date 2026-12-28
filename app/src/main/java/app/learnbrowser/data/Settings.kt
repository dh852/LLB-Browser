package app.learnbrowser.data

import android.content.Context
import androidx.core.content.edit
import app.learnbrowser.ai.Computer
import app.learnbrowser.web.SavedTab
import org.json.JSONArray
import org.json.JSONObject

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Null until the first launch is completed. */
    var target: Language?
        get() = prefs.getString("target", null)?.let(::Language)
        set(value) = prefs.edit { putString("target", value?.code) }

    var native: Language
        get() = prefs.getString("native", null)?.let(::Language) ?: Languages.ofSystem()
        set(value) = prefs.edit { putString("native", value.code) }

    var translateOnTap: Boolean
        get() = prefs.getBoolean("translate_on_tap", false)
        set(value) = prefs.edit { putBoolean("translate_on_tap", value) }

    /** Tabs to reopen after a restart, so a book continues where it was left. */
    val tabs: List<SavedTab>
        get() {
            // Before there were tabs, only the last page was kept.
            val saved = prefs.getString("tabs", null)
                ?: return listOfNotNull(prefs.getString("last_url", null)?.let { SavedTab(it, "") })
            val list = JSONArray(saved)
            return List(list.length()) { list.getJSONObject(it).run { SavedTab(getString("url"), getString("title")) } }
        }
    val currentTab: Int get() = prefs.getInt("current_tab", 0)

    fun saveTabs(tabs: List<SavedTab>, current: Int) = prefs.edit {
        putString("tabs", JSONArray(tabs.map { JSONObject().put("url", it.url).put("title", it.title) }).toString())
        putInt("current_tab", current)
    }

    /** The computer that runs the AI model, or null until it is found. */
    var computer: Computer?
        get() {
            val address = prefs.getString("computer_address", null) ?: return null
            return Computer(address, prefs.getString("computer_model", null).orEmpty())
        }
        set(value) = prefs.edit {
            putString("computer_address", value?.address)
            putString("computer_model", value?.model)
        }
}
