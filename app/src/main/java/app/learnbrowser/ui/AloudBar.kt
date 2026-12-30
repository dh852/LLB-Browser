package app.learnbrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.ai.ComputerVoice
import app.learnbrowser.aloud.AloudModel
import app.learnbrowser.aloud.AloudService
import app.learnbrowser.aloud.AloudState
import app.learnbrowser.aloud.SupertonicVoice
import app.learnbrowser.data.Language
import app.learnbrowser.data.PackState
import app.learnbrowser.data.Settings
import app.learnbrowser.data.Speaker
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
        last, model.speed, model.reserve, model::toggle, model::skip, model::goTo, { sheet = AloudSheet.SPEED }, { sheet = AloudSheet.VOICE }, onClose,
    )
    val open = sheet ?: return
    ModalBottomSheet({ sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        when (open) {
            AloudSheet.SPEED -> SpeedContent(model.speed, model::chooseSpeed)
            AloudSheet.VOICE -> AloudVoiceContent(
                model.language, model.voice, model.packState, model.pace, model.hasComputer, model::chooseVoice, model::install, model::removePack,
            )
        }
    }
}

@Composable
fun AloudControls(
    state: AloudState, speed: Float, reserve: ComputerVoice.Problem?, onToggle: () -> Unit, onSkip: (Float) -> Unit, onGoTo: (Float) -> Unit,
    onSpeed: () -> Unit, onVoice: () -> Unit, onClose: () -> Unit,
) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 6.dp)) {
        if (state.failed) {
            Text(stringResource(R.string.aloud_failed), Modifier.padding(4.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (reserve != null) {
            Text(
                stringResource(if (reserve == ComputerVoice.Problem.OFF) R.string.aloud_computer_off else R.string.aloud_computer_no_voice),
                Modifier.padding(4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            )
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

@Composable
fun AloudVoiceContent(
    language: Language, voice: Int, pack: PackState, pace: Float?, hasComputer: Boolean, onChoose: (Int) -> Unit, onInstall: () -> Unit, onRemove: () -> Unit,
) = Column(
    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 24.dp),
    Arrangement.spacedBy(12.dp),
) {
    Text(stringResource(R.string.aloud_voice, language.displayName().lowercase()), style = MaterialTheme.typography.titleMedium)
    val isReady = pack == PackState.Ready
    val hasNatural = language.code in SupertonicVoice.LANGUAGES && pack != PackState.Unsupported
    val onComputer = hasComputer && language.code == "en"
    if (!hasNatural && !onComputer) {
        Text(stringResource(R.string.aloud_only_phone))
        return@Column
    }
    if (onComputer) Text(stringResource(R.string.aloud_computer_note), style = MaterialTheme.typography.bodyMedium)
    if (!isReady && hasNatural) {
        val isReserve = onComputer && voice >= Settings.ON_COMPUTER
        Text(stringResource(if (isReserve) R.string.aloud_offer_reserve else R.string.aloud_offer), style = MaterialTheme.typography.bodyMedium)
    }
    Column {
        if (onComputer) Speaker.entries.forEachIndexed { i, speaker ->
            val kind = stringResource(if (speaker.isWoman) R.string.voice_woman else R.string.voice_man)
            VoiceChoice(stringResource(R.string.aloud_computer_voice, speaker.title, kind), voice == Settings.ON_COMPUTER + i, true) {
                onChoose(Settings.ON_COMPUTER + i)
            }
        }
        VoiceChoice(stringResource(R.string.voice_phone), voice < 0 || !isReady && voice < Settings.ON_COMPUTER, true) { onChoose(-1) }
        if (hasNatural) for (number in SupertonicVoice.voicesFor(language)) {
            val kind = stringResource(if (number < SupertonicVoice.WOMEN) R.string.voice_woman else R.string.voice_man)
            VoiceChoice(stringResource(R.string.aloud_voice_name, number + 1, kind), isReady && voice == number, isReady) { onChoose(number) }
        }
    }
    when (pack) {
        PackState.Ready -> {
            if (pace != null) Text(stringResource(R.string.aloud_pace, pace), style = MaterialTheme.typography.bodyMedium)
            TextButton(onRemove) { Text(stringResource(R.string.voice_remove)) }
        }
        PackState.Unsupported -> Unit
        is PackState.Loading -> Progress(stringResource(R.string.voice_loading, pack.percent), pack.percent, onRemove)
        is PackState.Unpacking -> Progress(stringResource(R.string.voice_unpacking, pack.percent), pack.percent, null)
        else -> {
            if (pack is PackState.Failed) {
                Text(stringResource(if (pack.noSpace) R.string.aloud_no_space else R.string.voice_failed), color = MaterialTheme.colorScheme.error)
            }
            Button(onInstall) { Text(stringResource(R.string.voice_install)) }
        }
    }
}

@Composable
private fun VoiceChoice(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.RadioButton, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, Modifier.padding(12.dp), enabled)
        Text(text, color = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.5f))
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
