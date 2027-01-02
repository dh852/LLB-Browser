package app.learnbrowser.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.Trying

private val Good = Color(0xFF34C759)
private val Fair = Color(0xFFFFC107)
private val Poor = Color(0xFFF44336)
private val Listening = Color(0xFFCDB0EA)

/** The circle that shows how the phrase was said, and the microphone. */
@Composable
fun TryButton(trying: Trying, onTry: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onTry(it) }
    Box(Modifier.size(24.dp), Alignment.Center) {
        if (trying == Trying.CHECKING) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
        } else {
            val color by animateColorAsState(
                gradeColor(trying) ?: Color.Transparent, label = "grade",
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

/** The microphone of the word card and of the review, which takes the colour of the grade itself: there is no room for a circle beside it. */
@Composable
fun TryRing(
    trying: Trying, onTry: (Boolean) -> Unit, modifier: Modifier = Modifier,
    size: Dp = 44.dp, ring: Dp = 32.dp, icon: Dp = 18.dp, tint: Color = Color.White, outline: Color = tint, fill: Color = CardFill,
) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onTry(it) }
    val isListening = trying == Trying.LISTENING
    val color by animateColorAsState(gradeColor(trying) ?: if (isListening) Listening else tint, label = "grade")
    val result = gradeText(trying)?.let { stringResource(it) }
    Box(
        modifier.size(size).clip(CircleShape)
            .clickable(enabled = trying != Trying.CHECKING, role = Role.Button) { if (isListening) onTry(true) else ask.launch("android.permission.RECORD_AUDIO") }
            .semantics { if (result != null) { stateDescription = result; liveRegion = LiveRegionMode.Polite } },
        Alignment.Center,
    ) {
        if (isListening) {
            val wave by rememberInfiniteTransition(label = "listening").animateFloat(0f, 1f, infiniteRepeatable(tween(900)), label = "wave")
            Box(Modifier.size(ring).graphicsLayer { scaleX = 1f + 0.35f * wave; scaleY = scaleX; alpha = 1f - wave }.background(Listening, CircleShape))
        }
        if (trying == Trying.CHECKING) {
            CircularProgressIndicator(Modifier.size(ring), color = tint, strokeWidth = 2.5.dp)
        } else {
            val isIdle = result == null && !isListening
            Box(Modifier.size(ring).background(fill, CircleShape).border(if (isIdle) 1.5.dp else 3.dp, if (isIdle) outline else color, CircleShape))
        }
        Icon(painterResource(R.drawable.ic_mic), stringResource(if (isListening) R.string.try_stop else R.string.try_saying), Modifier.size(icon), color)
    }
}

private fun gradeColor(trying: Trying) = when (trying) {
    Trying.GOOD -> Good
    Trying.FAIR -> Fair
    Trying.POOR -> Poor
    else -> null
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
