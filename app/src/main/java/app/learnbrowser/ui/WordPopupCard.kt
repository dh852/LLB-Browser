package app.learnbrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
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
private val Problem = Color(0xFFFFB4AB)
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

/**
 * The card keeps its size from the first moment: whatever comes later, a better translation or a message, finds its place
 * in the area in the middle, so that no button moves away from under the finger.
 */
@Composable
private fun CardContent(popup: WordPopup, trying: Trying, onMark: (WordStatus) -> Unit, onSay: (String) -> Unit, onExplain: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val width = if (popup.isShort) 240.dp else 300.dp
    Column(
        Modifier
            .shadow(8.dp, shape)
            .background(CardFill, shape)
            .border(1.dp, CardBorder, shape)
            .clickable(enabled = false) {}
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
            .width(width),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Fitting(popup.title, 16 downTo 11, Modifier.padding(horizontal = 30.dp).fillMaxWidth().height(40.dp), FontWeight.Bold)
        Column(Modifier.fillMaxWidth().height(middleHeight(popup, width)), Arrangement.Center, Alignment.CenterHorizontally) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val dot = when (popup.status) {
                    WordStatus.KNOWN -> KnownColor
                    WordStatus.LEARNING -> LearningColor
                    null -> null
                }
                if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
                val space = Modifier.weight(1f, fill = false).fillMaxHeight()
                when {
                    popup.translation != null && popup.isShort -> Fitting(popup.translation, 20 downTo 11, space)
                    popup.translation != null -> Fitting(popup.translation, 16 downTo 13, space, align = TextAlign.Start)
                    popup.failed -> Fitting(stringResource(R.string.translation_failed), 14 downTo 10, space, color = Problem)
                    else -> CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                }
            }
            // The colour of the microphone tells the rest.
            val problem = if (trying == Trying.SILENCE || trying == Trying.BROKEN || trying == Trying.FORBIDDEN) tryingNote(trying) else null
            when {
                problem != null -> Note(problem, Problem)
                popup.translation != null && popup.rough -> Note(R.string.rough_translation, Color(0xFFB5B8BF))
            }
        }
        // The exact meaning is on its way.
        Box(Modifier.fillMaxWidth().height(10.dp), Alignment.Center) {
            if (popup.translation != null && popup.refining) {
                val text = stringResource(R.string.refining_translation)
                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = text }, color = Color(0xFFCDB0EA), trackColor = ButtonFill)
            }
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
private fun Note(text: Int, color: Color) = Fitting(stringResource(text), 12 downTo 9, Modifier.fillMaxWidth().height(28.dp), color = color)

/** The translation of a long text is not there yet when the card opens, but it will be about as long as the text. */
@Composable
private fun middleHeight(popup: WordPopup, width: Dp): Dp {
    if (popup.isShort) return 60.dp
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val screen = LocalWindowInfo.current.containerSize.height
    val style = LocalTextStyle.current
    return remember(popup.word, width, density, screen) {
        with(density) {
            val text = measurer.measure(popup.word, style.sized(16), constraints = Constraints(maxWidth = width.roundToPx())).size.height
            (text * 1.25f).toDp().coerceIn(60.dp, (screen.toDp() - 180.dp).coerceIn(60.dp, 260.dp))
        }
    }
}

private fun TextStyle.sized(size: Int) = copy(fontSize = size.sp, lineHeight = (size * 1.25f).sp)

/** The text in the largest of these sizes that fits without breaking words; in the smallest one it can be scrolled. */
@Composable
private fun Fitting(
    text: String, sizes: IntProgression, modifier: Modifier, weight: FontWeight = FontWeight.Normal, color: Color = Color.White, align: TextAlign = TextAlign.Center,
) = BoxWithConstraints(modifier, Alignment.Center) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontWeight = weight)
    val (width, height) = constraints.maxWidth to constraints.maxHeight
    val size = remember(text, width, height, style, LocalDensity.current) {
        sizes.firstOrNull { size ->
            val sized = style.sized(size)
            measurer.measure(text, sized, constraints = Constraints(maxWidth = width)).size.height <= height &&
                text.split(' ', '\n').maxBy { it.length }.let { measurer.measure(it, sized, softWrap = false).size.width <= width }
        } ?: sizes.last
    }
    Text(text, Modifier.verticalScroll(rememberScrollState()), color, textAlign = align, style = style.sized(size))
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
