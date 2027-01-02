package app.learnbrowser.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.Review
import app.learnbrowser.Trying
import app.learnbrowser.data.Recall
import app.learnbrowser.data.SavedWord

@Composable
fun ReviewScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.review), onBack) {
    model.review?.let {
        val onTry = model::trySaying.takeIf { _ -> it.card?.let { card -> model.canTry(card.title) } == true }
        ReviewContent(it, model.dueCount, model.trying, onTry, model::say, model::openCard, model::answerCard, model::startReview, onBack)
    }
}

private val ROUND_BUTTON = 56.dp

@Composable
fun ReviewContent(
    review: Review,
    dueCount: Int,
    trying: Trying,
    onTry: ((Boolean) -> Unit)?,
    onSay: (String) -> Unit,
    onOpen: () -> Unit,
    onAnswer: (Recall) -> Unit,
    onMore: () -> Unit,
    onBack: () -> Unit,
) = Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val card = review.card
    if (card == null) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Text(
                stringResource(if (review.total == 0) R.string.nothing_to_review else R.string.review_done),
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            )
            Text(stringResource(if (review.total == 0) R.string.nothing_to_review_text else R.string.review_done_text), textAlign = TextAlign.Center)
            if (dueCount > 0) FilledTonalButton(onMore) { Text(stringResource(R.string.review_more, dueCount)) }
            Button(onBack) { Text(stringResource(R.string.back_to_reading)) }
        }
        return@Column
    }
    LinearProgressIndicator({ 1f - review.left.size / review.total.toFloat() }, Modifier.fillMaxWidth())
    Text(
        stringResource(R.string.cards_left, review.left.size), Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Text(card.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        // Hearing and saying belong together, so they are a pair of equal circles.
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier.size(ROUND_BUTTON).clip(CircleShape).border(1.5.dp, colors.outline, CircleShape).clickable(role = Role.Button) { onSay(card.title) },
                Alignment.Center,
            ) { SayIcon(card.title) }
            if (onTry != null) TryRing(
                trying, onTry, size = ROUND_BUTTON, ring = ROUND_BUTTON, icon = 24.dp, tint = colors.onSurface, outline = colors.outline, fill = colors.surface,
            )
        }
        if (card.sentence.isNotBlank()) {
            Text(sentenceWithWord(card, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        if (review.isOpen) {
            HorizontalDivider()
            Text(card.translation, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        }
    }
    // It has its place beforehand, so that nothing moves when it appears.
    if (onTry != null) Box(Modifier.fillMaxWidth().height(44.dp), Alignment.Center) {
        tryingNote(trying)?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2)
        }
    }
    if (!review.isOpen) {
        Button(onOpen, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.show_translation)) }
    } else {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            AnswerButton(card, Recall.AGAIN, R.string.recall_again, Modifier.weight(1f), onAnswer)
            AnswerButton(card, Recall.GOOD, R.string.recall_good, Modifier.weight(1f), onAnswer)
            AnswerButton(card, Recall.EASY, R.string.recall_easy, Modifier.weight(1f), onAnswer)
        }
    }
}

/** Under each answer stands when the word comes back after it. */
@Composable
private fun AnswerButton(card: SavedWord, recall: Recall, label: Int, modifier: Modifier, onAnswer: (Recall) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        { onAnswer(recall) }, modifier.heightIn(min = 64.dp),
        colors = if (recall == Recall.AGAIN) ButtonDefaults.filledTonalButtonColors(colors.errorContainer, colors.onErrorContainer)
        else ButtonDefaults.filledTonalButtonColors(),
        contentPadding = ButtonDefaults.TextButtonContentPadding,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(label), fontWeight = FontWeight.Bold, maxLines = 1)
            val days = card.progress.daysAfter(recall)
            Text(
                if (days == 0) stringResource(R.string.in_this_round) else stringResource(R.string.in_days, days),
                style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
        }
    }
}

private fun sentenceWithWord(card: SavedWord, color: Color): AnnotatedString {
    val word = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(card.word)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE).find(card.sentence)?.range
        // Japanese and Chinese have no spaces between words.
        ?: card.sentence.indexOf(card.word, ignoreCase = true).takeIf { it >= 0 }?.let { it until it + card.word.length }
        ?: return AnnotatedString(card.sentence)
    return buildAnnotatedString {
        append(card.sentence.substring(0, word.first))
        withStyle(SpanStyle(color, fontWeight = FontWeight.Bold)) { append(card.sentence.substring(word)) }
        append(card.sentence.substring(word.last + 1))
    }
}
