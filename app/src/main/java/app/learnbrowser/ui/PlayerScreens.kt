package app.learnbrowser.ui

import android.content.pm.ActivityInfo
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.PlayerModel
import app.learnbrowser.R
import app.learnbrowser.files.Area
import app.learnbrowser.files.Entry
import app.learnbrowser.web.LocalPlayer
import app.learnbrowser.web.PagePlayer

/** What lies over all sections: a video on the whole screen and a file from the downloads. */
@Composable
internal fun PlayerOverlay(model: BrowserViewModel) {
    val player = model.player
    val isBusy = model.popup != null || model.explanation != null || model.chatOpen
    LaunchedEffect(isBusy) { if (!isBusy) player.goOn() }
    // The card of a word belongs to the screen on which the word was tapped.
    val screen = player.full ?: player.shown
    var wordScreen by remember { mutableStateOf(screen) }
    LaunchedEffect(screen) {
        if (wordScreen !== screen) model.closePopup()
        wordScreen = screen
    }

    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), player::fileChosen)
    LaunchedEffect(player.fileWanted) {
        // Subtitles have no type that all file managers know.
        if (player.fileWanted != null) runCatching { chooser.launch(arrayOf("*/*")) }.onFailure { player.fileChosen(null) }
    }

    player.full?.let { full ->
        WholeScreen(player) {
            BackHandler { full.leave() }
            key(full) { AndroidView({ full.view.apply { (parent as? ViewGroup)?.removeView(this) } }, Modifier.fillMaxSize()) }
            Popup(model)
        }
    }
    val shown = player.shown
    LaunchedEffect(shown, model.files.isUnlocked) { if (shown?.folder?.area == Area.PRIVATE && !model.files.isUnlocked) player.shown = null }
    if (shown != null) WholeScreen(player) {
        BackHandler { player.shown = null }
        key(shown) { LocalMedia(shown, player) { player.shown = null; model.files.openElsewhere(shown) } }
        Popup(model)
    }
}

@Composable
private fun Popup(model: BrowserViewModel) {
    val popup = model.popup ?: return
    BackHandler { model.closePopup() }
    WordPopupCard(popup, model.trying, model::trySaying.takeIf { model.canTry(popup.title) }, model::mark, model::say) { model.player.context?.let { model.explain(popup.word, popup.sentence, it) } }
}

/** Without the bars of the system, and the screen does not go dark. */
@Composable
private fun WholeScreen(player: PlayerModel, content: @Composable () -> Unit) {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        window?.decorView?.keepScreenOn = true
        onDispose {
            bars?.show(WindowInsetsCompat.Type.systemBars())
            window?.decorView?.keepScreenOn = false
            player.isTurned = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(player.isTurned) {
        activity ?: return@LaunchedEffect
        val isWide = activity.resources.configuration.run { screenWidthDp > screenHeightDp }
        if (player.isTurned) activity.requestedOrientation = if (isWide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) { content() }
}

@Composable
private fun LocalMedia(entry: Entry, player: PlayerModel, onElsewhere: () -> Unit) {
    val context = LocalContext.current
    if (entry.address == null) return
    var isBroken by remember { mutableStateOf(false) }
    val screen = remember {
        LocalPlayer(context, entry, LocalPlayer.besideOf(entry, player.others), player.target, player) { problem ->
            if (problem == LocalPlayer.Problem.NOT_PLAYED) isBroken = true else Toast.makeText(context, R.string.media_no_sound, Toast.LENGTH_LONG).show()
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(screen) {
        // Sounds go on in the background, a video that is not seen does not.
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && !entry.isSound) screen.pause() }
        owner.lifecycle.addObserver(watcher)
        onDispose { owner.lifecycle.removeObserver(watcher) }
    }
    AndroidView({ screen }, Modifier.fillMaxSize(), onRelease = LocalPlayer::close)
    if (isBroken) Column(
        Modifier.fillMaxSize().background(Color.Black).padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Text(entry.name, color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.media_not_played), color = Color.White, textAlign = TextAlign.Center)
        Button(onElsewhere) { Text(stringResource(R.string.open_elsewhere)) }
    }
}

@Composable
fun PlayerSettings(model: BrowserViewModel, onBack: () -> Unit) = Part(R.string.settings_player, onBack) {
    PlayerContent(model.player.isOn, model.player.lines, PagePlayer.isSupported, model.player::turnOn, model.player::showLines)
}

@Composable
internal fun PlayerContent(isOn: Boolean, lines: Int, isSupported: Boolean, onTurn: (Boolean) -> Unit, onLines: (Int) -> Unit) {
    if (!isSupported) Text(stringResource(R.string.player_unsupported), color = MaterialTheme.colorScheme.error)
    Option(R.string.player_on, R.string.player_on_note, isOn, onTurn, isSupported)
    Text(stringResource(R.string.player_subtitles), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    for ((value, text) in listOf(R.string.subtitles_off, R.string.subtitles_one, R.string.subtitles_two).withIndex()) Row(
        Modifier.fillMaxWidth().selectable(lines == value, isOn && isSupported, Role.RadioButton) { onLines(value) }, verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(lines == value, null, Modifier.padding(12.dp), isOn && isSupported)
        Text(stringResource(text))
    }
    Text(stringResource(R.string.subtitles_note), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
