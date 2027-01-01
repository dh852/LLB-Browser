package app.learnbrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.learnbrowser.R
import app.learnbrowser.Trying
import app.learnbrowser.WordPopup
import app.learnbrowser.data.WordStatus
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal val CardFill = Color(0xFF2B2D31)
private val CardBorder = Color(0xFF45484F)
private val ButtonFill = Color(0xFF45474D)
private val KnownColor = Color(0xFF9BE8B4)
private val LearningColor = Color(0xFFF5A524)

/** The dark card next to the tapped word: above it, or below when there is no room above. */
@Composable
fun WordPopupCard(
    popup: WordPopup, trying: Trying, onTry: ((Boolean) -> Unit)?, onMark: (WordStatus) -> Unit, onSay: (String) -> Unit, onExplain: () -> Unit,
) {
    Layout(content = { CardWithCorners(popup, trying, onTry, onMark, onSay, onExplain) }, modifier = Modifier.fillMaxSize()) { measurables, bounds ->
        val margin = 8.dp.roundToPx()
        val card = measurables.single().measure(
            bounds.copy(minWidth = 0, minHeight = 0, maxWidth = (bounds.maxWidth - 2 * margin).coerceAtLeast(0)),
        )
        val center = (popup.rect.centerX() * bounds.maxWidth).roundToInt()
        val x = (center - card.width / 2).coerceIn(margin, (bounds.maxWidth - card.width - margin).coerceAtLeast(margin))
        val above = (popup.rect.top * bounds.maxHeight).roundToInt() - card.height - margin
        val below = (popup.rect.bottom * bounds.maxHeight).roundToInt() + margin
        layout(bounds.maxWidth, bounds.maxHeight) { card.place(x, if (above >= 0) above else below.coerceAtMost((bounds.maxHeight - card.height - margin).coerceAtLeast(0))) }
    }
}

/** Copying and the microphone stand in the corners, so that the row of buttons stays as it is. */
@Composable
private fun CardWithCorners(
    popup: WordPopup, trying: Trying, onTry: ((Boolean) -> Unit)?, onMark: (WordStatus) -> Unit, onSay: (String) -> Unit, onExplain: () -> Unit,
) = Box {
    CardContent(popup, trying, onMark, onSay, onExplain)
    CopyButton(popup.title, Modifier.align(Alignment.TopStart))
    if (onTry != null) TryRing(trying, onTry, Modifier.align(Alignment.TopEnd))
}

@Composable
private fun CardContent(popup: WordPopup, trying: Trying, onMark: (WordStatus) -> Unit, onSay: (String) -> Unit, onExplain: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .shadow(8.dp, shape)
            .background(CardFill, shape)
            .border(1.dp, CardBorder, shape)
            .clickable(enabled = false) {}
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .widthIn(min = 140.dp, max = 300.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            popup.title, Modifier.padding(horizontal = 30.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val dot = when (popup.status) {
                WordStatus.KNOWN -> KnownColor
                WordStatus.LEARNING -> LearningColor
                null -> null
            }
            if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
            when {
                popup.translation != null -> Text(
                    popup.translation, Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                    color = Color.White, fontSize = if (popup.isShort) 20.sp else 16.sp,
                    textAlign = if (popup.isShort) TextAlign.Center else TextAlign.Start,
                )
                popup.failed -> Text(
                    stringResource(R.string.translation_failed),
                    color = Color(0xFFFFB4AB), fontSize = 14.sp, textAlign = TextAlign.Center,
                )
                else -> CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
            }
        }
        val note = when {
            popup.translation == null -> null
            popup.refining -> R.string.refining_translation
            popup.rough -> R.string.rough_translation
            else -> null
        }
        if (note != null) {
            Text(stringResource(note), color = Color(0xFFB5B8BF), fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        // The colour of the microphone tells the rest.
        if (trying == Trying.SILENCE || trying == Trying.BROKEN || trying == Trying.FORBIDDEN) tryingNote(trying)?.let {
            Text(stringResource(it), color = Color(0xFFFFB4AB), fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (popup.isShort) {
                CardButton(R.drawable.ic_check, R.string.mark_known, KnownColor, popup.status == WordStatus.KNOWN) {
                    onMark(WordStatus.KNOWN)
                }
                CardButton(R.drawable.ic_book, R.string.mark_learning, LearningColor, popup.status == WordStatus.LEARNING) {
                    onMark(WordStatus.LEARNING)
                }
            }
            CardButton(selected = false, onClick = { onSay(popup.title) }) { SayIcon(popup.title, Color.White) }
            CardButton(R.drawable.ic_sparkle, R.string.explain, Color(0xFFCDB0EA), selected = false, onClick = onExplain)
        }
    }
}

@Composable
private fun CopyButton(text: String, modifier: Modifier) {
    val context = LocalContext.current
    var isCopied by remember(text) { mutableStateOf(false) }
    if (isCopied) LaunchedEffect(text) { delay(1_500); isCopied = false }
    Box(
        modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { copyText(context, text); isCopied = true },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (isCopied) R.drawable.ic_check else R.drawable.ic_copy), stringResource(if (isCopied) R.string.copied else R.string.copy_word),
            Modifier.size(20.dp), if (isCopied) KnownColor else Color.White,
        )
    }
}

@Composable
private fun CardButton(icon: Int, label: Int, tint: Color, selected: Boolean, onClick: () -> Unit) =
    CardButton(selected, if (selected) tint else ButtonFill, onClick) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(24.dp), if (selected) CardFill else tint)
    }

@Composable
private fun CardButton(selected: Boolean, fill: Color = ButtonFill, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .clip(shape)
            .background(fill)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .widthIn(min = 52.dp)
            .heightIn(min = 44.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}
