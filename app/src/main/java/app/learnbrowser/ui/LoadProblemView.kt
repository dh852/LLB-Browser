package app.learnbrowser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.web.LoadProblem
import app.learnbrowser.web.LoadProblem.Kind

/**
 * Says why a page does not open. A failure covers the page. A slow site gets only a card,
 * because the previous page may still be readable and the new one may still arrive.
 */
@Composable
fun LoadProblemView(problem: LoadProblem, modifier: Modifier, onOpen: (String) -> Unit, onWait: () -> Unit) {
    if (problem.kind == Kind.SLOW) {
        Card(modifier.fillMaxWidth().padding(12.dp)) {
            Message(problem, Modifier.fillMaxWidth().padding(20.dp), onOpen, onWait)
        }
    } else {
        Surface(Modifier.fillMaxSize()) { Message(problem, Modifier.padding(32.dp), onOpen, onWait) }
    }
}

@Composable
private fun Message(problem: LoadProblem, modifier: Modifier, onOpen: (String) -> Unit, onWait: () -> Unit) = Column(
    modifier,
    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val (title, text) = when (problem.kind) {
        Kind.SLOW -> R.string.load_slow to R.string.load_slow_text
        Kind.NOT_FOUND -> R.string.load_not_found to R.string.load_not_found_text
        Kind.NO_CONNECTION -> R.string.load_no_connection to R.string.load_no_connection_text
        Kind.INSECURE -> R.string.load_insecure to R.string.load_insecure_text
        Kind.OTHER -> R.string.load_failed to R.string.load_no_connection_text
    }
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Text(stringResource(text), textAlign = TextAlign.Center)
    Button({ onOpen(problem.url) }) { Text(stringResource(R.string.retry)) }
    if (problem.kind == Kind.SLOW) TextButton(onWait) { Text(stringResource(R.string.load_wait)) }
}
