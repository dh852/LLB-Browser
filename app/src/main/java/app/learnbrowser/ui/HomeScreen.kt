package app.learnbrowser.ui

import androidx.compose.ui.unit.Dp
import app.learnbrowser.data.Sites
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.learnbrowser.R
import app.learnbrowser.data.Bookmark
import app.learnbrowser.data.SiteStore
import app.learnbrowser.web.addressToUrl
import kotlin.math.absoluteValue

/** Soft lights over a plain colour: at the top left, on the right and at the bottom. */
private class Glow(val base: Color, val top: Color, val side: Color, val bottom: Color)

private val DarkGlow = Glow(Color(0xFF15131F), Color(0xFF6A43A8), Color(0xFF8A3A6E), Color(0xFF1E6E78))
private val LightGlow = Glow(Color(0xFFF8F4FD), Color(0xFFD3B8F5), Color(0xFFFBD3E4), Color(0xFFB5E3E6))
private val PrivateGlow = Glow(Color(0xFF131417), Color(0xFF3A3F4B), Color(0xFF26282F), Color(0xFF2B3540))

/** The background of the start screen, meant for the whole window so that nothing cuts it. */
@Composable
internal fun Modifier.homeBackground(isPrivate: Boolean): Modifier {
    val glow = if (isPrivate) PrivateGlow else if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) DarkGlow else LightGlow
    return drawBehind {
        drawRect(glow.base)
        fun light(color: Color, x: Float, y: Float, radius: Float, strength: Float) = drawRect(
            Brush.radialGradient(
                0f to color.copy(alpha = strength), 0.45f to color.copy(alpha = strength * 0.45f), 1f to color.copy(alpha = 0f),
                center = Offset(size.width * x, size.height * y), radius = size.maxDimension * radius,
            ),
        )
        light(glow.top, 0f, 0f, 0.62f, 0.95f)
        light(glow.side, 1.1f, 0.38f, 0.42f, 0.5f)
        light(glow.bottom, 0.95f, 1.05f, 0.6f, 0.85f)
    }
}

/** What the reader can do with a bookmark. */
class BookmarkActions(
    val onOpen: (Bookmark) -> Unit, val onOpenInNewTab: (Bookmark) -> Unit,
    val onAdd: (address: String, title: String) -> Unit, val onChange: (Bookmark) -> Unit, val onRemove: (Bookmark) -> Unit,
)

