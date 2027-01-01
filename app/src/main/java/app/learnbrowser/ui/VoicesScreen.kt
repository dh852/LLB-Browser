package app.learnbrowser.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.aloud.AloudModel
import app.learnbrowser.aloud.Distant
import app.learnbrowser.aloud.OwnProblem
import app.learnbrowser.aloud.OwnVoice
import app.learnbrowser.aloud.OwnVoices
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
        ReadingVoices(aloud, language)
        if (language.code == "en") WordVoices(model.speaker, model.packState, aloud.english, model::chooseSpeaker, model::listenTo)
        else Text(stringResource(R.string.voices_words_by_phone), style = MaterialTheme.typography.bodyMedium)
        Title(R.string.voices_kept)
        if (aloud.hasComputer) Note(R.string.voices_kept_note)
        ReadingPack(aloud)
        if (aloud.packState != PackState.Unsupported) OwnPacks(aloud.own, language, { aloud.addOwn(it, language) }, { model.openPage(PACKS_PAGE) })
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
    Text(stringResource(R.string.aloud_voice, model.language.inSentence()), style = MaterialTheme.typography.titleLarge)
    ReadingVoices(model, model.language)
    if (model.language.code in SupertonicVoice.LANGUAGES) ReadingPack(model)
}

@Composable
private fun ColumnScope.ReadingVoices(model: AloudModel, language: Language) {
    val context = LocalContext.current
    DisposableEffect(language) { onDispose { model.stopSample() } }
    ReadingVoices(
        language, model.voiceFor(language), model.packState, model.english, model.world, model.own.all.filter { it.language == language },
        model.listening?.takeIf { it.first == language }?.second, { model.chooseVoice(language, it) }, model::removeOwn,
    ) { voice -> model.listen(language, voice) { Toast.makeText(context, R.string.voice_silent, Toast.LENGTH_LONG).show() } }
}

/** [listening] is the voice whose sample is being made. */
@Composable
fun ColumnScope.ReadingVoices(
    language: Language, chosen: Int, pack: PackState, english: Distant, world: Distant, own: List<OwnVoice>, listening: Int?,
    onChoose: (Int) -> Unit, onRemove: (OwnVoice) -> Unit, onListen: (Int) -> Unit,
) {
    Title(R.string.voices_reading)
    Text(stringResource(R.string.voices_supported, language.inSentence()), style = MaterialTheme.typography.bodyMedium)
    val isKnown = language.code in SupertonicVoice.LANGUAGES
    val isKept = pack == PackState.Ready
    val canChoose = isKnown && (isKept || world == Distant.READY || world == Distant.OFF)
    Column {
        if (language.code == "en" && english != Distant.NO_COMPUTER) Speaker.entries.forEachIndexed { i, speaker ->
            VoiceRow(speaker.name(), placeOf(english, isKept = false), chosen == Settings.ON_COMPUTER + i, english != Distant.NOT_INSTALLED, { onChoose(Settings.ON_COMPUTER + i) }) { onListen(Settings.ON_COMPUTER + i) }
        }
        if (isKnown) SupertonicVoice.voicesFor(language).forEachIndexed { i, number ->
            val kind = stringResource(if (number < SupertonicVoice.WOMEN) R.string.voice_woman else R.string.voice_man)
            VoiceRow(
                stringResource(R.string.aloud_voice_name, i + 1, kind), placeOf(world, isKept), canChoose && chosen == number, canChoose,
                { onChoose(number) }, isMaking = listening == number, onListen = { onListen(number) }.takeIf { isKept || world == Distant.READY },
            )
        }
        for (one in own) {
            val number = Settings.OWN + one.id
            VoiceRow(
                one.title, stringResource(R.string.voice_own), chosen == number, true, { onChoose(number) }, isMaking = listening == number,
                onRemove = { onRemove(one) },
            ) { onListen(number) }
        }
        val isPhone = chosen < 0 || chosen < Settings.ON_COMPUTER && !canChoose
        VoiceRow(stringResource(R.string.voice_phone), stringResource(R.string.voice_phone_note), isPhone, true, { onChoose(-1) }, listening == -1) { onListen(-1) }
    }
    if (!isKnown && own.isEmpty()) Note(R.string.aloud_only_phone)
    else if (isKnown && world == Distant.NOT_INSTALLED) Note(R.string.voice_computer_old)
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
) { PackLanguages() }

/** The languages of the pack, shown when asked for. */
@Composable
fun PackLanguages(isOpenAtFirst: Boolean = false) = Column(Modifier.animateContentSize(Motion.quick())) {
    var isOpen by remember { mutableStateOf(isOpenAtFirst) }
    val turn by animateFloatAsState(if (isOpen) -90f else 90f, Motion.quick(), label = "turn")
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { isOpen = !isOpen }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.pack_languages, SupertonicVoice.LANGUAGES.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.rotate(turn))
    }
    if (isOpen) Row {
        val names = SupertonicVoice.LANGUAGES.map { Language(it).displayName() }.sorted()
        for (half in names.chunked((names.size + 1) / 2)) Column(Modifier.weight(1f)) {
            for (name in half) Text(name, Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private const val PACKS_PAGE = "https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models"

/** Voices from files of the reader. */
@Composable
private fun OwnPacks(own: OwnVoices, language: Language, onFiles: (List<Uri>) -> Unit, onFind: () -> Unit) {
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) onFiles(it) }
    DisposableEffect(language) { onDispose { own.forgetProblem() } }
    OwnPacksCard(language, own.isAdding, own.problem, { choose.launch(arrayOf("*/*")) }, onFind)
}

@Composable
fun OwnPacksCard(language: Language, isAdding: Boolean, problem: OwnProblem?, onAdd: () -> Unit, onFind: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.own_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.own_note), style = MaterialTheme.typography.bodyMedium)
        if (problem != null) Text(
            stringResource(
                when (problem) {
                    OwnProblem.NOT_A_VOICE -> R.string.own_not_a_voice
                    OwnProblem.PIPER -> R.string.own_piper
                    OwnProblem.OTHER_LANGUAGE -> R.string.own_other_language
                    OwnProblem.NO_SPACE -> R.string.own_no_space
                    OwnProblem.BROKEN -> R.string.own_broken
                },
            ),
            color = MaterialTheme.colorScheme.error,
        )
        if (isAdding) {
            Text(stringResource(R.string.own_adding))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Button(onAdd) { Text(stringResource(R.string.own_add, language.inSentence())) }
            TextButton(onFind) { Text(stringResource(R.string.own_find)) }
        }
    }
}

/** Something that can be downloaded: what it is for, how big it is, and the way to get or delete it. */
@Composable
fun PackCard(
    title: Int, note: String, get: Int, delete: Int, noSpace: Int, state: PackState, onInstall: () -> Unit, onRemove: () -> Unit, more: String? = null,
    details: (@Composable () -> Unit)? = null,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(note, style = MaterialTheme.typography.bodyMedium)
        details?.invoke()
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
private fun VoiceRow(
    name: String, place: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit, isMaking: Boolean = false,
    onRemove: (() -> Unit)? = null, onListen: (() -> Unit)? = null,
) =
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.RadioButton, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, Modifier.padding(12.dp), enabled)
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(name, color = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.5f))
            Text(place, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (onRemove != null) IconButton(onRemove) {
            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isMaking) CircularProgressIndicator(Modifier.padding(14.dp).size(20.dp), strokeWidth = 2.dp)
        else if (onListen != null) IconButton(onListen) {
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
