package app.learnbrowser.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.learnbrowser.R

/** The text that was asked to be read and is not heard yet. */
val LocalMaking = compositionLocalOf<String?> { null }

/** The speaker, or a turning circle while the sound of this text is being made. */
@Composable
fun SayIcon(text: String, tint: Color = LocalContentColor.current) {
    if (LocalMaking.current == text) {
        CircularProgressIndicator(Modifier.size(24.dp), tint, strokeWidth = 2.5.dp)
    } else {
        Icon(painterResource(R.drawable.ic_speaker), stringResource(R.string.say), Modifier.size(24.dp), tint)
    }
}

@Composable
fun SayButton(text: String, onSay: (String) -> Unit) = IconButton({ onSay(text) }) { SayIcon(text) }
