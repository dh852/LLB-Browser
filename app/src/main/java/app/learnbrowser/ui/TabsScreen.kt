package app.learnbrowser.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.learnbrowser.R
import app.learnbrowser.web.BrowserTab
import app.learnbrowser.web.displayAddress
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val CardShape = RoundedCornerShape(18.dp)

/** How many tabs are open. A tap shows them, a long press opens a new one. */
@Composable
fun TabsButton(count: Int, onLongClick: () -> Unit, onClick: () -> Unit) {
    val label = stringResource(R.string.tabs_count, count)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = stringResource(R.string.new_tab),
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Box(Modifier.size(24.dp).border(2.dp, LocalContentColor.current, RoundedCornerShape(7.dp)), Alignment.Center) {
            Text(
                if (count > 99) "∞" else "$count",
                Modifier.clearAndSetSemantics {},
                fontSize = if (count > 9) 10.sp else 12.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * All tabs. The page shrinks into its card when this opens, and a card grows into the page when it is chosen.
 *
 * @param page where the page is on the screen
 * @param onOpen brings the tab to the screen underneath, before its card has grown
 * @param onAdd the same for a new tab, which it returns
 * @param onClosed the card has grown and this screen is no longer needed
 */
@Composable
fun TabsScreen(
    tabs: List<BrowserTab>,
    current: BrowserTab,
    page: Rect,
    onOpen: (BrowserTab) -> Unit,
    onClose: (BrowserTab) -> Unit,
    onAdd: () -> BrowserTab,
    onClosed: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val cards = remember { mutableStateMapOf<Int, Rect>() }
    var button by remember { mutableStateOf(page) }
    /** 1 is the page in its full size, 0 is the picture on its card. */
    val size = remember { Animatable(1f) }
    var moving by remember { mutableStateOf<BrowserTab?>(current) }
    var leaving by remember { mutableStateOf(false) }
    val from = remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(Unit) {
        // The place of the card is known only after the first frame.
        withFrameNanos {}
        size.animateTo(0f, Motion.quick())
        if (!leaving) moving = null
    }
    fun leave(place: Rect?, open: () -> BrowserTab) {
        if (leaving) return
        leaving = true
        scope.launch {
            size.snapTo(0f)
            from.value = place
            moving = open()
            // Opening a page is heavy work; the movement starts after it.
            withFrameNanos {}
            withFrameNanos {}
            size.animateTo(1f, Motion.quick())
            onClosed()
        }
    }
    BackHandler { leave(cards[current.id]) { current } }

    Box(Modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - size.value }) {
            TabsGrid(
                tabs, current, hidden = moving,
                onPlaced = { tab, place -> cards[tab.id] = place },
                onButtonPlaced = { button = it },
                onOpen = { tab -> leave(cards[tab.id]) { tab.also(onOpen) } },
                onClose = { if (!leaving) onClose(it) },
                onAdd = { leave(Rect(button.center, 1f), onAdd) },
            )
        }
        moving?.let { tab ->
            MovingPage(tab, page, fade = { if (leaving) meltingAt(size.value) else 1f }) { lerp(from.value ?: cards[tab.id] ?: Rect(page.center, page.minDimension / 3), page, size.value) }
        }
    }
}

/** A picture of the page on its way between two places. Only drawing changes on the way, so that it stays smooth. */
@Composable
internal fun MovingPage(tab: BrowserTab, page: Rect, fade: () -> Float, place: () -> Rect) {
    if (page.width <= 0f || page.height <= 0f) return
    val density = LocalDensity.current
    Box(
        with(density) {
            Modifier.offset { IntOffset(page.left.roundToInt(), page.top.roundToInt()) }.size(page.width.toDp(), page.height.toDp())
        }.graphicsLayer {
            val now = place()
            val scale = now.width / page.width
            alpha = fade()
            transformOrigin = TransformOrigin(0f, 0f)
            translationX = now.left - page.left
            translationY = now.top - page.top
            scaleX = scale
            scaleY = scale
            clip = true
            shadowElevation = 6.dp.toPx()
            // The page is taller than its card, so its lower part is cut off on the way.
            shape = GenericShape { size, _ ->
                val full = ((now.width - CARD_WIDTH_GUESS * page.width) / (page.width * (1 - CARD_WIDTH_GUESS))).coerceIn(0f, 1f)
                val radius = 18.dp.toPx() * (1 - full) / scale.coerceAtLeast(0.05f)
                addRoundRect(RoundRect(0f, 0f, size.width, (now.height / scale).coerceAtMost(size.height), CornerRadius(radius)))
            }
        },
    ) { PagePicture(tab, iconSize = 56.dp) }
}

/** Near the end the picture gives way to the real page under it, which can look a little different. */
internal fun meltingAt(size: Float) = ((1f - size) / 0.25f).coerceIn(0f, 1f)

/** Used only for how round the corners are on the way. */
private const val CARD_WIDTH_GUESS = 0.45f

@Composable
private fun TabsGrid(
    tabs: List<BrowserTab>,
    current: BrowserTab,
    hidden: BrowserTab?,
    onPlaced: (BrowserTab, Rect) -> Unit,
    onButtonPlaced: (Rect) -> Unit,
    onOpen: (BrowserTab) -> Unit,
    onClose: (BrowserTab) -> Unit,
    onAdd: () -> Unit,
) {
    Box(Modifier.safeDrawingPadding()) {
        LazyVerticalGrid(
            GridCells.Adaptive(130.dp),
            Modifier.fillMaxSize(),
            state = rememberLazyGridState(initialFirstVisibleItemIndex = tabs.indexOf(current).coerceAtLeast(0)),
            // Room for the button, so that it never hides the last tab.
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(tabs, key = { it.id }) { tab ->
                TabCard(
                    tab, tab === current, { onOpen(tab) }, { onClose(tab) },
                    Modifier.animateItem(),
                    Modifier.onGloballyPositioned { onPlaced(tab, it.boundsInRoot()) }
                        .graphicsLayer { alpha = if (tab === hidden) 0f else 1f },
                )
            }
        }
        FloatingActionButton(
            onAdd,
            Modifier.align(Alignment.BottomEnd).padding(16.dp).onGloballyPositioned { onButtonPlaced(it.boundsInRoot()) },
            containerColor = MaterialTheme.colorScheme.primary,
        ) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.new_tab)) }
    }
}

