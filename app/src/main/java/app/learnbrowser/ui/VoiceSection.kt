package app.learnbrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.data.PackState
import app.learnbrowser.data.Speaker
import app.learnbrowser.data.VoiceSpeed

/** The choice of who reads English words. Meant for a column with gaps. */
@Composable
fun VoiceSection(
    speaker: Speaker?,
    pack: PackState,
    onChoose: (Speaker?) -> Unit,
    onListen: (Speaker?) -> Unit,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
    computerSpeaks: Boolean = false,
    speedCheck: @Composable () -> Unit = {},
) {
    // Nothing to choose from on such a phone.
    if (pack == PackState.Unsupported && !computerSpeaks) return
    Text(stringResource(R.string.voice), style = MaterialTheme.typography.titleMedium)
    val isReady = pack == PackState.Ready || computerSpeaks
    if (computerSpeaks) Text(stringResource(R.string.voice_on_computer), style = MaterialTheme.typography.bodyMedium)
    if (!isReady) Text(stringResource(R.string.voice_offer), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(if (isReady) R.string.voice_choose else R.string.voice_try), style = MaterialTheme.typography.bodyMedium)
    // The samples are a part of the app, so all speakers can be heard before the download, but not chosen.
    val chosen = speaker.takeIf { isReady }
    Column {
        Choice(stringResource(R.string.voice_phone), chosen == null, true, { onChoose(null) }) { onListen(null) }
        Speaker.entries.forEach {
            Choice("${it.title}, ${stringResource(if (it.isWoman) R.string.voice_woman else R.string.voice_man)}", chosen == it, isReady, { onChoose(it) }) { onListen(it) }
        }
    }
    when (pack) {
        PackState.Ready -> {
            speedCheck()
            TextButton(onRemove) { Text(stringResource(R.string.voice_remove)) }
        }
        is PackState.Loading -> Progress(stringResource(R.string.voice_loading, pack.percent), pack.percent, onRemove)
        is PackState.Unpacking -> Progress(stringResource(R.string.voice_unpacking, pack.percent), pack.percent, null)
        PackState.Unsupported -> Unit
        else -> {
            if (pack is PackState.Failed) {
                Text(
                    stringResource(if (pack.noSpace) R.string.voice_no_space else R.string.voice_failed),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(onInstall) { Text(stringResource(R.string.voice_install)) }
        }
    }
}

/** Whether this phone is quick enough to read long texts with the natural voice. */
@Composable
fun VoiceSpeedCheck(speed: List<VoiceSpeed>?, running: Boolean, onCheck: () -> Unit) {
    OutlinedButton(onCheck, enabled = !running) { Text(stringResource(R.string.voice_speed_check)) }
    if (running) {
        Text(stringResource(R.string.voice_speed_running), style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (speed != null) {
        if (speed.isEmpty()) Text(stringResource(R.string.voice_speed_failed), color = MaterialTheme.colorScheme.error)
        speed.forEach { Text(stringResource(R.string.voice_speed_result, it.threads, it.seconds), style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit, onListen: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.RadioButton, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, Modifier.padding(12.dp), enabled)
        Text(text, Modifier.weight(1f), color = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.5f))
        IconButton(onListen) {
            Icon(painterResource(R.drawable.ic_speaker), stringResource(R.string.say), tint = MaterialTheme.colorScheme.primary)
        }
    }

@Composable
internal fun Progress(text: String, percent: Int, onCancel: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        if (onCancel != null) TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
    LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
}
