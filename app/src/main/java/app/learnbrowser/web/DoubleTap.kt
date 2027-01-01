package app.learnbrowser.web

import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.hypot

/** Notices the second of two quick taps in one place, without holding back the first one. */
internal class DoubleTap(private val slop: Int) {
    private var time = 0L
    private var x = 0f
    private var y = 0f

    /** [up] is the end of a tap. */
    fun isSecond(up: MotionEvent): Boolean {
        val isSecond = time > 0 && up.downTime - time < ViewConfiguration.getDoubleTapTimeout() && hypot(up.x - x, up.y - y) < slop
        // A third tap starts a new pair.
        time = if (isSecond) 0 else up.eventTime
        x = up.x
        y = up.y
        return isSecond
    }
}
