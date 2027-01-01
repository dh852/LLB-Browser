package app.learnbrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.learnbrowser.Answer
import app.learnbrowser.Explanation
import app.learnbrowser.R
import app.learnbrowser.Trying
import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.ChatMessage
import app.learnbrowser.ai.WordKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExplanationSheet(
    explanation: Explanation,
    trying: Trying,
    /** Null when the app cannot check how this phrase is said. */
    onTry: ((Boolean) -> Unit)?,
    onClose: () -> Unit,
    onSay: (String) -> Unit,
    onAsk: (String) -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) = ModalBottomSheet(onClose, Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    ExplanationContent(explanation, trying, onTry, onSay, onAsk, onRetry, onOpenSettings)
}

@Composable
fun ExplanationContent(
    explanation: Explanation, trying: Trying, onTry: ((Boolean) -> Unit)?, onSay: (String) -> Unit, onAsk: (String) -> Unit, onRetry: () -> Unit, onOpenSettings: () -> Unit,
) =
    Column(Modifier.imePadding().padding(horizontal = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(explanation.phrase, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge)
                SayButton(explanation.phrase, onSay)
            }
            if (onTry != null) TryButton(trying, onTry)
        }
        tryingNote(trying)?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        explanation.kind?.let { KindOfWord(it) }
        Conversation(
            explanation.talk, explanation.answer, Modifier.weight(1f, fill = false),
            // The explanation is read from its beginning; answers to questions are followed to the end.
            follow = explanation.talk.size > 1, onRetry, onOpenSettings,
        )
        // Without an explanation there is nothing to ask about yet.
        if (explanation.talk.isNotEmpty()) {
            MessageField(R.string.explanation_hint, enabled = explanation.answer == null, onAsk)
        }
    }

/** What the word is here, and below it the word it comes from, which can be another part of speech. */
@Composable
private fun KindOfWord(kind: WordKind) = Column(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(4.dp)) {
    val within = kind.within?.let { " " + stringResource(R.string.within_word, it) }.orEmpty()
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(kind.word) }
            append(" — " + listOfNotNull(kind.partOfSpeech, kind.form).joinToString(", ") + within)
        },
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
    )
    val base = kind.base ?: return@Column
    Text(
        buildAnnotatedString {
            append(stringResource(R.string.base_form) + " ")
            withStyle(SpanStyle(MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)) { append(base.word) }
            append(" — " + base.partOfSpeech + if (base.translation.isEmpty()) "" else ", «${base.translation}»")
        },
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AnswerText(answer: Answer, onOpenSettings: () -> Unit, onRetry: () -> Unit) {
    if (answer.text.isNotEmpty()) SelectionContainer { Text(answer.text, style = MaterialTheme.typography.bodyLarge) }
    if (answer.running && answer.text.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.waiting), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val error = answer.error ?: return
    Text(stringResource(errorText(error)), color = MaterialTheme.colorScheme.error)
    if (error == AiException.Reason.NOT_SET_UP || error == AiException.Reason.NO_MODEL) {
        TextButton(onOpenSettings) { Text(stringResource(R.string.open_settings)) }
    } else {
        TextButton(onRetry) { Text(stringResource(R.string.retry)) }
    }
}

private fun errorText(reason: AiException.Reason) = when (reason) {
    AiException.Reason.NOT_SET_UP -> R.string.error_not_set_up
    AiException.Reason.COMPUTER_OFF -> R.string.error_computer_off
    AiException.Reason.NO_MODEL -> R.string.error_no_model
    AiException.Reason.NOT_ENOUGH_MEMORY -> R.string.error_memory
    AiException.Reason.KEY_REFUSED -> R.string.error_key_refused
    AiException.Reason.OTHER -> R.string.error_other
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSheet(
    messages: List<ChatMessage>,
    answer: Answer?,
    onSend: (String) -> Unit,
    onRetry: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
) = ModalBottomSheet(onClose, Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    ChatContent(messages, answer, onSend, onRetry, onClear, onOpenSettings)
}

@Composable
fun ChatContent(
    messages: List<ChatMessage>,
    answer: Answer?,
    onSend: (String) -> Unit,
    onRetry: () -> Unit,
    onClear: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(Modifier.fillMaxHeight(0.92f).imePadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.chat), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.chat_context_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (messages.isNotEmpty()) {
                IconButton(onClear) { Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.clear_chat)) }
            }
        }
        Conversation(messages, answer, Modifier.weight(1f), follow = true, onRetry, onOpenSettings)
        MessageField(R.string.chat_hint, enabled = answer?.running != true, onSend)
    }
}

@Composable
private fun Conversation(
    messages: List<ChatMessage>,
    answer: Answer?,
    modifier: Modifier,
    follow: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val list = rememberLazyListState()
    LaunchedEffect(messages.size, answer) {
        val count = list.layoutInfo.totalItemsCount
        if (follow && count > 0) list.scrollToItem(count - 1, Int.MAX_VALUE / 2)
    }
    LazyColumn(
        modifier.fillMaxWidth().padding(vertical = 8.dp),
        state = list,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(messages) { message ->
            if (message.fromUser) {
                Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
                    Text(
                        message.text,
                        Modifier
                            .widthIn(max = 300.dp)
                            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            } else {
                SelectionContainer { Text(message.text, style = MaterialTheme.typography.bodyLarge) }
            }
        }
        if (answer != null) item { Column { AnswerText(answer, onOpenSettings, onRetry) } }
    }
}

@Composable
private fun MessageField(hint: Int, enabled: Boolean, onSend: (String) -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            draft, { draft = it }, Modifier.weight(1f),
            placeholder = { Text(stringResource(hint)) }, maxLines = 5,
        )
        IconButton({ onSend(draft); draft = "" }, enabled = enabled && draft.isNotBlank()) {
            Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send))
        }
    }
}
