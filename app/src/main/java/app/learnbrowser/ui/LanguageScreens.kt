package app.learnbrowser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.data.Language
import app.learnbrowser.data.Languages
import java.util.Locale

@Composable
fun OnboardingScreen(systemLanguage: Language, onDone: (target: Language, native: Language) -> Unit) {
    var target by rememberSaveable { mutableStateOf(Languages.suggestedTarget(systemLanguage).code) }
    var native by rememberSaveable { mutableStateOf(systemLanguage.code) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(32.dp))
            Text(stringResource(R.string.onboarding_title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.onboarding_text), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
            LanguagePicker(stringResource(R.string.target_language), Language(target)) { target = it.code }
            LanguagePicker(stringResource(R.string.native_language), Language(native)) { native = it.code }
            LanguageNote(target == native)
            Button(
                onClick = { onDone(Language(target), Language(native)) },
                enabled = target != native,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text(stringResource(R.string.start)) }
        }
    }
}

@Composable
fun LanguageNote(same: Boolean) = Text(
    stringResource(if (same) R.string.same_languages else R.string.language_packs),
    style = MaterialTheme.typography.bodyMedium,
    color = if (same) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Russian writes languages with a small letter inside a sentence, English does not. */
fun Language.inSentence() = displayName().let { if (Locale.getDefault().language == "en") it else it.lowercase() }

/** [chosen] is null for the language of the system. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InterfaceLanguagePicker(chosen: Language?, onChoose: (Language?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // Everyone finds the own language, whatever the texts around are in.
    @Composable
    fun name(language: Language?) = language?.displayName(Locale.forLanguageTag(language.code)) ?: stringResource(R.string.interface_system)
    ExposedDropdownMenuBox(open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = name(chosen), onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text(stringResource(R.string.interface_language)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(open, onDismissRequest = { open = false }) {
            for (one in listOf(null) + InterfaceLanguage.ALL) DropdownMenuItem(text = { Text(name(one)) }, onClick = { open = false; onChoose(one) })
        }
    }
}

/** A list with search: there are almost sixty languages. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagePicker(label: String, selected: Language, onSelect: (Language) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val all = remember(LocalConfiguration.current) { Languages.all() }
    ExposedDropdownMenuBox(open, onExpandedChange = { open = it; search = "" }) {
        OutlinedTextField(
            value = if (open) search else selected.displayName(),
            onValueChange = { search = it },
            label = { Text(label) },
            placeholder = { Text(selected.displayName()) },
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
        )
        val found = all.filter { search.isBlank() || it.displayName().contains(search.trim(), ignoreCase = true) }
        ExposedDropdownMenu(open && found.isNotEmpty(), onDismissRequest = { open = false }) {
            found.forEach {
                DropdownMenuItem(text = { Text(it.displayName()) }, onClick = { onSelect(it); open = false })
            }
        }
    }
}
