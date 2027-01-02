package app.learnbrowser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.ai.ComputerVoice
import app.learnbrowser.aloud.AloudModel
import app.learnbrowser.aloud.AloudService
import app.learnbrowser.aloud.AloudState
import java.util.Locale
import kotlin.math.roundToInt

private enum class AloudSheet { SPEED, VOICE }

/** Controls the reading, under the page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AloudBar(model: AloudModel, onClose: () -> Unit) {
    // The last state stays while the bar goes away.
    var last by remember { mutableStateOf(AloudState("")) }
    model.state?.let { last = it }
    var sheet by remember { mutableStateOf<AloudSheet?>(null) }
    AloudControls(
        last, model.speed, model.reserve.takeIf { !model.isReserveHidden }, model::hideReserve, model::toggle, model::skip, model::goTo, { sheet = AloudSheet.SPEED }, { sheet = AloudSheet.VOICE }, onClose,
    )
    val open = sheet ?: return
    ModalBottomSheet({ sheet = null }, Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        when (open) {
            AloudSheet.SPEED -> SpeedContent(model.speed, model::chooseSpeed)
            AloudSheet.VOICE -> AloudVoices(model)
        }
    }
}

@Composable
fun AloudControls(
    state: AloudState, speed: Float, reserve: ComputerVoice.Problem?, onHideReserve: () -> Unit, onToggle: () -> Unit, onSkip: (Float) -> Unit, onGoTo: (Float) -> Unit,
    onSpeed: () -> Unit, onVoice: () -> Unit, onClose: () -> Unit,
) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 6.dp)) {
        if (state.failed) {
            Text(stringResource(R.string.aloud_failed), Modifier.padding(4.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        // The text stays while the message goes away.
        var reason by remember { mutableStateOf(reserve) }
        if (reserve != null) reason = reserve
        AnimatedVisibility(reserve != null, enter = expandVertically(Motion.quick()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.fade())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (reason == ComputerVoice.Problem.OFF) R.string.aloud_computer_off else R.string.aloud_computer_no_voice),
                    Modifier.weight(1f).padding(4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
                IconButton(onHideReserve) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close_panel), Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        /** Where the finger holds the slider. */
        var held by remember { mutableStateOf<Float?>(null) }
        val length = state.length.coerceAtLeast(1f)
        val position = (held ?: state.position).coerceIn(0f, length)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(clock(position), style = MaterialTheme.typography.labelMedium)
            val label = stringResource(R.string.aloud_time)
            Slider(
                position, { held = it }, Modifier.weight(1f).semantics { contentDescription = label },
                valueRange = 0f..length, onValueChangeFinished = { held?.let(onGoTo); held = null },
            )
            Text(clock(length), style = MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            val speedLabel = stringResource(R.string.aloud_speed)
            TextButton(onSpeed, Modifier.semantics { contentDescription = speedLabel }) { Text(times(speed)) }
            BarButton(R.drawable.ic_back_15, R.string.aloud_back) { onSkip(-AloudService.BACK) }
            FilledIconButton(onToggle, Modifier.size(52.dp)) {
                when {
                    state.isPlaying && state.isWaiting ->
                        CircularProgressIndicator(Modifier.size(24.dp), LocalContentColor.current, strokeWidth = 2.5.dp)
                    state.isPlaying -> Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.aloud_pause), Modifier.size(30.dp))
                    else -> Icon(painterResource(R.drawable.ic_play), stringResource(R.string.aloud_play), Modifier.size(30.dp))
                }
            }
            BarButton(R.drawable.ic_forward_30, R.string.aloud_forward) { onSkip(AloudService.FORWARD) }
            BarButton(R.drawable.ic_speaker, R.string.voice_download, onClick = onVoice)
            BarButton(R.drawable.ic_close, R.string.aloud_close, onClick = onClose)
        }
    }
}

@Composable
fun SpeedContent(speed: Float, onChoose: (Float) -> Unit) =
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 24.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
    ) {
        var shown by remember(speed) { mutableFloatStateOf(speed) }
        Text(stringResource(R.string.aloud_speed), style = MaterialTheme.typography.titleMedium)
        Text(times(shown), style = MaterialTheme.typography.headlineMedium)
        // Steps of 0.05.
        Slider(shown, { shown = (it * 20).roundToInt() / 20f }, valueRange = 0.5f..1.25f, steps = 14, onValueChangeFinished = { onChoose(shown) })
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for (value in listOf(0.5f, 0.75f, 1f, 1.25f)) {
                FilterChip(shown == value, { shown = value; onChoose(value) }, { Text(times(value)) })
            }
        }
    }

/** "1x", "0.75x", with the decimal mark of the reader's language. */
private fun times(speed: Float): String {
    val short = String.format(Locale.getDefault(), "%.2f", speed).trimEnd('0').trimEnd('.', ',')
    return "${short}x"
}

internal fun clock(seconds: Float): String {
    val all = seconds.toInt()
    val hours = all / 3600
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, all / 60 % 60, all % 60)
    else String.format(Locale.ROOT, "%d:%02d", all / 60, all % 60)
}
