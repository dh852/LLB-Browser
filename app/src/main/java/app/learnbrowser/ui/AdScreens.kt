package app.learnbrowser.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.adblock.AdBlocker
import app.learnbrowser.adblock.Counted
import app.learnbrowser.adblock.FilterList
import app.learnbrowser.web.Stopped
import java.text.NumberFormat

@Composable
fun AdSettings(model: BrowserViewModel, onBack: () -> Unit) = Part(R.string.settings_ads, onBack) { AdSettingsContent(model.ads) }

@Composable
fun ColumnScope.AdSettingsContent(ads: AdBlocker) {
    Counts(ads.counts)
    Heading(R.string.ads_section)
    Option(R.string.ads_on, R.string.ads_on_note, ads.isOn, ads::turn)
    Text(stringResource(R.string.ads_lists), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall)
    for (list in FilterList.entries - FilterList.COOKIES) ListOption(ads, list)
    if (ads.isOn) {
        val time = ads.renewedAt
        Text(
            when {
                ads.isLoading -> stringResource(R.string.ads_loading)
                ads.hasFailed -> stringResource(R.string.ads_failed)
                time == null -> stringResource(R.string.ads_never)
                else -> stringResource(
                    R.string.ads_renewed, DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString().lowercase(),
                )
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (ads.hasFailed && !ads.isLoading) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (ads.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else OutlinedButton({ ads.renew(isForced = true) }) { Text(stringResource(R.string.ads_renew)) }
    }
    Heading(R.string.popups_section)
    Option(R.string.popups_on, R.string.popups_on_note, ads.stopsPopups, ads::stopPopups)
    Heading(R.string.apps_section)
    Option(R.string.apps_on, R.string.apps_on_note, ads.stopsApps, ads::stopApps)
    Heading(R.string.cookies_section)
    ListOption(ads, FilterList.COOKIES)
}

@Composable
private fun ListOption(ads: AdBlocker, list: FilterList) =
    Option(list.title, list.note, ads.isOn && list in ads.lists, { ads.choose(list, it) }, isEnabled = ads.isOn)

@Composable
private fun Heading(text: Int) = Column {
    HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 14.dp))
    Text(stringResource(text), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

private val Counted.color get() = when (this) {
    Counted.ADS -> Color(0xFF8CBF6B)
    Counted.POPUPS -> Color(0xFFE0B94A)
    Counted.TRACKERS -> Color(0xFF9B82E8)
}

private val Counted.title get() = when (this) {
    Counted.ADS -> R.string.ads_count_ads
    Counted.POPUPS -> R.string.ads_count_popups
    Counted.TRACKERS -> R.string.ads_count_trackers
}

@Composable
private fun Counts(counts: Map<Counted, Int>) {
    val number = NumberFormat.getIntegerInstance()
    val total = counts.values.sum()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ads_total), Modifier.alignByBaseline())
        Text(number.format(total), Modifier.alignByBaseline(), style = MaterialTheme.typography.titleLarge)
    }
    Row(Modifier.fillMaxWidth().height(24.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        for (kind in Counted.entries) {
            val count = counts[kind] ?: 0
            // Even a small part stays visible.
            if (count > 0) Box(Modifier.weight(maxOf(count.toFloat() / total, 0.01f)).height(24.dp).background(kind.color))
        }
    }
    Row(Modifier.fillMaxWidth()) {
        for (kind in Counted.entries) Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(top = 5.dp).size(12.dp).background(kind.color, RoundedCornerShape(3.dp)))
            Column {
                Text(stringResource(kind.title), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(number.format(counts[kind] ?: 0), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** Tells that the page wanted to open something, and lets the reader allow it. */
@Composable
fun StoppedCard(stopped: Stopped, onClose: () -> Unit, onAllow: () -> Unit) = Surface(
    Modifier.fillMaxWidth().padding(12.dp), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 6.dp,
) {
    Column(Modifier.padding(start = 20.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_window_off), null, tint = MaterialTheme.colorScheme.error)
            Text(
                stringResource(if (stopped is Stopped.Window) R.string.window_stopped else R.string.app_stopped),
                Modifier.weight(1f).padding(horizontal = 16.dp),
            )
            BarButton(R.drawable.ic_close, R.string.close_panel, onClick = onClose)
        }
        TextButton(onAllow, Modifier.align(Alignment.End)) {
            Text(stringResource(if (stopped is Stopped.Window) R.string.window_allow else R.string.app_open))
        }
    }
}
