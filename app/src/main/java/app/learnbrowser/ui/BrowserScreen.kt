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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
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
import app.learnbrowser.web.LoadProblem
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

    var loadProblem by remember { mutableStateOf<LoadProblem?>(null) }
    var crashes by remember { mutableIntStateOf(0) }

    val context = LocalContext.current
    val web = remember(crashes) {
        lateinit var view: ReaderWebView
        view = ReaderWebView(
            context,
            object : ReaderWebView.Listener {
                override fun onTap(x: Float, y: Float) {
                    // The first tap outside the pop-up only closes it.
                    if (model.popup != null) {
                        model.closePopup()
                        return view.clearHighlight()
                    }
                    val language = model.languages?.target?.code ?: return
                    scope.launch { view.wordAt(x, y, language)?.let(model::openPopup) }
                }

                override fun onMoved() {
                    if (model.popup == null) return
                    model.closePopup()
                    view.clearHighlight()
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

                override fun onLoadProblem(problem: LoadProblem?) {
                    loadProblem = problem
                }

                override fun onPageCrashed() {
                    loadProblem = null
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
    LaunchedEffect(web, model.translateOnTap) { web.translating = model.translateOnTap }
    LaunchedEffect(web, model.learningWords) {
        model.languages?.let { web.setLearning(model.learningWords, it.target.code) }
    }
    LaunchedEffect(model.popup == null) { if (model.popup == null) web.clearHighlight() }
    // Opens the last page again after a restart. After one crash the page gets a second chance,
    // then the start screen is shown, so that a broken page cannot crash in a loop.
    LaunchedEffect(web) { if (linkToOpen == null && crashes < 2) model.lastUrl?.let(web::open) }
    LaunchedEffect(linkToOpen) {
        if (linkToOpen != null) {
            web.open(linkToOpen)
            onLinkOpened()
        }
    }

    BackHandler(canGoBack) { web.goBack() }
    BackHandler(model.popup != null) { model.closePopup() }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                AddressField(
                    url, Modifier.weight(1f), loading = progress < 100,
                    onGo = web::open,
                    onStop = { web.stop(); progress = 100 },
                    onReload = { loadProblem?.let { web.loadUrl(it.url) } ?: web.reload() },
                )
                BrowserMenu(model)
            }
            if (progress < 100) LinearProgressIndicator({ progress / 100f }, Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                key(web) { AndroidView({ web }, Modifier.fillMaxSize()) }
                if (url.isEmpty()) {
                    EmptyPage()
                } else {
                    TranslateButton(model.translateOnTap, Modifier.align(Alignment.BottomEnd), model::toggleTranslateOnTap)
                }
                loadProblem?.let {
                    LoadProblemView(it, Modifier.align(Alignment.BottomCenter), web::loadUrl, web::keepWaiting)
                }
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
            it, model::closeExplanation, onAsk = model::askAboutExplanation, onRetry = model::continueExplanation,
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
private fun AddressField(
    url: String,
    modifier: Modifier,
    loading: Boolean,
    onGo: (String) -> Unit,
    onStop: () -> Unit,
    onReload: () -> Unit,
) {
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
        trailingIcon = {
            when {
                editing -> if (value.text.isNotEmpty()) {
                    BarButton(R.drawable.ic_close, R.string.clear_address) { value = TextFieldValue() }
                }
                loading -> BarButton(R.drawable.ic_close, R.string.stop_loading, onClick = onStop)
                url.isNotEmpty() -> BarButton(R.drawable.ic_reload, R.string.reload, onClick = onReload)
            }
        },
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
private fun BrowserMenu(model: BrowserViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.menu)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.settings)) }, { open = false; model.openSettings() })
        }
    }
}

/** Switches between browsing and translating. Filled with colour while taps translate. */
@Composable
private fun TranslateButton(on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FloatingActionButton(
        onClick,
        modifier.padding(16.dp).semantics { toggleableState = ToggleableState(on) },
        shape = CircleShape,
        containerColor = if (on) colors.primary else colors.surfaceContainerHighest,
        contentColor = if (on) colors.onPrimary else colors.onSurfaceVariant,
    ) { Icon(painterResource(R.drawable.ic_translate), stringResource(R.string.translate_on_tap)) }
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
