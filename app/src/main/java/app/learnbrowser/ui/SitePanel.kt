package app.learnbrowser.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.web.SiteCertificate
import java.text.DateFormat
import java.util.Date

/** What the panel shows about the open site. */
data class SiteFacts(
    val host: String,
    val icon: Bitmap?,
    /** The page itself came through a protected connection. */
    val isSecure: Boolean,
    val certificate: SiteCertificate?,
    val cookies: Int,
    /** Before today, or null. */
    val lastVisit: Long?,
    val isPrivate: Boolean = false,
)

private enum class Part { MAIN, CONNECTION, ACCESS, COOKIES }

/** Comes down from the address field, over the page, which gets darker. */
@Composable
fun SitePanel(facts: SiteFacts?, rules: Map<SiteAccess, Boolean>, onRule: (SiteAccess, Boolean?) -> Unit, onForget: () -> Unit, onClose: () -> Unit) {
    var last by remember { mutableStateOf(facts) }
    if (facts != null) last = facts
    BackHandler(facts != null, onClose)
    // Nothing goes over the status bar: the panel comes out from under it.
    Box(Modifier.fillMaxSize().statusBarsPadding().clipToBounds()) {
        AnimatedVisibility(facts != null, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null, onClick = onClose))
        }
        AnimatedVisibility(
            facts != null, enter = slideInVertically(Motion.quick()) { -it }, exit = slideOutVertically(Motion.quick()) { -it },
        ) {
            Surface(
                Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) {},
                RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp), MaterialTheme.colorScheme.surfaceContainerLow,
            ) { last?.let { SiteFactsContent(it, rules, onRule, onForget, onClose) } }
        }
    }
}

@Composable
fun SiteFactsContent(
    facts: SiteFacts, rules: Map<SiteAccess, Boolean>, onRule: (SiteAccess, Boolean?) -> Unit, onForget: () -> Unit, onClose: () -> Unit,
) {
    var part by remember(facts.host) { mutableStateOf(Part.MAIN) }
    BackHandler(part != Part.MAIN) { part = Part.MAIN }
    Column(Modifier.padding(bottom = 12.dp)) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (part == Part.MAIN) PageIcon(facts.icon, isHome = false, Modifier.padding(horizontal = 12.dp).size(24.dp))
            else BarButton(R.drawable.ic_back, R.string.back) { part = Part.MAIN }
            Text(facts.host, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            BarButton(R.drawable.ic_close, R.string.close_panel, onClick = onClose)
        }
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            AnimatedContent(
                part, Modifier.clipToBounds(), label = "part",
                transitionSpec = { sectionChange(isDeeper = targetState != Part.MAIN) using SizeTransform { _, _ -> Motion.section() } },
            ) { shown -> Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Column { when (shown) {
                Part.MAIN -> Main(facts, rules) { part = it }
                Part.CONNECTION -> Connection(facts)
                Part.ACCESS -> Access(facts, rules, onRule)
                Part.COOKIES -> Texts {
                    Text(cookiesText(facts.cookies))
                    Text(stringResource(R.string.site_forget_note), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton({ onClose(); onForget() }) { Text(stringResource(R.string.site_forget)) }
                }
            } } } }
        }
    }
}

@Composable
private fun cookiesText(count: Int) =
    if (count == 0) stringResource(R.string.no_cookies) else pluralStringResource(R.plurals.cookies, count, count)

@Composable
private fun Main(facts: SiteFacts, rules: Map<SiteAccess, Boolean>, onOpen: (Part) -> Unit) {
    PanelRow(
        if (facts.isSecure) R.drawable.ic_lock else R.drawable.ic_lock_open,
        stringResource(if (facts.isSecure) R.string.site_secure else R.string.site_insecure),
        isAlarming = !facts.isSecure,
    ) { onOpen(Part.CONNECTION) }
    HorizontalDivider()
    val allowed = SiteAccess.entries.filter { rules[it] == true }.map { it.title() }
    PanelRow(
        R.drawable.ic_site_settings, stringResource(R.string.this_site_access),
        if (allowed.isEmpty()) stringResource(R.string.nothing_allowed) else stringResource(R.string.allowed_list, allowed.joinToString(", ").lowercase()),
    ) { onOpen(Part.ACCESS) }
    HorizontalDivider()
    PanelRow(R.drawable.ic_cookie, stringResource(R.string.this_site_cookies), cookiesText(facts.cookies)) { onOpen(Part.COOKIES) }
    if (facts.isPrivate) return
    HorizontalDivider()
    val ago = facts.lastVisit?.let { DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString() }
    PanelRow(R.drawable.ic_history, if (ago == null) stringResource(R.string.first_visit) else stringResource(R.string.last_visit, ago.lowercase()))
}

