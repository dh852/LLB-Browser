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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.data.SavedWord
import app.learnbrowser.data.Settings
import app.learnbrowser.data.WordStatus

@Composable
private fun SubScreen(title: String, onBack: () -> Unit, content: @Composable () -> Unit) =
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
        if (model.hasKey) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.key_saved), Modifier.weight(1f))
                TextButton({ model.saveApiKey("") }) { Text(stringResource(R.string.remove_key)) }
            }
        } else {
            var key by remember { mutableStateOf("") }
            OutlinedTextField(
                key, { key = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.api_key)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            Button({ model.saveApiKey(key) }, enabled = key.isNotBlank()) { Text(stringResource(R.string.save)) }
        }

        Text(stringResource(R.string.ai_model), style = MaterialTheme.typography.titleMedium)
        val labels = listOf(R.string.model_best, R.string.model_middle, R.string.model_cheap)
        Settings.AI_MODELS.zip(labels).forEach { (id, label) ->
            Row(Modifier.fillMaxWidth().clickable { model.chooseModel(id) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(model.model == id, onClick = null, Modifier.padding(12.dp))
                Text(stringResource(label))
            }
        }
    }
}

@Composable
fun WordsScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.my_words), onBack) {
    WordsContent(model.savedWords, model::forget)
}

@Composable
fun WordsContent(all: List<SavedWord>, onForget: (SavedWord) -> Unit) = Column {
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
                headlineContent = { Text("${word.word}: ${word.translation}") },
                supportingContent = { Text(word.sentence) },
                trailingContent = {
                    IconButton({ onForget(word) }) {
                        Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.delete))
                    }
                },
            )
        }
    }
}
