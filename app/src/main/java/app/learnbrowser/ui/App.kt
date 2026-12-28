package app.learnbrowser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.Screen

private val Light = lightColorScheme(
    primary = Color(0xFF6B4A8E), secondaryContainer = Color(0xFFEADDF7), onSecondaryContainer = Color(0xFF2A1140),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFCDB0EA), secondaryContainer = Color(0xFF45345A), onSecondaryContainer = Color(0xFFEADDF7),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, content = content)

@Composable
fun App(model: BrowserViewModel, linkToOpen: String?, onLinkOpened: () -> Unit) {
    if (model.screen == Screen.ONBOARDING) {
        OnboardingScreen(model.systemLanguage) { target, native ->
            model.chooseLanguages(target, native)
            model.screen = Screen.BROWSER
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        // The browser stays underneath the other screens so that the page keeps its place.
        BrowserScreen(model, linkToOpen, onLinkOpened)
        BackHandler(model.screen != Screen.BROWSER) { model.screen = Screen.BROWSER }
        when (model.screen) {
            Screen.SETTINGS -> SettingsScreen(model, onBack = { model.screen = Screen.BROWSER })
            Screen.WORDS -> WordsScreen(model, onBack = { model.screen = Screen.BROWSER })
            Screen.REVIEW -> ReviewScreen(model, onBack = { model.screen = Screen.BROWSER })
            Screen.BOOKS -> BooksScreen(model, onBack = { model.screen = Screen.BROWSER })
            else -> Unit
        }
    }
}
