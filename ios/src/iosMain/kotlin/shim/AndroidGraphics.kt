package android.graphics

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.OutputStream
import kotlinx.cinterop.CValue
import kotlinx.cinterop.useContents
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSize
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UIImageJPEGRepresentation
import shim.toByteArray
import shim.toNSData

data class RectF(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun centerX() = (left + right) / 2
    fun centerY() = (top + bottom) / 2
    fun width() = right - left
    fun height() = bottom - top
}

class Bitmap(private val image: Image) {
    val width get() = image.width
    val height get() = image.height
    val compose: ImageBitmap by lazy { image.toComposeImageBitmap() }
    fun compress(format: CompressFormat, quality: Int, to: OutputStream): Boolean {
        to.write(image.encodeToData(EncodedImageFormat.PNG)?.bytes ?: return false)
        return true
    }

    enum class CompressFormat { PNG }

    companion object {
        fun createScaledBitmap(from: Bitmap, width: Int, height: Int, isSmooth: Boolean): Bitmap =
            of(UIImage(data = from.image.encodeToData(EncodedImageFormat.PNG)!!.bytes.toNSData()).fitted(width, height)) ?: from

        fun of(image: UIImage): Bitmap? = UIImagePNGRepresentation(image)?.toByteArray()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        fun ofPhoto(image: UIImage): Bitmap? = UIImageJPEGRepresentation(image, 0.8)?.toByteArray()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

        /** Read by the system, which knows more kinds of pictures and turns photos the right way up. Not bigger than [side]. */
        fun read(data: ByteArray, side: Int): Bitmap? {
            val image = UIImage(data = data.toNSData())
            val (width, height) = image.size.useSize()
            if (width <= 0 || height <= 0) return null
            val scale = minOf(1.0, side / maxOf(width, height))
            return ofPhoto(image.fitted((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1)))
        }
    }
}

private fun CValue<CGSize>.useSize(): Pair<Double, Double> = useContents { width to height }

fun UIImage.fitted(width: Int, height: Int): UIImage {
    val format = UIGraphicsImageRendererFormat.defaultFormat().apply { scale = 1.0 }
    return UIGraphicsImageRenderer(size = CGSizeMake(width.toDouble(), height.toDouble()), format = format)
        .imageWithActions { drawInRect(CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble())) }
}

object BitmapFactory {
    fun decodeByteArray(data: ByteArray, from: Int, count: Int): Bitmap? = runCatching { Bitmap(Image.makeFromEncoded(data)) }.getOrNull()
}