@Composable
private fun Connection(facts: SiteFacts) = Texts {
    Text(stringResource(if (facts.isSecure) R.string.site_secure else R.string.site_insecure), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(if (facts.isSecure) R.string.site_secure_note else R.string.site_insecure_note), style = MaterialTheme.typography.bodyMedium)
    val certificate = facts.certificate ?: return@Texts
    HorizontalDivider()
    Text(stringResource(R.string.certificate), style = MaterialTheme.typography.titleSmall)
    Fact(R.string.certificate_site, certificate.site)
    certificate.owner?.let { Fact(R.string.certificate_owner, it) }
    Fact(R.string.certificate_issuer, certificate.issuer)
    if (certificate.from != null && certificate.to != null) Fact(R.string.certificate_dates, "${date(certificate.from)} – ${date(certificate.to)}")
    certificate.fingerprint?.let { Fact(R.string.certificate_fingerprint, it) }
}

private fun date(date: Date) = DateFormat.getDateInstance(DateFormat.LONG).format(date)

@Composable
private fun Fact(name: Int, value: String) = Column {
    Text(stringResource(name), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Access(facts: SiteFacts, rules: Map<SiteAccess, Boolean>, onRule: (SiteAccess, Boolean?) -> Unit) {
    if (facts.isPrivate) return Texts { Text(stringResource(R.string.access_private)) }
    for (access in SiteAccess.entries) {
        var open by remember { mutableStateOf(false) }
        Box {
            PanelRow(access.icon, access.title(), access.ruleText(rules[access])) { open = true }
            DropdownMenu(open, { open = false }) {
                val choices = if (access.isAsked) listOf(null, true, false) else listOf(null, true)
                for (choice in choices) DropdownMenuItem({ Text(access.ruleText(choice)) }, { open = false; onRule(access, choice) })
            }
        }
    }
}

@Composable
internal fun SiteAccess.ruleText(isAllowed: Boolean?) =
    stringResource(when (isAllowed) { null -> if (isAsked) R.string.rule_ask else R.string.rule_settings; true -> R.string.rule_allowed; false -> R.string.rule_denied })

internal val SiteAccess.icon get() = when (this) {
    SiteAccess.CAMERA -> R.drawable.ic_camera
    SiteAccess.MICROPHONE -> R.drawable.ic_mic
    SiteAccess.LOCATION -> R.drawable.ic_place
    SiteAccess.POPUPS -> R.drawable.ic_window
    SiteAccess.ADS -> R.drawable.ic_block
}

@Composable
internal fun SiteAccess.title() = stringResource(
    when (this) {
        SiteAccess.CAMERA -> R.string.access_camera
        SiteAccess.MICROPHONE -> R.string.access_microphone
        SiteAccess.LOCATION -> R.string.access_location
        SiteAccess.POPUPS -> R.string.access_popups
        SiteAccess.ADS -> R.string.access_ads
    },
)

@Composable
private fun Texts(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), content = content)

@Composable
private fun PanelRow(icon: Int, title: String, note: String? = null, isAlarming: Boolean = false, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().clickable(onClick != null, role = Role.Button) { onClick?.invoke() }.padding(horizontal = 20.dp, vertical = 14.dp),
    Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    val colors = MaterialTheme.colorScheme
    Icon(painterResource(icon), null, tint = if (isAlarming) colors.error else colors.primary)
    Column(Modifier.weight(1f)) {
        Text(title, color = if (isAlarming) colors.error else colors.onSurface)
        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    if (onClick != null) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = colors.onSurfaceVariant)
}
