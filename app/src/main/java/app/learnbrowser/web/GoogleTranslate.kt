package app.learnbrowser.web

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ImageSpan
import android.util.TypedValue
import app.learnbrowser.R

/** The Google Translate app, if the phone has it: its picture, and its small window with a translation over the page. */
class GoogleTranslate(private val context: Context) {
    /** The name with the picture in front. The menu itself draws no pictures, so it is a part of the text. */
    fun label(): CharSequence {
        val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20f, context.resources.displayMetrics).toInt()
        val icon = icon().apply { setBounds(0, 0, size, size) }
        return SpannableString("  ${context.getString(R.string.translate)}").apply { setSpan(Centered(icon), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    private fun icon(): Drawable = try {
        context.packageManager.getApplicationIcon(PACKAGE)
    } catch (_: PackageManager.NameNotFoundException) {
        requireNotNull(context.getDrawable(R.drawable.ic_translate)).mutate().apply { setTint(BLUE) }
    }

    /** False when there is no such app. */
    fun open(text: String): Boolean {
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").setPackage(PACKAGE)
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        val isInActivity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.any { it is Activity }
        if (!isInActivity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** Stands in the middle of the line; the system can do this by itself only since Android 10. */
    private class Centered(private val icon: Drawable) : ImageSpan(icon) {
        override fun draw(
            canvas: android.graphics.Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: android.graphics.Paint,
        ) {
            val font = paint.fontMetricsInt
            canvas.save()
            canvas.translate(x, y + (font.ascent + font.descent - icon.bounds.height()) / 2f)
            icon.draw(canvas)
            canvas.restore()
        }
    }

    companion object {
        const val PACKAGE = "com.google.android.apps.translate"
        private const val BLUE = 0xFF4285F4.toInt()
    }
}
