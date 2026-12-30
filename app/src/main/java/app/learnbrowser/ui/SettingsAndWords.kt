package app.learnbrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.ComputerSearch
import app.learnbrowser.R
import app.learnbrowser.ai.Computer
import app.learnbrowser.data.SavedWord
import app.learnbrowser.data.WordStatus

@Composable
internal fun SubScreen(title: String, onBack: () -> Unit, content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                Text(title, style = MaterialTheme.typography.titleLarge)
            }
            content()
        }
    }

@Composable
fun SettingsScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.settings), onBack) {
    val languages = model.languages ?: return@SubScreen
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // A language equal to the other one swaps the two instead of being refused.
        LanguagePicker(stringResource(R.string.target_language), languages.target) {
            model.chooseLanguages(it, if (it == languages.native) languages.target else languages.native)
        }
        LanguagePicker(stringResource(R.string.native_language), languages.native) {
            model.chooseLanguages(if (it == languages.target) languages.native else languages.target, it)
        }
        LanguageNote(same = false)

        Text(stringResource(R.string.ai), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.ai_note), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(model::openGuide) { Text(stringResource(R.string.open_guide)) }
        ComputerSection(
            model.computer, model.models, model.search, model.worksAway,
            model::findComputer, model::connectTo, model::chooseModel, model::forgetComputer,
        )
        VoiceSection(model.speaker, model.packState, model::chooseSpeaker, model::listenTo, model::installVoice, model::removeVoice) {
            VoiceSpeedCheck(model.voiceSpeed, model.measuringVoice, model::checkVoiceSpeed)
        }
    }
}

@Composable
fun ComputerSection(
    computer: Computer?,
    models: List<String>,
    search: ComputerSearch,
    worksAway: Boolean,
    onFind: () -> Unit,
    onConnect: (String) -> Unit,
    onChooseModel: (String) -> Unit,
    onForget: () -> Unit,
) {
    if (computer != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.computer_connected, computer.address), Modifier.weight(1f))
            TextButton(onForget) { Text(stringResource(R.string.forget_computer)) }
        }
        Text(
            stringResource(if (worksAway) R.string.works_away else R.string.works_at_home),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.ai_model), style = MaterialTheme.typography.titleMedium)
        // When the computer is off its list is not known; the chosen model still shows.
        models.ifEmpty { listOf(computer.model) }.forEach { name ->
            Row(Modifier.fillMaxWidth().clickable { onChooseModel(name) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(computer.model == name, onClick = null, Modifier.padding(12.dp))
                Text(name)
            }
        }
        return
    }
    val running = search == ComputerSearch.RUNNING
    Button(onFind, enabled = !running) {
        Text(stringResource(if (running) R.string.searching else R.string.find_computer))
    }
    val problem = when (search) {
        ComputerSearch.NOT_FOUND -> R.string.computer_not_found
        ComputerSearch.NO_MODELS -> R.string.computer_without_models
        ComputerSearch.NO_WIFI -> R.string.computer_needs_wifi
        ComputerSearch.INTERNET_ADDRESS -> R.string.computer_internet_address
        else -> null
    }
    if (problem != null) Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
    var address by rememberSaveable { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            address, { address = it }, Modifier.weight(1f),
            label = { Text(stringResource(R.string.computer_address)) }, singleLine = true,
        )
        TextButton({ onConnect(address) }, enabled = address.isNotBlank() && !running) {
            Text(stringResource(R.string.connect))
        }
    }
}

@Composable
fun WordsScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.my_words), onBack) {
    WordsContent(model.savedWords, model.dueCount, model::startReview, model::say, model::forget)
}

@Composable
fun WordsContent(
    all: List<SavedWord>,
    dueCount: Int,
    onReview: () -> Unit,
    onSay: (String) -> Unit,
    onForget: (SavedWord) -> Unit,
) = Column {
    if (all.any { it.status == WordStatus.LEARNING }) {
        Button(onReview, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), enabled = dueCount > 0) {
            Text(if (dueCount > 0) stringResource(R.string.review_count, dueCount) else stringResource(R.string.nothing_to_review))
        }
    }
    var status by rememberSaveable { mutableStateOf(WordStatus.LEARNING) }
    val tabs = listOf(WordStatus.LEARNING to R.string.learning, WordStatus.KNOWN to R.string.known)
    PrimaryTabRow(tabs.indexOfFirst { it.first == status }) {
        tabs.forEach { (value, label) ->
            Tab(status == value, { status = value }, text = {
                Text(stringResource(label) + " " + all.count { it.status == value })
            })
        }
    }
    val shown = all.filter { it.status == status }
    if (shown.isEmpty()) Text(stringResource(R.string.no_words), Modifier.padding(24.dp))
    LazyColumn {
        items(shown, key = { it.word }) { word ->
            ListItem(
                headlineContent = { Text("${word.title}: ${word.translation}") },
                supportingContent = { Text(word.sentence) },
                trailingContent = {
                    Row {
                        BarButton(R.drawable.ic_speaker, R.string.say) { onSay(word.title) }
                        BarButton(R.drawable.ic_delete, R.string.delete) { onForget(word) }
                    }
                },
            )
        }
    }
}
