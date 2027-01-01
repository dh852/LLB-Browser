@file:Suppress("FunctionName", "UNUSED_PARAMETER")

package shim

import java.util.Locale
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlin.concurrent.atomics.AtomicReference
import kotlin.time.TimeSource
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSString
import platform.Foundation.NSStringEncoding
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.posix.memcpy

/** What Kotlin has only together with Java. Every shared file imports this package. */
object System {
    private val start = TimeSource.Monotonic.markNow()
    fun currentTimeMillis() = (NSDate().timeIntervalSince1970 * 1000).toLong()
    fun nanoTime() = 1_000_000_000L + start.elapsedNow().inWholeNanoseconds
}

class Runtime { fun availableProcessors() = 4; companion object { fun getRuntime() = Runtime() } }
class SecurityException : RuntimeException()
class LinkageError : RuntimeException()

private val oneForAll = NSRecursiveLock()

/** One lock for everything: the shared code holds locks only for moments. */
fun <T> synchronized(lock: Any, block: () -> T): T {
    oneForAll.lock()
    try {
        return block()
    } finally {
        oneForAll.unlock()
    }
}

class Charset(val name: String, internal val encoding: NSStringEncoding)

object Charsets {
    val UTF_8 = Charset("UTF-8", 4u)
    val US_ASCII = Charset("US-ASCII", 1u)
    val ISO_8859_1 = Charset("ISO-8859-1", 5u)
    val UTF_16 = Charset("UTF-16", 10u)
}

fun charset(name: String): Charset = when (name.uppercase()) {
    "UTF-8", "UTF8" -> Charsets.UTF_8
    "US-ASCII", "ASCII" -> Charsets.US_ASCII
    "ISO-8859-1", "LATIN1" -> Charsets.ISO_8859_1
    "UTF-16", "UTF-16LE", "UTF-16BE" -> Charsets.UTF_16
    "WINDOWS-1251", "CP1251" -> Charset("windows-1251", 11u)
    "WINDOWS-1252", "CP1252" -> Charset("windows-1252", 12u)
    "WINDOWS-1250", "CP1250" -> Charset("windows-1250", 15u)
    "WINDOWS-1253" -> Charset("windows-1253", 13u)
    "WINDOWS-1254" -> Charset("windows-1254", 14u)
    "ISO-8859-2" -> Charset("ISO-8859-2", 9u)
    "SHIFT_JIS", "SHIFT-JIS" -> Charset("Shift_JIS", 8u)
    "EUC-JP" -> Charset("EUC-JP", 3u)
    "KOI8-R" -> Charset("KOI8-R", 0x80000A02u)
    "GB18030", "GBK", "GB2312" -> Charset("GB18030", 0x80000632u)
    else -> throw IllegalArgumentException(name)
}

fun String(data: ByteArray, charset: Charset = Charsets.UTF_8): String = when (charset.encoding.toInt()) {
    4 -> data.decodeToString()
    5, 1 -> CharArray(data.size) { (data[it].toInt() and 0xFF).toChar() }.concatToString()
    else -> NSString.create(data.toNSData(), charset.encoding)?.toString().orEmpty()
}
fun String(data: ByteArray, from: Int, count: Int, charset: Charset = Charsets.UTF_8): String = String(data.copyOfRange(from, from + count), charset)
fun String.toByteArray(): ByteArray = encodeToByteArray()

@OptIn(kotlinx.cinterop.BetaInteropApi::class)
fun ByteArray.toNSData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { out ->
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
}

/** Only what the shared code uses: %s, %d, %x, %02x, %.1f, %1$s. */
fun String.format(vararg args: Any?): String {
    var next = 0
    return Regex("%(?:(\\d+)\\$)?(0?)(\\d*)(?:\\.(\\d+))?([sdxXf%])").replace(this) { match ->
        val (place, zero, width, digits, kind) = match.destructured
        if (kind == "%") return@replace "%"
        val value = args.getOrNull(if (place.isNotEmpty()) place.toInt() - 1 else next++)
        val text = when (kind) {
            "x", "X" -> when (value) {
                is Byte -> (value.toInt() and 0xFF).toString(16)
                is Int -> value.toUInt().toString(16)
                else -> (value as Number).toLong().toULong().toString(16)
            }.let { if (kind == "X") it.uppercase() else it }
            "f" -> fixed((value as Number).toDouble(), digits.ifEmpty { "6" }.toInt())
            else -> value.toString()
        }
        if (width.isEmpty()) text else text.padStart(width.toInt(), if (zero.isEmpty()) ' ' else '0')
    }
}
fun String.format(locale: Locale?, vararg args: Any?): String = format(*args)

private fun fixed(value: Double, digits: Int): String {
    var scale = 1L
    repeat(digits) { scale *= 10 }
    val all = kotlin.math.round(kotlin.math.abs(value) * scale).toLong()
    val sign = if (value < 0 && all > 0) "-" else ""
    return sign + all / scale + if (digits > 0) "." + (all % scale).toString().padStart(digits, '0') else ""
}

fun String.lowercase(locale: Locale) = lowercase()
fun String.uppercase(locale: Locale) = uppercase()
fun Char.titlecase(locale: Locale) = titlecase()
fun <K, V> MutableMap<K, V>.putIfAbsent(key: K, value: V): V? = this[key] ?: run { this[key] = value; null }
fun String.codePointCount() = count { !it.isLowSurrogate() }
fun formatted(text: String, vararg args: Any?): String = text.format(*args)
/** With the decimal mark of the language. */
fun formatted(locale: Locale, text: String, vararg args: Any?): String = text.format(*args).let { if (locale.language in COMMA) it.replace(".", ",") else it }
private val COMMA = setOf("ru", "uk", "de", "fr", "es", "it", "pl", "pt")
