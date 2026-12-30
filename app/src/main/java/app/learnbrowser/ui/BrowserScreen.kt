package app.learnbrowser.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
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
import app.learnbrowser.aloud.AloudPage
import app.learnbrowser.aloud.AloudPlace
import app.learnbrowser.aloud.AloudText
import app.learnbrowser.books.BookPages
import app.learnbrowser.data.FileOffer
import app.learnbrowser.web.BrowserTab
import app.learnbrowser.web.LoadProblem
import app.learnbrowser.web.PageState
import app.learnbrowser.web.PageTranslation
import app.learnbrowser.web.ReaderWebView
import app.learnbrowser.web.Tabs
import app.learnbrowser.web.displayAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    DisposableEffect(tabs) { onDispose { model.aloud.stop(); tabs.destroy() } }
    val tab = tabs.current
    val web = tab.web ?: return
    val url = tab.url
    /** Where the page is on the screen. */
    var pagePlace by remember { mutableStateOf(Rect.Zero) }
    var tabsButton by remember { mutableStateOf(Rect.Zero) }

    /** Words can be tapped while the page is read aloud, and the reading waits for the reader. */
    val isReading = model.aloud.state != null
    var aloudPage by remember { mutableStateOf<TabAloudPage?>(null) }
    val stopReading = { model.aloud.stop(); aloudPage = null }
    val startReading: () -> Unit = {
        model.closePopup()
        scope.launch {
            // Text that is still being replaced cannot be followed.
            tab.translation?.takeIf { it.state == PageTranslation.State.WORKING }?.let {
                Toast.makeText(context, R.string.aloud_after_translation, Toast.LENGTH_LONG).show()
                if (!it.finish()) return@launch
            }
            val text = web.startAloud()
            if (text == null || text.pieces.isEmpty()) {
                Toast.makeText(context, R.string.aloud_nothing, Toast.LENGTH_LONG).show()
            } else {
                aloudPage = TabAloudPage(web, tab, tab.url).also { model.aloud.start(text, it) }
            }
        }
    }
    val hasLeft = aloudPage?.let { page -> tabs.all.none { it.web === page.web && page.isAt(it.url) } } == true
    LaunchedEffect(hasLeft) { if (hasLeft) stopReading() }
    LaunchedEffect(model.popup != null || model.explanation != null || model.chatOpen) {
        model.aloud.hold(model.popup != null || model.explanation != null || model.chatOpen)
    }

    val showTranslation = {
        model.closePopup()
        stopReading()
        tab.translation = model.translationOf(web) { problem ->
            val text = when (problem) {
                PageTranslation.Problem.NOTHING -> R.string.page_nothing
                PageTranslation.Problem.ALREADY_NATIVE -> R.string.page_already_native
                PageTranslation.Problem.FAILED -> R.string.page_failed
            }
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }?.also { it.start() }
    }
    val showOriginal = {
        stopReading()
        tab.translation?.showOriginal()
        Unit
    }

    /** A new tab grows out of the button that opened it. */
    var growing by remember { mutableStateOf<BrowserTab?>(null) }
    val growth = remember { Animatable(0f) }
    val openNewTab = {
        model.closePopup()
        newAddress = null
        tabs.add()
        tabs.current
    }
    LaunchedEffect(web, model.translateOnTap, isReading, tab.isTranslated) {
        // A translated page is for reading and browsing: its words are not the ones being learned.
        web.translating = isReading || model.translateOnTap && !tab.isTranslated
    }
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
                    }, onRead = startReading.takeIf { url.isNotEmpty() && !isReading }, isTranslated = tab.isTranslated,
                        onTranslate = (if (tab.isTranslated) showOriginal else showTranslation).takeIf { url.isNotEmpty() })
                } else {
                    AddressInput(typed, { newAddress = it }, Modifier.weight(1f)) { newAddress = null; web.open(it) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onGloballyPositioned { pagePlace = it.boundsInRoot() }) {
                key(web) { AndroidView({ web.apply { (parent as? ViewGroup)?.removeView(this) } }, Modifier.fillMaxSize()) }
                if (url.isEmpty()) {
                    EmptyPage(model.dueCount, model::openBooks, model::startReview)
                } else {
                    // While the page is read aloud, taps translate anyway; a translated page has nothing to translate.
                    val hasButton = !isReading && !tab.isTranslated
                    TranslateButton(
                        model.translateOnTap, isShown = hasButton, Modifier.align(Alignment.BottomEnd), model::toggleTranslateOnTap,
                    )
                    Appearing(Unit.takeIf { model.showsModeHint && hasButton }) { ModeHint(model::closeModeHint) }
                }
                tab.loadProblem?.let {
                    LoadProblemView(it, Modifier.align(Alignment.BottomCenter), web::loadUrl, web::keepWaiting)
                }
                // Over the page, so that the page does not jump when the line comes and goes.
                Appearing(Unit.takeIf { tab.progress == 100 && tab.translation?.state == PageTranslation.State.WORKING }) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Appearing(tab.progress.takeIf { it < 100 }) { percent ->
                    val shown by animateFloatAsState(percent / 100f, Motion.quick(), label = "progress")
                    LinearProgressIndicator({ shown }, Modifier.fillMaxWidth())
                }
                Appearing(newAddress) { typed ->
                    AddressPanel(
                        url, tab.title, tab.icon, showPage = url.isNotEmpty() && !BookPages.isBook(url) && typed.text.isEmpty(),
                        onEdit = { newAddress = it }, onClose = { newAddress = null },
                    )
                }
                Appearing(model.popup) { popup ->
                    WordPopupCard(popup, model::mark, model::say) {
                        scope.launch { model.explain(popup.word, popup.sentence, web.seenAround(model.contextLimit(EXPLAIN_CONTEXT))) }
                    }
                }
            }
            AnimatedVisibility(isReading, enter = expandVertically(Motion.quick()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.fade())) {
                AloudBar(model.aloud, stopReading)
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
                Box(Modifier.onGloballyPositioned { tabsButton = it.boundsInRoot() }) {
                    TabsButton(
                        tabs.all.size,
                        onLongClick = {
                            scope.launch {
                                growth.snapTo(0f)
                                growing = openNewTab()
                                growth.animateTo(1f, Motion.quick())
                                growing = null
                            }
                        },
                    ) {
                        model.closePopup()
                        newAddress = null
                        tabs.takePicture()
                        tabsOpen = true
                    }
                }
            }
        }
        growing?.let { MovingPage(it, pagePlace, fade = { meltingAt(growth.value) }) { lerp(Rect(tabsButton.center, 1f), pagePlace, growth.value) } }
        if (tabsOpen) {
            TabsScreen(
                tabs.all, tab, pagePlace,
                onOpen = tabs::show,
                onClose = tabs::close,
                onAdd = openNewTab,
                onClosed = { tabsOpen = false },
            )
        }
    }

    model.fileOffer?.let { FileOfferDialog(it, model::decideOnFile) }
    model.explanation?.let {
        ExplanationSheet(
            it, model::closeExplanation, onSay = model::say, onAsk = model::askAboutExplanation, onRetry = model::continueExplanation,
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
private fun BrowserMenu(
    model: BrowserViewModel, onContents: (() -> Unit)?, onRead: (() -> Unit)?, isTranslated: Boolean, onTranslate: (() -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ model.refreshDue(); open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.menu)) }
        DropdownMenu(open, { open = false }) {
            MenuItems(model, onContents, onRead, isTranslated, onTranslate) { open = false }
        }
    }
}

