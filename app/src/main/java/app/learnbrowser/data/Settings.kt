package app.learnbrowser.data

import android.content.Context
import androidx.core.content.edit
import app.learnbrowser.ai.Away
import app.learnbrowser.ai.Computer
import app.learnbrowser.aloud.SupertonicVoice
import app.learnbrowser.web.SavedTab
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Null until the first launch is completed. */
    var target: Language?
        get() = prefs.getString("target", null)?.let(::Language)
        set(value) = prefs.edit { putString("target", value?.code) }

    var native: Language
        get() = prefs.getString("native", null)?.let(::Language) ?: Languages.ofSystem()
        set(value) = prefs.edit { putString("native", value.code) }

    /** Tabs to reopen after a restart, so a book continues where it was left. */
    val tabs: List<SavedTab>
        get() {
            // Before there were tabs, only the last page was kept.
            val saved = prefs.getString("tabs", null)
                ?: return listOfNotNull(prefs.getString("last_url", null)?.let { SavedTab(it, "") })
            val list = JSONArray(saved)
            // Before each tab had a mode of its own, there was one for all.
            val forAll = prefs.getBoolean("translate_on_tap", false)
            return List(list.length()) { list.getJSONObject(it).run { SavedTab(getString("url"), getString("title"), optBoolean("translates", forAll), optString("key")) } }
        }
    val currentTab: Int get() = prefs.getInt("current_tab", 0)

    fun saveTabs(tabs: List<SavedTab>, current: Int) = prefs.edit {
        putString("tabs", JSONArray(tabs.map { JSONObject().put("url", it.url).put("title", it.title).put("translates", it.translates).put("key", it.key) }).toString())
        putInt("current_tab", current)
    }

    /** The app's own player on the pages. */
    var hasPlayer: Boolean
        get() = prefs.getBoolean("has_player", true)
        set(value) = prefs.edit { putBoolean("has_player", value) }

    /** 0 for no subtitles, 1 for the original, 2 for the original and the translation. */
    var subtitleLines: Int
        get() = prefs.getInt("subtitle_lines", 0)
        set(value) = prefs.edit { putInt("subtitle_lines", value) }

    var playerSpeed: Float
        get() = prefs.getFloat("player_speed", 1f)
        set(value) = prefs.edit { putFloat("player_speed", value) }

    var keepsHistory: Boolean
        get() = prefs.getBoolean("keeps_history", true)
        set(value) = prefs.edit { putBoolean("keeps_history", value) }

    /** Human checks such as Cloudflare's do not pass without cookies of other sites. */
    var foreignCookies: Boolean
        get() = prefs.getBoolean("foreign_cookies", true)
        set(value) = prefs.edit { putBoolean("foreign_cookies", value) }

    /** While a search is typed, its text goes to the search engine, which answers with suggestions. */
    var suggestsSearches: Boolean
        get() = prefs.getBoolean("suggests_searches", true)
        set(value) = prefs.edit { putBoolean("suggests_searches", value) }

    /** Google's list of dangerous sites, which the system checks by itself. */
    var warnsOfDanger: Boolean
        get() = prefs.getBoolean("warns_of_danger", true)
        set(value) = prefs.edit { putBoolean("warns_of_danger", value) }

    /** The natural voice for English, or null for the voice of the phone. */
    var speaker: Speaker?
        get() = prefs.getString("speaker", null)?.let { name -> Speaker.entries.firstOrNull { it.name == name } }
        set(value) = prefs.edit { putString("speaker", value?.name) }

    var aloudSpeed: Float
        get() = prefs.getFloat("aloud_speed", 1f)
        set(value) = prefs.edit { putFloat("aloud_speed", value) }

    /**
     * The number of the natural voice that reads pages in this language, or -1 for the voice of the phone.
     * From [ON_COMPUTER] on they are the [Speaker]s, whose sound the computer makes, and from [OWN] on the voices that the reader has added.
     */
    fun aloudVoice(language: Language) = prefs.getInt(
        "aloud_voice_${language.code}",
        if (language.code == "en" && computer != null) ON_COMPUTER else SupertonicVoice.voicesFor(language).first(),
    )
    fun forgetAloudVoice(language: Language) = prefs.edit { remove("aloud_voice_${language.code}") }
    fun setAloudVoice(language: Language, voice: Int) = prefs.edit { putInt("aloud_voice_${language.code}", voice) }

    /** The way to the computer from outside the home network, or null while the computer has not given it. */
    var away: Away?
        get() = Away(prefs.getString("away_address", null) ?: return null, prefs.getString("away_key", null) ?: return null)
        set(value) = prefs.edit {
            putString("away_address", value?.address)
            putString("away_key", value?.key)
        }

    /** A random name by which the computer knows this phone. */
    val phoneId: String
        get() = prefs.getString("phone_id", null)
            ?: UUID.randomUUID().toString().also { prefs.edit { putString("phone_id", it) } }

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

    companion object {
        const val ON_COMPUTER = 100
        const val OWN = 1000
    }
}
