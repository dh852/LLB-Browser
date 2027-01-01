package app.learnbrowser

import android.view.MotionEvent
import app.learnbrowser.web.DoubleTap
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DoubleTapTest {
    private val taps = DoubleTap(100)

    private fun tap(at: Long, x: Float = 50f): Boolean =
        taps.isSecond(MotionEvent.obtain(at, at + 40, MotionEvent.ACTION_UP, x, 50f, 0))

    @Test
    fun onlyAQuickSecondTapInTheSamePlaceCounts() {
        assertEquals(listOf(false, true, false), listOf(tap(1_000), tap(1_200), tap(1_400)))
        assertEquals(listOf(false, false), listOf(tap(5_000), tap(5_600)))
        assertEquals(listOf(false, false), listOf(tap(9_000), tap(9_200, x = 400f)))
    }
}
