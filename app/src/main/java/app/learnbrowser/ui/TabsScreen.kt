package app.learnbrowser.ui

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.learnbrowser.R
import app.learnbrowser.web.BrowserTab
import app.learnbrowser.web.displayAddress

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

@Composable
fun TabsScreen(
    tabs: List<BrowserTab>,
    current: BrowserTab,
    onOpen: (BrowserTab) -> Unit,
    onClose: (BrowserTab) -> Unit,
    onAdd: () -> Unit,
) = Surface(Modifier.fillMaxSize()) {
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
            items(tabs) { tab -> TabCard(tab, tab === current, { onOpen(tab) }, { onClose(tab) }) }
        }
        FloatingActionButton(
            onAdd,
            Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primary,
        ) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.new_tab)) }
    }
}

@Composable
private fun TabCard(tab: BrowserTab, isCurrent: Boolean, onOpen: () -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier
            .then(if (isCurrent) Modifier.border(3.dp, colors.primary, CardShape) else Modifier)
            .clip(CardShape)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { selected = isCurrent },
        CardShape,
        colors.surfaceContainerHighest,
    ) {
        Column {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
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
            Box(Modifier.fillMaxWidth().aspectRatio(0.95f), Alignment.Center) {
                val picture = tab.picture
                if (picture != null && tab.url.isNotEmpty()) {
                    Image(
                        picture.asImageBitmap(), null, Modifier.fillMaxSize(),
                        alignment = Alignment.TopCenter, contentScale = ContentScale.Crop,
                    )
                } else {
                    Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
                        Box(contentAlignment = Alignment.Center) { PageIcon(tab.icon, tab.url.isEmpty(), Modifier.size(40.dp)) }
                    }
                }
            }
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