@Composable
internal fun MenuItems(
    model: BrowserViewModel, onContents: (() -> Unit)?, onRead: (() -> Unit)?, isTranslated: Boolean, onTranslate: (() -> Unit)?,
    onClose: () -> Unit,
) {
    @Composable
    fun Item(icon: Int, text: String, onClick: () -> Unit) = DropdownMenuItem(
        { Text(text) }, { onClose(); onClick() },
        leadingIcon = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) },
    )
    if (onRead != null) Item(R.drawable.ic_headphones, stringResource(R.string.read_aloud), onRead)
    if (onTranslate != null) {
        if (isTranslated) Item(R.drawable.ic_file, stringResource(R.string.show_original), onTranslate)
        else Item(R.drawable.ic_translate, stringResource(R.string.translate_page), onTranslate)
    }
    if (onContents != null) Item(R.drawable.ic_list, stringResource(R.string.contents), onContents)
    if (model.dueCount > 0) {
        Item(R.drawable.ic_cards, stringResource(R.string.review_count, model.dueCount), model::startReview)
    }
    Item(R.drawable.ic_words, stringResource(R.string.my_words), model::openWords)
    Item(R.drawable.ic_book, stringResource(R.string.books), model::openBooks)
    Item(R.drawable.ic_download, stringResource(R.string.downloads), model::openDownloads)
    Item(R.drawable.ic_settings, stringResource(R.string.settings), model::openSettings)
}

