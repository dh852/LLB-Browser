package app.learnbrowser

import android.app.Application
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.learnbrowser.aloud.AloudService
import app.learnbrowser.aloud.AloudText
import app.learnbrowser.aloud.Output
import app.learnbrowser.aloud.ReadAloud
import app.learnbrowser.aloud.Sound
import app.learnbrowser.data.Language
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AloudServiceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val reader = ReadAloud(
        CoroutineScope(Dispatchers.Main), Dispatchers.Main, Output { _, _, _, _ -> awaitCancellation() },
        make = { _, _ -> Sound(ShortArray(1_000), 100, emptyList()) }, onPlace = {}, more = { null },
    )

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private val isPlaying get() = reader.state.value?.isPlaying

    @Test
    fun keepsReadingAliveAndObeysTheNotification() {
        reader.start(AloudText("Story", listOf("One.", "Two."), setOf(1), 0, Language("en")), 1f)
        AloudService.start(app, reader)
        val start = shadowOf(app).nextStartedService
        val service = Robolectric.buildService(AloudService::class.java, start).create().startCommand(0, 1)
        idle()
        val shown = shadowOf(service.get() as Service).lastForegroundNotification
        assertEquals("Story", shown.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(3, shown.actions.size)

        fun press(button: Int) {
            val notification = shadowOf(service.get() as Service).lastForegroundNotification
            val intent: Intent = shadowOf(notification.actions[button].actionIntent).savedIntent
            service.get().onStartCommand(intent, 0, 2)
            idle()
        }
        press(1)
        assertEquals(false, isPlaying)
        press(1)
        assertEquals(true, isPlaying)

        // A call pauses the reading for as long as it lasts.
        val focus = shadowOf(app.getSystemService(AudioManager::class.java)).lastAudioFocusRequest.audioFocusRequest
        fun focusChanged(change: Int) {
            val listener = focus.javaClass.getMethod("getOnAudioFocusChangeListener").invoke(focus) as AudioManager.OnAudioFocusChangeListener
            listener.onAudioFocusChange(change)
            idle()
        }
        focusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(false, isPlaying)
        focusChanged(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(true, isPlaying)

        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        idle()
        assertEquals(false, isPlaying)

        reader.stop()
        idle()
        assertTrue(shadowOf(service.get() as Service).isStoppedBySelf)
        service.destroy()
    }
}
