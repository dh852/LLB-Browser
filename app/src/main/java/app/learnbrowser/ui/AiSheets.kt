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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import app.learnbrowser.Answer
import app.learnbrowser.Explanation
import app.learnbrowser.R
import app.learnbrowser.ai.AiException
import app.learnbrowser.ai.ChatMessage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExplanationSheet(explanation: Explanation, onClose: () -> Unit, onRetry: () -> Unit, onOpenSettings: () -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose) { ExplanationContent(explanation, onRetry, onOpenSettings) }

@Composable
fun ExplanationContent(explanation: Explanation, onRetry: () -> Unit, onOpenSettings: () -> Unit) = Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(explanation.phrase, style = MaterialTheme.typography.titleLarge)
    AnswerText(explanation.answer, onOpenSettings, onRetry)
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
) = ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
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
    var draft by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(messages.size, answer) {
        val count = list.layoutInfo.totalItemsCount
        if (count > 0) list.scrollToItem(count - 1, Int.MAX_VALUE / 2)
    }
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
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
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
        Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                draft, { draft = it }, Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.chat_hint)) }, maxLines = 5,
            )
            IconButton({ onSend(draft); draft = "" }, enabled = draft.isNotBlank() && answer?.running != true) {
                Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send))
            }
        }
    }
}
