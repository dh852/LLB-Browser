package app.learnbrowser.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.Trying

private val Good = Color(0xFF34C759)
private val Fair = Color(0xFFFFC107)
private val Poor = Color(0xFFF44336)

/** The circle that shows how the phrase was said, and the microphone. */
@Composable
fun TryButton(trying: Trying, onTry: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onTry(it) }
    Box(Modifier.size(24.dp), Alignment.Center) {
        if (trying == Trying.CHECKING) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
        } else {
            val color by animateColorAsState(
                when (trying) {
                    Trying.GOOD -> Good
                    Trying.FAIR -> Fair
                    Trying.POOR -> Poor
                    else -> Color.Transparent
                },
                label = "grade",
            )
            val result = gradeText(trying)?.let { stringResource(it) }
            Box(
                Modifier.size(20.dp).background(color, CircleShape)
                    .border(1.5.dp, if (result == null) MaterialTheme.colorScheme.outline else color, CircleShape)
                    .semantics { if (result != null) { contentDescription = result; liveRegion = LiveRegionMode.Polite } },
            )
        }
    }
    val isListening = trying == Trying.LISTENING
    IconButton({ if (isListening) onTry(true) else ask.launch("android.permission.RECORD_AUDIO") }, enabled = trying != Trying.CHECKING) {
        Icon(
            painterResource(R.drawable.ic_mic), stringResource(if (isListening) R.string.try_stop else R.string.try_saying),
            Modifier.size(24.dp), if (isListening) Poor else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun gradeText(trying: Trying) = when (trying) {
    Trying.GOOD -> R.string.try_good
    Trying.FAIR -> R.string.try_fair
    Trying.POOR -> R.string.try_poor
    else -> null
}

/** One line under the phrase. The colours alone do not say what to do next, and not everyone tells them apart. */
fun tryingNote(trying: Trying): Int? = gradeText(trying) ?: when (trying) {
    Trying.LISTENING -> R.string.try_listening
    Trying.CHECKING -> R.string.try_checking
    Trying.SILENCE -> R.string.try_silence
    Trying.BROKEN -> R.string.try_broken
    Trying.FORBIDDEN -> R.string.try_forbidden
    else -> null
}
