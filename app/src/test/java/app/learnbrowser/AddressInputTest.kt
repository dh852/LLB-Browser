package app.learnbrowser

import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import app.learnbrowser.data.Suggestion
import app.learnbrowser.ui.AddressInput
import app.learnbrowser.ui.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class AddressInputTest {
    private val site = Suggestion("fanfiction.net", "https://m.fanfiction.net/", isSite = true)
    private var value by mutableStateOf(TextFieldValue())
    private var opened = ""

    private fun idle() = repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    /** The keyboard of the phone. */
    private fun keyboard(): InputConnection {
        // The cursor blinks for ever.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible().get()
        activity.setContent {
            AppTheme {
                Row { AddressInput(value, { value = it }, Modifier.weight(1f), { typed -> site.takeIf { typed.isNotEmpty() && it.text != typed && it.text.startsWith(typed) } }) { opened = it } }
            }
        }
        idle()
        fun find(view: View): InputConnection? = view.onCreateInputConnection(EditorInfo())
            ?: (view as? android.view.ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(activity.window.decorView)!!
    }

    @Test fun `the button of the keyboard opens the completed address`() {
        val keyboard = keyboard()
        keyboard.setComposingText("fanfic", 1)
        idle()
        assertEquals("fanfic", value.text)
        keyboard.performEditorAction(EditorInfo.IME_ACTION_GO)
        idle()
        assertEquals("https://m.fanfiction.net/", opened)
    }

    @Test fun `erasing takes away the completion first and then the letters`() {
        val keyboard = keyboard()
        keyboard.commitText("fanfic", 1)
        idle()
        keyboard.deleteSurroundingText(1, 0)
        idle()
        assertEquals("fanfic", value.text)
        keyboard.performEditorAction(EditorInfo.IME_ACTION_GO)
        idle()
        assertEquals("https://www.google.com/search?q=fanfic", opened)
        keyboard.deleteSurroundingText(1, 0)
        idle()
        assertEquals("fanfi", value.text)
    }
}
