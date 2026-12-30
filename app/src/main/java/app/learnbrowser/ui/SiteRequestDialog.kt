package app.learnbrowser.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.data.SiteAccess
import app.learnbrowser.web.SiteRequest

private val SiteAccess.permissions get() = when (this) {
    SiteAccess.CAMERA -> listOf(Manifest.permission.CAMERA)
    SiteAccess.MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO)
    // The reader may give only the approximate place.
    SiteAccess.LOCATION -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    SiteAccess.POPUPS, SiteAccess.ADS -> emptyList()
}

/** First the reader decides about the site; then, once, the phone asks about the app. */
@Composable
internal fun SiteRequestDialog(request: SiteRequest, isPrivate: Boolean, onAnswer: (allowed: Set<SiteAccess>, remember: Boolean) -> Unit) {
    val context = LocalContext.current
    fun isGiven(access: SiteAccess) =
        access.permissions.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        val given = request.wanted.filter(::isGiven).toSet()
        onAnswer(given, !isPrivate && given == request.wanted)
    }
    AlertDialog(
        onDismissRequest = { onAnswer(emptySet(), false) },
        title = { Text(stringResource(R.string.ask_title, request.host)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (access in request.wanted) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(access.icon), null, tint = MaterialTheme.colorScheme.primary)
                    Text(access.title())
                }
            }
        },
        confirmButton = {
            TextButton({
                val missing = request.wanted.filterNot(::isGiven).flatMap { it.permissions }
                if (missing.isEmpty()) onAnswer(request.wanted, !isPrivate) else ask.launch(missing.toTypedArray())
            }) { Text(stringResource(R.string.allow)) }
        },
        dismissButton = { TextButton({ onAnswer(emptySet(), !isPrivate) }) { Text(stringResource(R.string.deny)) } },
    )
}
