package app.learnbrowser.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.web.PageSearch
import app.learnbrowser.web.ReaderWebView

/** Takes the place of the address while the reader looks for something on the page. */
@Composable
fun PageSearchBar(web: ReaderWebView, modifier: Modifier, onClose: () -> Unit) {
    val search = remember(web) { PageSearch(web) }
    DisposableEffect(search) { onDispose(search::close) }
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    // The keyboard would cover half of the page.
    val go = { forward: Boolean -> keyboard?.hide(); search.next(forward) }
    Bar(modifier) {
        BasicTextField(
            text, { text = it; search.find(it) }, Modifier.weight(1f).focusRequester(focus).padding(start = 16.dp, end = 8.dp),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(LocalContentColor.current),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(stringResource(R.string.find_on_page), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    field()
                }
            },
        )
        if (text.isNotEmpty()) Text(
            "${search.current}/${search.count}", style = MaterialTheme.typography.bodyMedium,
            color = if (search.count == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Arrow(R.string.find_previous, 90f, search.count > 0) { go(false) }
        Arrow(R.string.find_next, -90f, search.count > 0) { go(true) }
        BarButton(R.drawable.ic_close, R.string.find_close, onClick = onClose)
    }
}

@Composable
private fun Arrow(label: Int, turn: Float, enabled: Boolean, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(painterResource(R.drawable.ic_chevron_left), stringResource(label), Modifier.rotate(turn)) }
