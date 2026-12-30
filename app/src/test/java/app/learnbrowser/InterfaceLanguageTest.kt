package app.learnbrowser

import android.app.LocaleManager
import android.os.LocaleList
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.ui.res.stringResource
import app.learnbrowser.data.InterfaceLanguage
import app.learnbrowser.data.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class InterfaceLanguageTest {
    @Test @Config(sdk = [30], qualifiers = "en") fun `older versions change the texts at once and keep the choice`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val app = RuntimeEnvironment.getApplication()
        var shown = ""
        activity.setContent { shown = stringResource(R.string.voices) }
        fun choose(language: Language?) {
            InterfaceLanguage(activity).choose(language)
            activity.showLanguage()
            shadowOf(Looper.getMainLooper()).idle()
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Voices", shown)
        choose(Language("ru"))
        assertEquals("Голоса", shown)
        assertEquals("Голоса", app.getString(R.string.voices))
        assertEquals("Английский", Language("en").displayName())
        assertEquals(Language("ru"), InterfaceLanguage(app).chosen)
        // A turn of the phone brings the settings of the system again.
        RuntimeEnvironment.setQualifiers("en-land")
        activity.onConfigurationChanged(activity.resources.configuration)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Голоса", shown)
        choose(null)
        assertEquals("Voices", shown)
        assertEquals("Voices", app.getString(R.string.voices))
    }

    @Test @Config(sdk = [35]) fun `newer versions leave it to the system`() {
        val app = RuntimeEnvironment.getApplication()
        val system = app.getSystemService(LocaleManager::class.java)
        assertNull(InterfaceLanguage(app).chosen)
        InterfaceLanguage(app).choose(Language("ru"))
        assertEquals(LocaleList.forLanguageTags("ru"), system.applicationLocales)
        assertEquals(Language("ru"), InterfaceLanguage(app).chosen)
        InterfaceLanguage(app).choose(null)
        assertNull(InterfaceLanguage(app).chosen)
    }
}
