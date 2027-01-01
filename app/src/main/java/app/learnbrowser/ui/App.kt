package app.learnbrowser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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

private val Private = darkColorScheme(
    primary = Color(0xFFC3C9D6), onPrimary = Color(0xFF23272F), secondaryContainer = Color(0xFF3B404B), onSecondaryContainer = Color(0xFFE1E5EE),
    surface = Color(0xFF16171B), surfaceContainerLow = Color(0xFF1C1E23), surfaceContainer = Color(0xFF212328),
    surfaceContainerHighest = Color(0xFF32353D), primaryContainer = Color(0xFF3B404B), onPrimaryContainer = Color(0xFFE1E5EE),
)

/** One pace for the whole app: quick, and slowing down towards the end. */
internal object Motion {
    fun <T> quick() = tween<T>(200, easing = FastOutSlowInEasing)
    fun <T> fade() = tween<T>(110)
    /** Whole sections: starts fast and settles softly. */
    fun <T> section() = tween<T>(280, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f))
    /** At once, when [section] is over. */
    fun <T> after() = tween<T>(1, delayMillis = 280)
    /** Comes in and swings a little past its place. */
    fun <T> springIn() = spring<T>(dampingRatio = 0.55f, stiffness = 380f)
    /** Hops a little the other way and then goes. */
    fun <T> springOut() = tween<T>(340, easing = CubicBezierEasing(0.36f, 0f, 0.66f, -0.56f))
}

private val Screen.depth get() = when (this) {
    Screen.ONBOARDING, Screen.BROWSER -> 0
    Screen.REVIEW, Screen.SETTINGS_LANGUAGES, Screen.SETTINGS_AI, Screen.SETTINGS_VOICE, Screen.SETTINGS_PRIVACY, Screen.SETTINGS_ADS, Screen.SETTINGS_PLAYER -> 2
    Screen.GUIDE -> 3
    else -> 1
}

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, content = content)

/** Private tabs are always dark and without colour, so that they are not mixed up with the others. */
@Composable
internal fun TabTheme(isPrivate: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(if (isPrivate) Private else MaterialTheme.colorScheme, content = content)

@Composable
fun App(model: BrowserViewModel, linkToOpen: String?, onLinkOpened: () -> Unit) =
    CompositionLocalProvider(LocalMaking provides model.making) { Screens(model, linkToOpen, onLinkOpened) }

/**
 * Sections come from the right and leave the same way, over what does not move. The one underneath stays whole:
 * if both were half transparent, the page of the browser would flash through them.
 */
internal fun sectionChange(isDeeper: Boolean) = if (isDeeper) {
    ContentTransform(
        slideInHorizontally(Motion.section()) { it }, fadeOut(Motion.after()),
        targetContentZIndex = 1f, sizeTransform = null,
    )
} else {
    ContentTransform(
        EnterTransition.None, slideOutHorizontally(Motion.section()) { it },
        targetContentZIndex = -1f, sizeTransform = null,
    )
}

@Composable
private fun Screens(model: BrowserViewModel, linkToOpen: String?, onLinkOpened: () -> Unit) {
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
        BackHandler(model.screen != Screen.BROWSER, model::leaveSection)
        Notices(model.files)
        AnimatedContent(
            model.screen, Modifier.fillMaxSize(),
            transitionSpec = { sectionChange(isDeeper = targetState.depth > initialState.depth) },
            label = "section",
        ) { screen ->
            when (screen) {
                Screen.SETTINGS -> SettingsScreen(model, onBack = model::leaveSection)
                Screen.SETTINGS_LANGUAGES -> LanguageSettings(model, onBack = model::leaveSection)
                Screen.SETTINGS_AI -> AiSettings(model, onBack = model::leaveSection)
                Screen.SETTINGS_VOICE -> VoicesScreen(model, onBack = model::leaveSection)
                Screen.SETTINGS_PRIVACY -> PrivacySettings(model, onBack = model::leaveSection)
                Screen.SETTINGS_ADS -> AdSettings(model, onBack = model::leaveSection)
                Screen.SETTINGS_PLAYER -> PlayerSettings(model, onBack = model::leaveSection)
                Screen.HISTORY -> HistoryScreen(model, onBack = model::leaveSection)
                Screen.WORDS -> WordsScreen(model, onBack = model::leaveSection)
                Screen.REVIEW -> ReviewScreen(model, onBack = model::leaveSection)
                Screen.BOOKS -> BooksScreen(model, onBack = model::leaveSection)
                Screen.DOWNLOADS -> DownloadsScreen(model, onBack = model::leaveSection)
                Screen.GUIDE -> GuideScreen(onBack = model::leaveSection)
                else -> Spacer(Modifier.fillMaxSize())
            }
        }
        PlayerOverlay(model)
    }
}
