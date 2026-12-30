package app.learnbrowser.ui

import android.content.Context
import android.graphics.Bitmap
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.data.SiteStore
import app.learnbrowser.data.Visit
import app.learnbrowser.web.displayAddress
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date

@Composable
fun HistoryScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.history), onBack) {
    var search by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(search) { model.sites.searchHistory(search) }
    HistoryContent(
        model.sites.history, model.sites.icons, search, { search = it }, model.sites.keepsHistory,
        onOpen = { model.openPage(it.url) }, onForget = model.sites::forget, onClear = model.sites::clear,
    )
}

@Composable
fun HistoryContent(
    visits: List<Visit>, icons: Map<String, Bitmap>, search: String, onSearch: (String) -> Unit, isKept: Boolean,
    onOpen: (Visit) -> Unit, onForget: (Visit) -> Unit, onClear: (history: Boolean, cookies: Boolean, cache: Boolean) -> Unit,
) = Column {
    val context = LocalContext.current
    var clearing by remember { mutableStateOf(false) }
    OutlinedTextField(
        search, onSearch, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        placeholder = { Text(stringResource(R.string.search_history)) }, singleLine = true, shape = RoundedCornerShape(24.dp),
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
    )
    TextButton({ clearing = true }, Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.clear_data)) }
    if (!isKept) Text(stringResource(R.string.history_off), Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
    else if (visits.isEmpty()) Text(stringResource(R.string.no_history), Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
    LazyColumn {
        for ((day, ofDay) in visits.groupBy { dayName(context, it.time) }) {
            item(key = "day $day") {
                Text(day, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
            }
            items(ofDay, key = { it.url }) { visit ->
                Row(
                    Modifier.animateItem().fillMaxWidth().clickable(role = Role.Button) { onOpen(visit) }.padding(start = 20.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PageIcon(icons[SiteStore.hostOf(visit.url)], isHome = false, Modifier.size(24.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(pageTitle(visit.title, visit.url), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val time = DateFormat.getTimeFormat(context).format(Date(visit.time))
                        Text(
                            "$time · ${displayAddress(visit.url).toList().joinToString("")}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BarButton(R.drawable.ic_close, R.string.delete) { onForget(visit) }
                }
            }
        }
    }
    if (clearing) ClearDialog({ clearing = false }, onClear)
}

/** "Today", "Yesterday" or a date. */
private fun dayName(context: Context, time: Long): String {
    val day = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (ChronoUnit.DAYS.between(day, LocalDate.now())) {
        0L -> context.getString(R.string.today)
        1L -> context.getString(R.string.yesterday)
        else -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
    }
}

@Composable
internal fun ClearDialog(onClose: () -> Unit, onClear: (history: Boolean, cookies: Boolean, cache: Boolean) -> Unit) {
    var history by remember { mutableStateOf(true) }
    var cookies by remember { mutableStateOf(false) }
    var cache by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.clear_data)) },
        text = {
            Column {
                Check(R.string.history, null, history) { history = it }
                Check(R.string.site_cookies, R.string.clear_cookies_note, cookies) { cookies = it }
                Check(R.string.cache, R.string.clear_cache_note, cache) { cache = it }
            }
        },
        confirmButton = {
            TextButton({ onClose(); onClear(history, cookies, cache) }, enabled = history || cookies || cache) { Text(stringResource(R.string.clear)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Check(title: Int, note: Int?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onChange(!on) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(on, null, Modifier.padding(end = 14.dp))
    Column {
        Text(stringResource(title), color = MaterialTheme.colorScheme.onSurface)
        if (note != null) Text(stringResource(note), style = MaterialTheme.typography.bodySmall)
    }
}
