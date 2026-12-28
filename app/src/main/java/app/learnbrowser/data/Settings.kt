package app.learnbrowser.data

import android.content.Context
import androidx.core.content.edit
import app.learnbrowser.ai.Computer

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

    /** Page to reopen after a restart, so a book continues where it was left. */
    var lastUrl: String?
        get() = prefs.getString("last_url", null)
        set(value) = prefs.edit { putString("last_url", value) }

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
