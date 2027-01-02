package app.learnbrowser.ui

import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import app.learnbrowser.data.Suggestion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.heightIn
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.shareChooser
import app.learnbrowser.books.BookPages
import app.learnbrowser.web.addressToUrl
import app.learnbrowser.web.displayAddress

private val BarShape = RoundedCornerShape(24.dp)

/** The address of the open page. A tap starts typing a new one, a long press copies this one. */
@Composable
fun AddressLabel(
    url: String,
    title: String,
    loading: Boolean,
    modifier: Modifier,
    onSite: () -> Unit,
    onEdit: () -> Unit,
    onStop: () -> Unit,
    onReload: () -> Unit,
) = Bar(modifier) {
    val context = LocalContext.current
    val isSite = url.isNotEmpty() && !BookPages.isBook(url)
    if (isSite) {
        val isSecure = url.startsWith("https:")
        IconButton(onSite) {
            Icon(
                painterResource(if (isSecure) R.drawable.ic_site_settings else R.drawable.ic_lock_open), stringResource(R.string.site_info), Modifier.size(20.dp),
                if (isSecure) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
    }
    Box(
        Modifier
            .weight(1f)
            .fillMaxSize()
            .combinedClickable(
                onClickLabel = stringResource(R.string.address_hint),
                onLongClickLabel = stringResource(R.string.copy_link),
                onLongClick = if (url.isEmpty() || BookPages.isBook(url)) null else ({ copyLink(context, url) }),
                onClick = onEdit,
            )
            .padding(start = if (isSite) 0.dp else 20.dp),
        Alignment.CenterStart,
    ) {
        if (url.isEmpty()) {
            Text(stringResource(R.string.address_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        } else if (BookPages.isBook(url)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            val (host, rest) = displayAddress(url)
            Text(
                buildAnnotatedString {
                    append(host)
                    withStyle(SpanStyle(MaterialTheme.colorScheme.onSurfaceVariant)) { append(rest) }
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    when {
        loading -> BarButton(R.drawable.ic_close, R.string.stop_loading, onClick = onStop)
        url.isNotEmpty() -> BarButton(R.drawable.ic_reload, R.string.reload, onClick = onReload)
    }
}

/**
 * The same place while a new address is being typed. The rest of a known address is shown after the text as if it
 * were selected, but it is not in the field: the keyboard would lose the word that it is making.
 * @param complete gives the site whose address begins with this text
 */
@Composable
fun AddressInput(
    value: TextFieldValue, onChange: (TextFieldValue) -> Unit, modifier: Modifier, complete: (String) -> Suggestion?, onGo: (String) -> Unit,
) =
    Bar(modifier) {
        /** The reader has erased the rest of the address, so it does not come back until more is typed. */
        var isPlain by remember { mutableStateOf(value.text.isNotEmpty()) }
        val site = if (isPlain || value.selection.end < value.text.length) null else complete(value.text)
        val mark = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        BasicTextField(
            value,
            { new ->
                if (site != null && new.text == value.text.dropLast(1)) {
                    isPlain = true
                    onChange(value.copy(composition = null))
                } else {
                    isPlain = new.text.length < value.text.length || isPlain && new.text == value.text
                    onChange(new)
                }
            },
            Modifier.weight(1f).focusRequester(focus),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(LocalContentColor.current),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { (site?.url ?: addressToUrl(value.text))?.let(onGo) }),
            visualTransformation = if (site == null) VisualTransformation.None else Completion(site.text.drop(value.text.length), mark),
            decorationBox = { field ->
                Box(Modifier.fillMaxSize().padding(start = 20.dp), Alignment.CenterStart) {
                    if (value.text.isEmpty()) {
                        Text(stringResource(R.string.address_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    field()
                }
            },
        )
        if (value.text.isNotEmpty()) {
            BarButton(R.drawable.ic_close, R.string.clear_address) { onChange(TextFieldValue()) }
        }
    }

/** Adds [rest] to what is seen. The cursor cannot go into it. */
internal data class Completion(private val rest: String, private val mark: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString) = TransformedText(
        buildAnnotatedString { append(text); withStyle(SpanStyle(background = mark)) { append(rest) } },
        object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset
            override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(text.length)
        },
    )
}

@Composable
internal fun Bar(modifier: Modifier, content: @Composable RowScope.() -> Unit) =
    Surface(modifier.height(48.dp), BarShape, MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(verticalAlignment = Alignment.CenterVertically, content = content)
    }

/** Covers the page while an address is typed. Until then it keeps the open page at hand. */
@Composable
fun AddressPanel(
    url: String,
    title: String,
    icon: Bitmap?,
    showPage: Boolean,
    onEdit: (TextFieldValue) -> Unit,
    onClose: () -> Unit,
) = Surface(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)) {
    if (!showPage) return@Surface
    val context = LocalContext.current
    Box(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
        Surface(shape = BarShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PageIcon(icon, isHome = false, Modifier.size(28.dp))
                Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = onClose).padding(horizontal = 14.dp, vertical = 12.dp)) {
                    val (host, rest) = displayAddress(url)
                    Text(pageTitle(title, url), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        host + rest, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                    )
                }
                BarButton(R.drawable.ic_share, R.string.share) { share(context, url, title) }
                BarButton(R.drawable.ic_copy, R.string.copy_link) { copyLink(context, url) }
                BarButton(R.drawable.ic_edit, R.string.edit_address) { onEdit(TextFieldValue(url, TextRange(url.length))) }
            }
        }
    }
}

/** The typed part of a line is thin and the rest is bold. The arrow puts the line into the field, to go on typing. */
@Composable
fun SuggestionList(typed: String, all: List<Suggestion>, onFill: (String) -> Unit, onOpen: (url: String) -> Unit) =
    LazyColumn(Modifier.fillMaxSize()) {
        items(all, key = { "${it.isSite} ${it.text.lowercase()}" }) { one ->
            Row(
                Modifier.fillMaxWidth().animateItem().clickable(role = Role.Button) { onOpen(one.url) }.heightIn(min = 56.dp).padding(start = 20.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(if (one.isSite) R.drawable.ic_globe else R.drawable.ic_search), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f).padding(horizontal = 20.dp, vertical = 8.dp)) {
                    if (one.title != null) Text(one.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (one.text.startsWith(typed, ignoreCase = true)) buildAnnotatedString {
                            append(one.text.take(typed.length))
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(one.text.drop(typed.length)) }
                        } else AnnotatedString(one.text),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = if (one.title == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                        color = if (one.title == null) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!one.text.equals(typed, ignoreCase = true)) IconButton({ onFill(one.text) }) {
                    Icon(painterResource(R.drawable.ic_fill), stringResource(R.string.fill_in), tint = MaterialTheme.colorScheme.primary)
                }
            }
            HorizontalDivider(Modifier.padding(start = 64.dp))
        }
    }

fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
}

private fun copyLink(context: Context, url: String) {
    copyText(context, url)
    // Newer versions of Android show what was copied themselves.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.link_copied, Toast.LENGTH_SHORT).show()
    }
}

private fun share(context: Context, url: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title)
    try {
        context.startActivity(shareChooser(context, send))
    } catch (_: ActivityNotFoundException) {
    }
}
