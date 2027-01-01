package androidx.activity.compose

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/** An iPhone has no Back button. Its place is taken by a swipe from the left edge, see Main.kt. */
class BackStep(val isOn: () -> Boolean, val run: () -> Unit)

object BackSteps {
    val all = mutableListOf<BackStep>()
    fun back(): Boolean = (all.lastOrNull { it.isOn() } ?: return false).run { run(); true }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val now by rememberUpdatedState(onBack)
    val isOn by rememberUpdatedState(enabled)
    // One that is switched on again keeps its place, as on Android.
    DisposableEffect(Unit) {
        val step = BackStep({ isOn }) { now() }
        BackSteps.all += step
        onDispose { BackSteps.all -= step }
    }
}

class Launcher<I>(private val start: (I) -> Unit) { fun launch(input: I) = start(input) }

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContracts.Contract<I, O>, onResult: (O) -> Unit): Launcher<I> {
    val now by rememberUpdatedState(onResult)
    return remember(contract::class) { Launcher { input -> contract.start(input) { now(it) } } }
}