@Composable
private fun TabCard(tab: BrowserTab, isCurrent: Boolean, onOpen: () -> Unit, onClose: () -> Unit, modifier: Modifier, pictureModifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier
            .then(if (isCurrent) Modifier.border(3.dp, colors.primary, CardShape) else Modifier)
            .clip(CardShape)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { selected = isCurrent },
        CardShape,
        colors.surfaceContainerHighest,
    ) {
        Column {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tab.isPrivate) Icon(painterResource(R.drawable.ic_incognito), stringResource(R.string.private_tab), Modifier.padding(end = 6.dp).size(20.dp))
                PageIcon(tab.icon, tab.url.isEmpty(), Modifier.size(20.dp))
                Text(
                    when {
                        tab.url.isEmpty() -> stringResource(R.string.home)
                        else -> pageTitle(tab.title, tab.url)
                    },
                    Modifier.weight(1f).padding(start = 8.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                )
                BarButton(R.drawable.ic_close, R.string.close_tab, onClick = onClose)
            }
            Box(pictureModifier.fillMaxWidth().aspectRatio(0.95f)) { PagePicture(tab, iconSize = 40.dp) }
        }
    }
}

@Composable
private fun PagePicture(tab: BrowserTab, iconSize: Dp) {
    val picture = tab.picture
    val isHome = tab.url.isEmpty()
    Surface(
        if (isHome) Modifier.fillMaxSize().homeBackground(tab.isPrivate) else Modifier.fillMaxSize(),
        color = if (isHome) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        if (picture != null && tab.url.isNotEmpty()) {
            Image(picture.asImageBitmap(), null, alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth)
        } else {
            Box(contentAlignment = Alignment.Center) { PageIcon(tab.icon, tab.url.isEmpty(), Modifier.size(iconSize)) }
        }
    }
}

/** The icon of the site, or a general one. */
@Composable
internal fun PageIcon(icon: Bitmap?, isHome: Boolean, modifier: Modifier) {
    if (icon != null && !isHome) {
        Image(icon.asImageBitmap(), null, modifier.clip(RoundedCornerShape(5.dp)))
    } else {
        Icon(
            painterResource(if (isHome) R.drawable.ic_home else R.drawable.ic_globe), null, modifier,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A page without a title is called by its address. */
internal fun pageTitle(title: String, url: String) =
    title.takeUnless { it.isBlank() || it.startsWith("http") } ?: displayAddress(url).first