@Composable
fun HomeScreen(
    isPrivate: Boolean,
    bookmarks: List<Bookmark>,
    icons: Map<String, Bitmap>,
    dueCount: Int,
    onSearch: () -> Unit,
    actions: BookmarkActions,
    onBooks: () -> Unit,
    onReview: () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    /** The bookmark in the dialog; one without a number is new. */
    var edited by remember { mutableStateOf<Bookmark?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 20.dp, vertical = 16.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        if (isPrivate) {
            Icon(painterResource(R.drawable.ic_incognito), null, Modifier.size(52.dp))
            Text(stringResource(R.string.private_title), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.headlineSmall)
        } else {
            Text(stringResource(R.string.home_name), fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            Text(stringResource(R.string.home_motto), Modifier.padding(top = 2.dp), QuietInk.current, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
        Surface(
            onSearch, Modifier.padding(top = 28.dp).widthIn(max = 560.dp).fillMaxWidth().height(58.dp),
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.82f),
        ) {
            Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_search), null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.address_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (isPrivate) {
            Text(stringResource(R.string.private_text), Modifier.padding(top = 24.dp).widthIn(max = 480.dp), QuietInk.current, textAlign = TextAlign.Center)
        } else {
            val columns = 5
            val tile = ((this@BoxWithConstraints.maxWidth - 40.dp) / columns - 8.dp).coerceIn(40.dp, 60.dp)
            // The last tile adds one more, while there is room.
            val tiles: List<Bookmark?> = if (bookmarks.size < Sites.MAX_BOOKMARKS) bookmarks + null else bookmarks
            Column(Modifier.padding(top = 30.dp).widthIn(max = 620.dp), Arrangement.spacedBy(10.dp)) {
                for (line in tiles.chunked(columns)) Row(Modifier.fillMaxWidth()) {
                    for (bookmark in line) Box(Modifier.weight(1f), Alignment.TopCenter) {
                        if (bookmark == null) AddTile(tile) { edited = Bookmark(0, "", "") }
                        else BookmarkTile(bookmark, icons[SiteStore.hostOf(bookmark.url)], tile, actions) { edited = bookmark }
                    }
                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Row(Modifier.padding(top = 30.dp), Arrangement.spacedBy(10.dp)) {
                Pill(R.drawable.ic_book, stringResource(R.string.books), onBooks)
                if (dueCount > 0) Pill(R.drawable.ic_cards, stringResource(R.string.review_count, dueCount), onReview)
            }
        }
    }
    edited?.let { bookmark ->
        BookmarkDialog(bookmark, onClose = { edited = null }) { address, title ->
            if (bookmark.id == 0L) actions.onAdd(address, title) else actions.onChange(bookmark.copy(url = address, title = title))
        }
    }
}

/** Quiet text that can still be read on the colours of the background. */
private object QuietInk {
    val current: Color @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
}

private val TileShape = RoundedCornerShape(18.dp)

@Composable
private fun BookmarkTile(bookmark: Bookmark, icon: Bitmap?, size: Dp, actions: BookmarkActions, onEdit: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Tile(bookmark.title, onLongClick = { menuOpen = true }, onClick = { actions.onOpen(bookmark) }) {
        SiteTile(icon, bookmark.title, bookmark.url, size)
        DropdownMenu(menuOpen, { menuOpen = false }) {
            @Composable
            fun Item(icon: Int, text: Int, onClick: () -> Unit) = DropdownMenuItem(
                { Text(stringResource(text)) }, { menuOpen = false; onClick() },
                leadingIcon = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) },
            )
            Item(R.drawable.ic_add, R.string.open_in_new_tab) { actions.onOpenInNewTab(bookmark) }
            Item(R.drawable.ic_edit, R.string.edit, onEdit)
            Item(R.drawable.ic_delete, R.string.delete) { actions.onRemove(bookmark) }
        }
    }
}

@Composable
private fun AddTile(size: Dp, onClick: () -> Unit) = Tile(stringResource(R.string.add), onLongClick = null, onClick) {
    Surface(Modifier.size(size), TileShape, MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_add), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Tile(name: String, onLongClick: (() -> Unit)?, onClick: () -> Unit, picture: @Composable () -> Unit) = Column(
    Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick).padding(horizontal = 1.dp, vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Box { picture() }
    Text(name, Modifier.padding(top = 6.dp).widthIn(max = 70.dp), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The picture of a site: its big icon, its small one on white, or the first letter of its name. */
@Composable
internal fun SiteTile(icon: Bitmap?, title: String, url: String, size: Dp = 60.dp) {
    val hue = (SiteStore.hostOf(url).hashCode().absoluteValue % 360).toFloat()
    Surface(Modifier.size(size), TileShape, if (icon == null) Color.hsl(hue, 0.42f, 0.42f) else Color.White, Color.White) {
        Box(contentAlignment = Alignment.Center) {
            when {
                icon == null -> Text(title.trim().take(1).uppercase(), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                icon.width >= 90 -> Image(icon.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Image(icon.asImageBitmap(), null, Modifier.size(34.dp))
            }
        }
    }
}

@Composable
private fun Pill(icon: Int, text: String, onClick: () -> Unit) = Surface(
    onClick, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun BookmarkDialog(bookmark: Bookmark, onClose: () -> Unit, onSave: (address: String, title: String) -> Unit) {
    var title by remember { mutableStateOf(bookmark.title) }
    var address by remember { mutableStateOf(bookmark.url) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(if (bookmark.id == 0L) R.string.new_bookmark else R.string.edit_bookmark)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    address, { address = it }, label = { Text(stringResource(R.string.bookmark_address)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.bookmark_title)) }, singleLine = true)
            }
        },
        confirmButton = {
            val url = addressToUrl(address)
            TextButton({ onClose(); url?.let { onSave(it, title) } }, enabled = url != null) { Text(stringResource(R.string.save_bookmark)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
