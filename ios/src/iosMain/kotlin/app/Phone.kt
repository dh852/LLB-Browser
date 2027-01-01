package app.learnbrowser

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.concurrent.Volatile
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCKeyDerivationPBKDF
import platform.CoreCrypto.kCCPBKDF2
import platform.CoreCrypto.kCCPRFHmacAlgSHA256
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject
import platform.posix.AF_INET
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.POLLOUT
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.close
import platform.posix.connect
import platform.posix.fcntl
import platform.posix.getsockopt
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar

/** What only the Swift part of the app can do, because the library for it is made for Swift. */
interface Host {
    /** [done] gets the translation or null. */
    fun translate(text: String, from: String, to: String, done: (String?) -> Unit)

    /** Loads the languages if they are not on the phone yet. [done] gets false when it did not work. */
    fun prepare(from: String, to: String, done: (Boolean) -> Unit)

    /** How the clock and the other signs at the top look, and whether the screen belongs to a video as a whole. */
    fun showBars(isDark: Boolean, isWhole: Boolean)

    /** A video lies on its side when the reader asks for it. */
    fun turn(on: Boolean)
}

/** The parts of the app that exist once. */
object Shell {
    val application = Application()
    lateinit var host: Host
    /** Opens a book that another app has passed on. */
    var onBook: (Uri) -> Unit = {}
    private var isDark = false
    private var isWhole = false

    fun show(isDark: Boolean = this.isDark, isWhole: Boolean = this.isWhole) {
        if (isDark == this.isDark && isWhole == this.isWhole) return
        this.isDark = isDark
        this.isWhole = isWhole
        host.showBars(isDark, isWhole)
    }

    /** An address from another app, until the browser has opened it. */
    var link by mutableStateOf<String?>(null)
}

private fun window(): UIWindow? = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
    .firstNotNullOfOrNull { scene -> scene.windows.filterIsInstance<UIWindow>().let { all -> all.firstOrNull { it.isKeyWindow() } ?: all.firstOrNull() } }

/** Shows something of the system over the app. */
fun present(what: UIViewController) {
    var top = window()?.rootViewController ?: return
    while (true) top = top.presentedViewController ?: break
    // Without a place an iPad does not know where to show it.
    what.popoverPresentationController?.run { sourceView = top.view; sourceRect = top.view.bounds }
    top.presentViewController(what, animated = true, completion = null)
}

/** Kept while the list of files is open: the system itself does not hold it. */
private var picking: NSObject? = null

/** Lets the reader choose files. They are copied, so the addresses stay valid. An empty list means that nothing was chosen. */
fun pickFiles(many: Boolean, onDone: (List<Uri>) -> Unit) {
    val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            picking = null
            onDone(didPickDocumentsAtURLs.filterIsInstance<NSURL>().mapNotNull { url -> url.path?.let { Uri.fromFile(File(it)) } })
        }

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
            picking = null
            onDone(emptyList())
        }
    }
    picking = delegate
    present(UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeItem), asCopy = true).also {
        it.allowsMultipleSelection = many
        it.delegate = delegate
    })
}

/** The same as PBKDF2WithHmacSHA256, 256 bits. */
internal fun slowHash(pin: String, salt: ByteArray, rounds: Int): ByteArray {
    val out = UByteArray(32)
    val length = pin.encodeToByteArray().size
    out.usePinned { to ->
        salt.asUByteArray().usePinned { from ->
            CCKeyDerivationPBKDF(
                kCCPBKDF2, pin, length.convert(), from.addressOf(0), salt.size.convert(), kCCPRFHmacAlgSHA256, rounds.convert(), to.addressOf(0), out.size.convert(),
            )
        }
    }
    return out.asByteArray()
}

/** Whether something in the home network listens there. [host] is an address of four numbers. */
fun isPortOpen(host: String, port: Int, millis: Int): Boolean = memScoped {
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4) return false
    val place = alloc<sockaddr_in>()
    place.sin_len = sizeOf<sockaddr_in>().convert()
    place.sin_family = AF_INET.convert()
    // Both are kept with the first byte first, whatever the processor does.
    place.sin_port = ((port and 0xFF shl 8) or (port shr 8 and 0xFF)).convert()
    place.sin_addr.s_addr = (parts[0] or (parts[1] shl 8) or (parts[2] shl 16) or (parts[3] shl 24)).toUInt()
    val line = socket(AF_INET, SOCK_STREAM, 0)
    if (line < 0) return false
    try {
        fcntl(line, F_SETFL, fcntl(line, F_GETFL, 0) or O_NONBLOCK)
        if (connect(line, place.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0) return true
        val wait = alloc<pollfd>()
        wait.fd = line
        wait.events = POLLOUT.convert()
        if (poll(wait.ptr, 1u, millis) <= 0) return false
        val problem = alloc<kotlinx.cinterop.IntVar>()
        val size = alloc<socklen_tVar>()
        size.value = sizeOf<kotlinx.cinterop.IntVar>().convert()
        getsockopt(line, SOL_SOCKET, SO_ERROR, problem.ptr, size.ptr)
        problem.value == 0
    } finally {
        close(line)
    }
}

internal fun isDarkPhone() =
    platform.UIKit.UIScreen.mainScreen.traitCollection.userInterfaceStyle == platform.UIKit.UIUserInterfaceStyle.UIUserInterfaceStyleDark

internal fun versionOfApp(): String = platform.Foundation.NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: ""

/** A small picture of a photo or of the first moments of a video. */
internal fun thumbnailOf(entry: app.learnbrowser.files.Entry, side: Int): android.graphics.Bitmap? {
    val file = entry.address?.path ?: return null
    if (!entry.isVideo) return runCatching { android.graphics.Bitmap.read(File(file).readBytes(), side) }.getOrNull()
    val maker = platform.AVFoundation.AVAssetImageGenerator(asset = platform.AVFoundation.AVURLAsset(uRL = NSURL.fileURLWithPath(file), options = null))
    maker.appliesPreferredTrackTransform = true
    maker.maximumSize = platform.CoreGraphics.CGSizeMake(side.toDouble(), side.toDouble())
    val picture = maker.copyCGImageAtTime(platform.CoreMedia.CMTimeMake(1, 1), null, null) ?: return null
    return android.graphics.Bitmap.ofPhoto(platform.UIKit.UIImage(cGImage = picture)).also { platform.CoreGraphics.CGImageRelease(picture) }
}
