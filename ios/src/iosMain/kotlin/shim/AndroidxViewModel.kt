package androidx.lifecycle

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Lives as long as the app. */
abstract class AndroidViewModel(private val application: Application) {
    val viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Suppress("UNCHECKED_CAST")
    fun <T : Application> getApplication(): T = application as T
    protected open fun onCleared() = Unit
}
