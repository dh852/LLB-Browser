package app.learnbrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.data.PackState
import app.learnbrowser.data.Speaker

/** The choice of who reads English words. Meant for a column with gaps. */
@Composable
fun VoiceSection(
    speaker: Speaker?,
    pack: PackState,
    onChoose: (Speaker?) -> Unit,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
) {
    // Nothing to choose from on such a phone.
    if (pack == PackState.Unsupported) return
    Text(stringResource(R.string.voice), style = MaterialTheme.typography.titleMedium)
    when (pack) {
        PackState.Ready -> {
            Text(stringResource(R.string.voice_choose), style = MaterialTheme.typography.bodyMedium)
            Speaker.entries.forEach {
                Choice("${it.title}, ${stringResource(if (it.isWoman) R.string.voice_woman else R.string.voice_man)}", speaker == it) { onChoose(it) }
            }
            Choice(stringResource(R.string.voice_phone), speaker == null) { onChoose(null) }
            TextButton(onRemove) { Text(stringResource(R.string.voice_remove)) }
        }
        is PackState.Loading -> Progress(stringResource(R.string.voice_loading, pack.percent), pack.percent, onRemove)
        is PackState.Unpacking -> Progress(stringResource(R.string.voice_unpacking, pack.percent), pack.percent, null)
        else -> {
            Text(stringResource(R.string.voice_offer), style = MaterialTheme.typography.bodyMedium)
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

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, Modifier.padding(12.dp))
        Text(text)
    }

@Composable
private fun Progress(text: String, percent: Int, onCancel: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        if (onCancel != null) TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
    LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
}
