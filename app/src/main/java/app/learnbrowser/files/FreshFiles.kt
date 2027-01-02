package app.learnbrowser.files

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What has been saved since the reader last looked. A file is new until it is opened, and the button of the downloads
 * has a dot until the list is opened. Files come from several places of the app, so there is one for all of them.
 */
class FreshFiles private constructor(context: Context) {
    data class State(val files: Set<String> = emptySet(), val hasDot: Boolean = false)

    private val prefs = context.getSharedPreferences("fresh", Context.MODE_PRIVATE)
    private val states = MutableStateFlow(State(prefs.getStringSet("files", null).orEmpty().toSet(), prefs.getBoolean("dot", false)))
    val state: StateFlow<State> = states

    @Synchronized
    private fun set(value: State) {
        if (value == states.value) return
        states.value = value
        prefs.edit {
            putStringSet("files", value.files)
            putBoolean("dot", value.hasDot)
        }
    }

    @Synchronized
    fun add(place: Folder) = set(State(states.value.files + place.toString(), hasDot = true))

    /** The list of the downloads has been opened. */
    @Synchronized
    fun look() = set(states.value.copy(hasDot = false))

    /** The reader has opened these files or done something else with them. */
    @Synchronized
    fun forget(places: List<Folder>) =
        set(states.value.run { copy(files = files.filterTo(LinkedHashSet()) { file -> Folder.parse(file)?.let { at -> places.none(at::isIn) } == true }) })

    companion object {
        private var one: FreshFiles? = null

        @Synchronized
        fun of(context: Context) = one ?: FreshFiles(context.applicationContext).also { one = it }

        internal fun reset() {
            one = null
        }
    }
}
