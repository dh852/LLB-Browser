package app.learnbrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.aloud.AloudModel
import app.learnbrowser.aloud.Distant
import app.learnbrowser.aloud.SupertonicVoice
import app.learnbrowser.data.Language
import app.learnbrowser.data.PackState
import app.learnbrowser.data.Settings
import app.learnbrowser.data.Speaker

/** The voices of a language, where each of them works, and what is kept on the phone for them. */
@Composable
fun VoicesScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.voices), onBack) {
    val languages = model.languages ?: return@SubScreen
    val aloud = model.aloud
    LaunchedEffect(Unit) { aloud.checkComputer() }
    val all = listOf(languages.target, languages.native)
    var language by remember { mutableStateOf(languages.target) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (one in all) FilterChip(one == language, { language = one }, { Text(one.displayName()) })
        }
        ReadingVoices(language, aloud.voiceFor(language), aloud.packState, aloud.english, aloud.world) { aloud.chooseVoice(language, it) }
        if (language.code == "en") WordVoices(model.speaker, model.packState, aloud.english, model::chooseSpeaker, model::listenTo)
        else Text(stringResource(R.string.voices_words_by_phone), style = MaterialTheme.typography.bodyMedium)
        Title(R.string.voices_kept)
        if (aloud.hasComputer) Note(R.string.voices_kept_note)
        ReadingPack(aloud)
        if (all.any { it.code == "en" }) PackCard(
            R.string.pack_words, stringResource(R.string.pack_words_note), R.string.pack_words_get, R.string.pack_words_delete, R.string.voice_no_space,
            model.packState, model::installVoice, model::removeVoice,
        )
    }
}

/** The same for the text that is being read. */
@Composable
fun AloudVoices(model: AloudModel) = Column(
    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 24.dp),
    Arrangement.spacedBy(12.dp),
) {
    LaunchedEffect(Unit) { model.checkComputer() }
    Text(stringResource(R.string.aloud_voice, model.language.displayName().lowercase()), style = MaterialTheme.typography.titleLarge)
    ReadingVoices(model.language, model.voiceFor(model.language), model.packState, model.english, model.world) { model.chooseVoice(model.language, it) }
    if (model.language.code in SupertonicVoice.LANGUAGES) ReadingPack(model)
}

@Composable
fun ColumnScope.ReadingVoices(
    language: Language, chosen: Int, pack: PackState, english: Distant, world: Distant, onChoose: (Int) -> Unit,
) {
    Title(R.string.voices_reading)
    val isKnown = language.code in SupertonicVoice.LANGUAGES
    val isKept = pack == PackState.Ready
    val canChoose = isKnown && (isKept || world == Distant.READY || world == Distant.OFF)
    Column {
        if (language.code == "en" && english != Distant.NO_COMPUTER) Speaker.entries.forEachIndexed { i, speaker ->
            VoiceRow(speaker.name(), placeOf(english, isKept = false), chosen == Settings.ON_COMPUTER + i, english != Distant.NOT_INSTALLED, { onChoose(Settings.ON_COMPUTER + i) })
        }
        if (isKnown) for (number in SupertonicVoice.voicesFor(language)) {
            val kind = stringResource(if (number < SupertonicVoice.WOMEN) R.string.voice_woman else R.string.voice_man)
            VoiceRow(
                stringResource(R.string.aloud_voice_name, number + 1, kind), placeOf(world, isKept), canChoose && chosen == number, canChoose,
                { onChoose(number) },
            )
        }
        val isPhone = chosen < 0 || chosen < Settings.ON_COMPUTER && !canChoose
        VoiceRow(stringResource(R.string.voice_phone), stringResource(R.string.voice_phone_note), isPhone, true, { onChoose(-1) })
    }
    if (!isKnown) Note(R.string.aloud_only_phone)
    else if (world == Distant.NOT_INSTALLED) Note(R.string.voice_computer_old)
}

@Composable
fun ColumnScope.WordVoices(speaker: Speaker?, pack: PackState, english: Distant, onChoose: (Speaker?) -> Unit, onListen: (Speaker?) -> Unit) {
    Title(R.string.voices_words)
    val isKept = pack == PackState.Ready
    val canChoose = isKept || english == Distant.READY || english == Distant.OFF
    Column {
        for (one in Speaker.entries) {
            VoiceRow(one.name(), placeOf(english, isKept), canChoose && speaker == one, canChoose, { onChoose(one) }) { onListen(one) }
        }
        VoiceRow(stringResource(R.string.voice_phone), stringResource(R.string.voice_phone_note), speaker == null || !canChoose, true, { onChoose(null) }) { onListen(null) }
    }
}

@Composable
private fun Speaker.name() = "$title, ${stringResource(if (isWoman) R.string.voice_woman else R.string.voice_man)}"

@Composable
private fun placeOf(computer: Distant, isKept: Boolean) = stringResource(
    when (computer) {
        Distant.READY -> if (isKept) R.string.voice_both else R.string.voice_on_computer
        Distant.OFF -> if (isKept) R.string.voice_both_off else R.string.voice_computer_off
        Distant.NOT_INSTALLED, Distant.NO_COMPUTER -> if (isKept) R.string.voice_on_phone else R.string.voice_nowhere
    },
)

@Composable
private fun ReadingPack(model: AloudModel) = PackCard(
    R.string.pack_reading, stringResource(R.string.pack_reading_note), R.string.pack_reading_get, R.string.pack_reading_delete, R.string.aloud_no_space,
    model.packState, model::install, model::removePack, model.pace?.let { stringResource(R.string.aloud_pace, it) },
)

/** Something that can be downloaded: what it is for, how big it is, and the way to get or delete it. */
@Composable
fun PackCard(
    title: Int, note: String, get: Int, delete: Int, noSpace: Int, state: PackState, onInstall: () -> Unit, onRemove: () -> Unit, more: String? = null,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(note, style = MaterialTheme.typography.bodyMedium)
        when (state) {
            PackState.Unsupported -> Text(stringResource(R.string.voice_unsupported), style = MaterialTheme.typography.bodyMedium)
            PackState.Ready -> {
                if (more != null) Text(more, style = MaterialTheme.typography.bodyMedium)
                TextButton(onRemove) { Text(stringResource(delete)) }
            }
            is PackState.Loading -> Progress(stringResource(R.string.voice_loading, state.percent), state.percent, onRemove)
            is PackState.Unpacking -> Progress(stringResource(R.string.voice_unpacking, state.percent), state.percent, null)
            else -> {
                if (state is PackState.Failed) Text(stringResource(if (state.noSpace) noSpace else R.string.voice_failed), color = MaterialTheme.colorScheme.error)
                Button(onInstall) { Text(stringResource(get)) }
            }
        }
    }
}

@Composable
private fun Title(text: Int) = Text(stringResource(text), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)

@Composable
private fun Note(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)

@Composable
private fun VoiceRow(name: String, place: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit, onListen: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.RadioButton, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, Modifier.padding(12.dp), enabled)
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(name, color = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.5f))
            Text(place, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (onListen != null) IconButton(onListen) {
            Icon(painterResource(R.drawable.ic_speaker), stringResource(R.string.say), tint = MaterialTheme.colorScheme.primary)
        }
    }

@Composable
private fun Progress(text: String, percent: Int, onCancel: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        if (onCancel != null) TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
    LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
}
