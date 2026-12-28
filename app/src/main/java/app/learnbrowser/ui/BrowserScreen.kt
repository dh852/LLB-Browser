package app.learnbrowser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.Screen
import app.learnbrowser.web.PageState
import app.learnbrowser.web.ReaderWebView
import app.learnbrowser.web.addressToUrl
import kotlinx.coroutines.launch

/**
 * How many characters of read text go to the AI. Together with the answer they must fit into
 * [app.learnbrowser.ai.ComputerAiService.CONTEXT_TOKENS].
 */
private const val EXPLAIN_CONTEXT = 8_000
private const val CHAT_CONTEXT = 24_000

/** In these languages one character takes about as much of the model's memory as three Latin ones. */
private val DENSE_SCRIPTS = setOf("ja", "zh", "ko", "th")

private fun BrowserViewModel.contextLimit(chars: Int) =
    if (languages?.target?.code in DENSE_SCRIPTS) chars / 3 else chars

@Composable
fun BrowserScreen(model: BrowserViewModel, linkToOpen: String?, onLinkOpened: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(100) }

    var crashes by remember { mutableIntStateOf(0) }

    val context = LocalContext.current
    val web = remember(crashes) {
        lateinit var view: ReaderWebView
        view = ReaderWebView(
            context,
            object : ReaderWebView.Listener {
                override fun onTap(x: Float, y: Float) {
                    scope.launch {
                        val language = model.languages?.target?.code
                        val word = if (model.translateOnTap && language != null) view.wordAt(x, y, language) else null
                        if (word != null) model.openPopup(word) else model.closePopup()
                    }
                }

                override fun onMoved() {
                    if (model.popup != null) model.closePopup()
                }

                override fun onExplainSelection() {
                    scope.launch {
                        val selected = view.selectedText() ?: return@launch
                        model.explain(selected.text, selected.sentence, view.seenAround(model.contextLimit(EXPLAIN_CONTEXT)))
                    }
                }

                override fun onPageChanged(page: PageState) {
                    if (page.url != url) model.closePopup()
                    url = page.url
                    canGoBack = page.canGoBack
                    canGoForward = page.canGoForward
                    model.onPageChanged(page.url)
                }

                override fun onProgress(percent: Int) {
                    progress = percent
                }

                override fun onPageCrashed() {
                    model.closePopup()
                    url = ""
                    canGoBack = false
                    canGoForward = false
                    progress = 100
                    crashes++
                }
            },
        )
        view
    }
    DisposableEffect(web) { onDispose { web.destroy() } }
    LaunchedEffect(model.popup == null) { if (model.popup == null) web.clearHighlight() }
    // Opens the last page again after a restart. After one crash the page gets a second chance,
    // then the start screen is shown, so that a broken page cannot crash in a loop.
    LaunchedEffect(web) { if (linkToOpen == null && crashes < 2) model.lastUrl?.let(web::loadUrl) }
    LaunchedEffect(linkToOpen) {
        if (linkToOpen != null) {
            web.loadUrl(linkToOpen)
            onLinkOpened()
        }
    }

    BackHandler(canGoBack) { web.goBack() }
    BackHandler(model.popup != null) { model.closePopup() }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                AddressField(url, Modifier.weight(1f)) { web.loadUrl(it) }
                BrowserMenu(model, onReload = web::reload)
            }
            if (progress < 100) LinearProgressIndicator({ progress / 100f }, Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                key(web) { AndroidView({ web }, Modifier.fillMaxSize()) }
                if (url.isEmpty()) EmptyPage()
                model.popup?.let { popup ->
                    WordPopupCard(popup, model::mark) {
                        scope.launch { model.explain(popup.word, popup.sentence, web.seenAround(model.contextLimit(EXPLAIN_CONTEXT))) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceAround) {
                BarButton(R.drawable.ic_back, R.string.back, canGoBack) { web.goBack() }
                BarButton(R.drawable.ic_forward, R.string.forward, canGoForward) { web.goForward() }
                BarButton(R.drawable.ic_chat, R.string.chat) { model.closePopup(); model.chatOpen = true }
                BarButton(R.drawable.ic_book, R.string.my_words) { model.loadWords(); model.screen = Screen.WORDS }
            }
        }
    }

    model.explanation?.let {
        ExplanationSheet(
            it, model::closeExplanation, onRetry = model::explainAgain,
            onOpenSettings = { model.closeExplanation(); model.openSettings() },
        )
    }
    if (model.chatOpen) {
        ChatSheet(
            messages = model.chat,
            answer = model.chatAnswer,
            onSend = { scope.launch { model.send(it, web.seenText(model.contextLimit(CHAT_CONTEXT))) } },
            onRetry = { scope.launch { model.answerChat(web.seenText(model.contextLimit(CHAT_CONTEXT))) } },
            onClear = model::clearChat,
            onClose = { model.chatOpen = false },
            onOpenSettings = { model.chatOpen = false; model.openSettings() },
        )
    }
}

@Composable
private fun AddressField(url: String, modifier: Modifier, onGo: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var value by remember { mutableStateOf(TextFieldValue()) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(url, editing) {
        value = TextFieldValue(url, if (editing) TextRange(0, url.length) else TextRange.Zero)
    }
    TextField(
        value = value,
        onValueChange = { value = it },
        modifier = modifier.onFocusChanged { editing = it.isFocused },
        placeholder = { Text(stringResource(R.string.address_hint), maxLines = 1) },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = {
            addressToUrl(value.text)?.let(onGo)
            focus.clearFocus()
        }),
    )
}

@Composable
private fun BrowserMenu(model: BrowserViewModel, onReload: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.menu)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.reload)) }, { open = false; onReload() })
            DropdownMenuItem(
                { Text(stringResource(R.string.translate_on_tap)) },
                { open = false; model.toggleTranslateOnTap() },
                trailingIcon = { Checkbox(model.translateOnTap, onCheckedChange = null) },
            )
            DropdownMenuItem({ Text(stringResource(R.string.settings)) }, { open = false; model.openSettings() })
        }
    }
}

@Composable
private fun EmptyPage() = Surface(Modifier.fillMaxSize()) {
    Column(
        Modifier.padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(R.drawable.ic_book), null, Modifier.size(56.dp), MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(stringResource(R.string.empty_text), textAlign = TextAlign.Center)
    }
}

@Composable
private fun BarButton(icon: Int, label: Int, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(label)) }
