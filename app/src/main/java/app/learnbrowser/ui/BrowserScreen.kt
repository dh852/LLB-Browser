package app.learnbrowser.ui

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.books.BookPages
import app.learnbrowser.web.BrowserTab
import app.learnbrowser.web.LoadProblem
import app.learnbrowser.web.PageState
import app.learnbrowser.web.ReaderWebView
import app.learnbrowser.web.Tabs
import app.learnbrowser.web.displayAddress
import kotlinx.coroutines.CoroutineScope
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
    /** What is typed into the address field, or null when it only shows where the reader is. */
    var newAddress by remember { mutableStateOf<TextFieldValue?>(null) }
    var tabsOpen by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val tabs = remember {
        lateinit var tabs: Tabs
        tabs = Tabs(
            model.savedTabs, model.savedCurrentTab,
            createWeb = { tab -> ReaderWebView(context, TabListener(model, scope, tab) { tabs }, model.bookPages) },
            save = model::saveTabs,
        )
        tabs
    }
    DisposableEffect(tabs) { onDispose { tabs.destroy() } }
    val tab = tabs.current
    val web = tab.web ?: return
    val url = tab.url
    val openNewTab = {
        model.closePopup()
        newAddress = null
        tabsOpen = false
        tabs.add()
    }
    LaunchedEffect(web, model.translateOnTap) { web.translating = model.translateOnTap }
    LaunchedEffect(web, model.learningWords) {
        model.languages?.let { web.setLearning(model.learningWords, it.target.code) }
    }
    LaunchedEffect(model.popup == null) { if (model.popup == null) web.clearHighlight() }
    LaunchedEffect(linkToOpen) {
        if (linkToOpen != null) {
            tabsOpen = false
            newAddress = null
            // A link from another app does not replace what is being read.
            if (url.isEmpty()) web.open(linkToOpen) else tabs.add(linkToOpen)
            onLinkOpened()
        }
    }
    LaunchedEffect(model.bookToShow) {
        val address = model.bookToShow ?: return@LaunchedEffect
        tabsOpen = false
        newAddress = null
        val id = BookPages.idOf(address.toUri())
        val open = tabs.all.firstOrNull { BookPages.idOf(it.url.toUri()) == id }
        when {
            open != null -> tabs.show(open)
            url.isEmpty() -> web.loadUrl(address)
            else -> tabs.add(address)
        }
        model.bookToShow = null
    }

    BackHandler(tab.canGoBack) { web.goBack() }
    BackHandler(model.popup != null) { model.closePopup() }
    BackHandler(newAddress != null) { newAddress = null }
    BackHandler(tabsOpen) { tabsOpen = false }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val typed = newAddress
                if (typed == null) {
                    AddressLabel(
                        url, tab.title, loading = tab.progress < 100, Modifier.weight(1f),
                        onEdit = { model.closePopup(); newAddress = TextFieldValue() },
                        onStop = { web.stop(); tab.progress = 100 },
                        onReload = { tab.loadProblem?.let { web.loadUrl(it.url) } ?: web.reload() },
                    )
                    BrowserMenu(model, onContents = BookPages.idOf(url.toUri())?.let { id ->
                        { model.closePopup(); web.loadUrl(model.bookPages.contentsUrl(id)) }
                    })
                } else {
                    AddressInput(typed, { newAddress = it }, Modifier.weight(1f)) { newAddress = null; web.open(it) }
                }
            }
            if (tab.progress < 100) LinearProgressIndicator({ tab.progress / 100f }, Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                key(web) { AndroidView({ web.apply { (parent as? ViewGroup)?.removeView(this) } }, Modifier.fillMaxSize()) }
                if (url.isEmpty()) {
                    EmptyPage(model.dueCount, model::openBooks, model::startReview)
                } else {
                    TranslateButton(model.translateOnTap, Modifier.align(Alignment.BottomEnd), model::toggleTranslateOnTap)
                }
                tab.loadProblem?.let {
                    LoadProblemView(it, Modifier.align(Alignment.BottomCenter), web::loadUrl, web::keepWaiting)
                }
                newAddress?.let { typed ->
                    AddressPanel(
                        url, tab.title, tab.icon, showPage = url.isNotEmpty() && !BookPages.isBook(url) && typed.text.isEmpty(),
                        onEdit = { newAddress = it }, onClose = { newAddress = null },
                    )
                }
                model.popup?.let { popup ->
                    WordPopupCard(popup, model::mark, model::say) {
                        scope.launch { model.explain(popup.word, popup.sentence, web.seenAround(model.contextLimit(EXPLAIN_CONTEXT))) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                BarButton(R.drawable.ic_chevron_left, R.string.back, tab.canGoBack) { web.goBack() }
                // At the end of the history there is nowhere to go forward, so the way home takes this place.
                if (tab.canGoForward) {
                    BarButton(R.drawable.ic_chevron_right, R.string.forward) { web.goForward() }
                } else {
                    BarButton(R.drawable.ic_home, R.string.home, enabled = url.isNotEmpty()) { newAddress = null; web.openStart() }
                }
                BarButton(R.drawable.ic_chat, R.string.chat) { model.closePopup(); model.chatOpen = true }
                TabsButton(tabs.all.size, onLongClick = openNewTab) {
                    model.closePopup()
                    newAddress = null
                    tabs.takePicture()
                    tabsOpen = true
                }
            }
        }
        if (tabsOpen) {
            TabsScreen(
                tabs.all, tab,
                onOpen = { tabsOpen = false; tabs.show(it) },
                onClose = tabs::close,
                onAdd = openNewTab,
            )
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
private fun BrowserMenu(model: BrowserViewModel, onContents: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ model.refreshDue(); open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.menu)) }
        DropdownMenu(open, { open = false }) {
            if (onContents != null) DropdownMenuItem({ Text(stringResource(R.string.contents)) }, { open = false; onContents() })
            if (model.dueCount > 0) {
                DropdownMenuItem({ Text(stringResource(R.string.review_count, model.dueCount)) }, { open = false; model.startReview() })
            }
            DropdownMenuItem({ Text(stringResource(R.string.my_words)) }, { open = false; model.openWords() })
            DropdownMenuItem({ Text(stringResource(R.string.books)) }, { open = false; model.openBooks() })
            DropdownMenuItem({ Text(stringResource(R.string.settings)) }, { open = false; model.openSettings() })
        }
    }
}

