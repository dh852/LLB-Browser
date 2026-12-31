package app.learnbrowser.ui

import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.MainActivity
import androidx.activity.compose.LocalActivity
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.LaunchedEffect
import app.learnbrowser.ai.Presence
import app.learnbrowser.R
import app.learnbrowser.Screen
import app.learnbrowser.data.SiteRule

@Composable
fun SettingsScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.settings), onBack) {
    val languages = model.languages ?: return@SubScreen
    WatchComputer(model)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        PartRow(
            R.drawable.ic_globe, stringResource(R.string.settings_languages),
            "${languages.target.displayName()} → ${languages.native.displayName()}",
        ) { model.openSettings(Screen.SETTINGS_LANGUAGES) }
        PartRow(
            R.drawable.ic_computer, stringResource(R.string.settings_ai),
            stringResource(
                when {
                    model.computer == null -> R.string.settings_ai_off
                    model.presence == null -> R.string.computer_checking
                    model.presence == Presence.OFF -> R.string.settings_ai_silent
                    else -> R.string.settings_ai_on
                },
            ),
        ) { model.openSettings(Screen.SETTINGS_AI) }
        PartRow(
            R.drawable.ic_voice, stringResource(R.string.voices), stringResource(R.string.voices_note),
        ) { model.openSettings(Screen.SETTINGS_VOICE) }
        PartRow(
            R.drawable.ic_shield, stringResource(R.string.settings_privacy), stringResource(R.string.settings_privacy_note),
        ) { model.openSettings(Screen.SETTINGS_PRIVACY) }
        PartRow(
            R.drawable.ic_block, stringResource(R.string.settings_ads),
            stringResource(if (model.ads.isOn) R.string.settings_ads_on else R.string.settings_ads_off),
        ) { model.openSettings(Screen.SETTINGS_ADS) }
        PartRow(
            R.drawable.ic_movie, stringResource(R.string.settings_player),
            stringResource(if (model.player.isOn) R.string.settings_player_on else R.string.settings_player_off),
        ) { model.openSettings(Screen.SETTINGS_PLAYER) }
        val context = LocalContext.current
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
        Text(
            stringResource(R.string.version, version), Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
            MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PartRow(icon: Int, title: String, note: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 16.dp),
    Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Part(title: Int, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = SubScreen(stringResource(title), onBack) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp), content = content)
}

@Composable
fun LanguageSettings(model: BrowserViewModel, onBack: () -> Unit) = Part(R.string.settings_languages, onBack) {
    val languages = model.languages ?: return@Part
    // A language equal to the other one swaps the two instead of being refused.
    LanguagePicker(stringResource(R.string.target_language), languages.target) {
        model.chooseLanguages(it, if (it == languages.native) languages.target else languages.native)
    }
    LanguagePicker(stringResource(R.string.native_language), languages.native) {
        model.chooseLanguages(if (it == languages.target) languages.native else languages.target, it)
    }
    LanguageNote(same = false)
    val context = LocalContext.current
    val activity = LocalActivity.current
    val kept = remember { InterfaceLanguage(context) }
    var chosen by remember { mutableStateOf(kept.chosen) }
    InterfaceLanguagePicker(chosen) {
        chosen = it
        kept.choose(it)
        if (Build.VERSION.SDK_INT < 33) (activity as? MainActivity)?.showLanguage()
    }
}

/** Asks the computer again and again, but only while the app is on the screen. */
@Composable
private fun WatchComputer(model: BrowserViewModel) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, model.computer?.address) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { model.watchComputer() } }
}

@Composable
fun AiSettings(model: BrowserViewModel, onBack: () -> Unit) = Part(R.string.settings_ai, onBack) {
    WatchComputer(model)
    Text(stringResource(R.string.ai_note), style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(model::openGuide) { Text(stringResource(R.string.open_guide)) }
    ComputerSection(
        model.computer, model.presence, model.models, model.search, model.worksAway,
        model::findComputer, model::connectTo, model::chooseModel, model::forgetComputer,
    )
}

@Composable
fun PrivacySettings(model: BrowserViewModel, onBack: () -> Unit) = Part(R.string.settings_privacy, onBack) {
    val sites = model.sites
    val suggestions = model.suggestions
    PrivacyContent(
        suggestions.isOn, suggestions::turn, sites.keepsHistory, sites.foreignCookies, sites.warnsOfDanger, sites.rules,
        sites::keepHistory, sites::allowForeignCookies, sites::warnOfDanger, onForgetRule = { sites.setRule(it.host, it.access, null) }, sites::clear,
    )
}

@Composable
fun ColumnScope.PrivacyContent(
    suggests: Boolean, onSuggest: (Boolean) -> Unit,
    keepsHistory: Boolean, foreignCookies: Boolean, warnsOfDanger: Boolean, rules: List<SiteRule>,
    onHistory: (Boolean) -> Unit, onForeignCookies: (Boolean) -> Unit, onDanger: (Boolean) -> Unit, onForgetRule: (SiteRule) -> Unit,
    onClear: (history: Boolean, cookies: Boolean, cache: Boolean) -> Unit,
) {
    var clearing by remember { mutableStateOf(false) }
    OutlinedButton({ clearing = true }) { Text(stringResource(R.string.clear_data)) }
    Option(R.string.keep_history, R.string.keep_history_note, keepsHistory, onHistory)
    Option(R.string.suggest_searches, R.string.suggest_searches_note, suggests, onSuggest)
    Option(R.string.foreign_cookies, R.string.foreign_cookies_note, foreignCookies, onForeignCookies)
    Option(R.string.warn_of_danger, R.string.warn_of_danger_note, warnsOfDanger, onDanger)
    Text(stringResource(R.string.site_access), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    if (rules.isEmpty()) Text(stringResource(R.string.no_rules), style = MaterialTheme.typography.bodyMedium)
    for (rule in rules) Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(rule.access.icon), null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(rule.host)
            Text(
                "${rule.access.title()}: ${rule.access.ruleText(rule.isAllowed).lowercase()}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BarButton(R.drawable.ic_close, R.string.delete) { onForgetRule(rule) }
    }
    if (clearing) ClearDialog({ clearing = false }, onClear)
}

@Composable
internal fun Option(title: Int, note: Int, on: Boolean, onChange: (Boolean) -> Unit, isEnabled: Boolean = true) = Row(
    Modifier.fillMaxWidth().alpha(if (isEnabled) 1f else 0.5f).clickable(isEnabled, role = Role.Switch) { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 16.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, null, enabled = isEnabled)
}
