package app.learnbrowser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color.green
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.learnbrowser.ui.sectionChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SectionsTest {
    @Test
    fun `a white page does not flash between two dark sections`() {
        // Otherwise the whole animation passes at once.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        var depth by mutableIntStateOf(1)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            Box(Modifier.fillMaxSize().background(Color.White)) {
                AnimatedContent(depth, transitionSpec = { sectionChange(targetState > initialState) }, label = "") {
                    Box(Modifier.fillMaxSize().background(if (it == 1) Color.Black else Color.Red))
                }
            }
        }
        val view = activity.window.decorView
        /** Green is only in the page underneath. */
        fun frames() = List(20) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            listOf(0.05f, 0.5f, 0.95f).map { shot.getPixel((shot.width * it).toInt(), shot.height / 2) }
        }
        frames()
        for (next in listOf(2, 1)) {
            depth = next
            val seen = frames()
            assertTrue("the change is not animated", seen.count { it.toSet().size > 1 } > 3)
            assertEquals(0, seen.flatten().maxOf(::green))
        }
    }
}