/** Passes on what happens in one tab. Only the tab on the screen can touch the pop-up. */
private class TabListener(
    private val model: BrowserViewModel,
    private val scope: CoroutineScope,
    private val tab: BrowserTab,
    private val tabs: () -> Tabs,
) : ReaderWebView.Listener {
    override fun onTap(x: Float, y: Float) {
        // The first tap outside the pop-up only closes it.
        if (model.popup != null) return onMoved()
        val language = model.languages?.target?.code ?: return
        scope.launch {
            val web = tab.web ?: return@launch
            // A chapter ends with a link to the next one; it works without leaving the translate mode.
            if (!web.followBookLink(x, y)) web.wordAt(x, y, language)?.let(model::openPopup)
        }
    }

    override fun onMoved() {
        if (model.popup == null) return
        model.closePopup()
        tab.web?.clearHighlight()
    }

    override fun onExplainSelection() {
        scope.launch {
            val web = tab.web ?: return@launch
            val selected = web.selectedText() ?: return@launch
            model.explain(selected.text, selected.sentence, web.seenAround(model.contextLimit(EXPLAIN_CONTEXT)))
        }
    }

    override fun onPageChanged(page: PageState) {
        if (page.url != tab.url && tab === tabs().current) model.closePopup()
        if (displayAddress(page.url).first != displayAddress(tab.url).first) tab.icon = null
        tab.url = page.url
        tab.title = page.title
        tab.canGoBack = page.canGoBack
        tab.canGoForward = page.canGoForward
        tabs().changed()
    }

    override fun onIcon(icon: Bitmap) {
        tab.icon = icon
    }

    override fun onProgress(percent: Int) {
        tab.progress = percent
    }

    override fun onLoadProblem(problem: LoadProblem?) {
        tab.loadProblem = problem
    }

    override fun onPageCrashed() {
        if (tab === tabs().current) model.closePopup()
        tabs().crashed(tab)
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
private fun EmptyPage(dueCount: Int, onBooks: () -> Unit, onReview: () -> Unit) = Surface(Modifier.fillMaxSize()) {
    Column(
        Modifier.padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(R.drawable.ic_book), null, Modifier.size(56.dp), MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(stringResource(R.string.empty_text), textAlign = TextAlign.Center)
        FilledTonalButton(onBooks) { Text(stringResource(R.string.books)) }
        if (dueCount > 0) FilledTonalButton(onReview) { Text(stringResource(R.string.review_count, dueCount)) }
    }
}

@Composable
internal fun BarButton(icon: Int, label: Int, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(label)) }
