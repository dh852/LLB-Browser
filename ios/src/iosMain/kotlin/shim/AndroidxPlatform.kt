package androidx.compose.ui.platform

import android.app.Application
import androidx.compose.runtime.staticCompositionLocalOf

val LocalContext = staticCompositionLocalOf { Application() }