/** Shows the content while there is a value, and fades it in and out. The last value stays while it goes. */
@Composable
private fun <T : Any> Appearing(value: T?, content: @Composable (T) -> Unit) {
    var last by remember { mutableStateOf(value) }
    if (value != null) last = value
    AnimatedVisibility(value != null, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) { last?.let { content(it) } }
}

/** The page of a tab that is being read. [address] follows the reading to the next chapters. */
private class TabAloudPage(val web: ReaderWebView, private val tab: BrowserTab, address: String) : AloudPage {
    private var address = address
    private var isMoving = false

    /** The tab learns its new address a little later than this page. */
    fun isAt(url: String): Boolean {
        val isHere = url.substringBefore('#') == address.substringBefore('#')
        if (isHere) isMoving = false
        return isHere || isMoving
    }

    override fun show(place: AloudPlace) = web.showAloud(place)
    override fun hide() = web.stopAloud()
    override suspend fun next(): AloudText? {
        val wasTranslated = tab.isTranslated
        return web.nextAloud(onOpen = { address = it; isMoving = true }) {
            // A book that is read in translation goes on in translation.
            if (wasTranslated) tab.translation?.run { start(); finish() }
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
    private var tap: Job? = null

    override fun onTap(x: Float, y: Float, isSecond: Boolean) {
        if (isSecond && model.aloud.state != null) return readFrom(x, y)
        // The first tap outside the pop-up only closes it.
        if (model.popup != null) return onMoved()
        val language = model.languages?.target?.code ?: return
        val time = SystemClock.uptimeMillis()
        tap = scope.launch {
            val web = tab.web ?: return@launch
            if (tab.isTranslated) return@launch
            // At once, so that the page does not move away from under the finger.
            model.aloud.hold(true)
            // A chapter ends with a link to the next one; it works without leaving the translate mode.
            val followed = web.followBookLink(x, y)
            val word = if (followed) null else web.wordAt(x, y, language)
            // While a page is read aloud, taps translate without the mode, so there is nothing to explain.
            if (model.aloud.state == null) model.countTap(foundWord = followed || word != null)
            // The word is marked already; its translation would only flash if this becomes a double tap.
            if (word != null && model.aloud.state != null) {
                delay(time + ViewConfiguration.getDoubleTapTimeout() - SystemClock.uptimeMillis())
            }
            if (word != null) model.openPopup(word) else model.aloud.hold(false)
        }
    }

    /** A double tap while the page is read aloud: the reading goes on from this word. */
    private fun readFrom(x: Float, y: Float) {
        val language = model.languages?.target?.code ?: return
        scope.launch {
            val web = tab.web ?: return@launch
            // Text that is not read, such as a menu, is only translated.
            val (piece, letter) = web.aloudAt(x, y, language) ?: return@launch
            tap?.cancel()
            model.aloud.readFrom(piece, letter)
            model.closePopup()
            web.clearHighlight()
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

    override fun onFile(offer: FileOffer) {
        if (tab === tabs().current) model.offerFile(offer)
    }

    override fun onPageCrashed() {
        if (tab === tabs().current) model.closePopup()
        tabs().crashed(tab)
    }
}

/** How far the button goes down to be out of sight: its size, the space under it and its shadow. */
private val BUTTON_WAY = 88.dp

/** Switches between browsing and translating. Filled with colour while taps translate. Hides under the page. */
@Composable
private fun TranslateButton(on: Boolean, isShown: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (on) colors.primary else colors.surfaceContainerHighest, Motion.quick(), label = "fill")
    val ink by animateColorAsState(if (on) colors.onPrimary else colors.onSurfaceVariant, Motion.quick(), label = "ink")
    val way by animateFloatAsState(if (isShown) 0f else 1f, if (isShown) Motion.springIn() else Motion.springOut(), label = "way")
    if (!isShown && way >= 1f) return
    FloatingActionButton(
        { if (isShown) onClick() },
        modifier.graphicsLayer { translationY = way * BUTTON_WAY.toPx() }.padding(16.dp).semantics { toggleableState = ToggleableState(on) },
        shape = CircleShape,
        containerColor = fill,
        contentColor = ink,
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
