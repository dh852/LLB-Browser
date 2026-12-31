package android.util

import kotlin.io.encoding.Base64 as Coder

object Log {
    fun w(tag: String, problem: Throwable) = say("$tag: $problem")
    fun w(tag: String, text: String) = say("$tag: $text")
    fun i(tag: String, text: String) = say("$tag: $text")
    private fun say(text: String) = platform.Foundation.NSLog("LLBLog " + text.replace("%", "%%"))
}

object Base64 {
    const val DEFAULT = 0
    const val NO_WRAP = 2
    fun encodeToString(data: ByteArray, flags: Int) = Coder.encode(data)
    fun decode(text: String?, flags: Int): ByteArray = Coder.Mime.withPadding(Coder.PaddingOption.PRESENT_OPTIONAL).decode(text.orEmpty())
}

open class LruCache<K : Any, V : Any>(private val size: Int) {
    private val map = LinkedHashMap<K, V>()
    operator fun get(key: K): V? = map.remove(key)?.also { map[key] = it }
    fun put(key: K, value: V) {
        map.remove(key)
        map[key] = value
        while (map.size > size) map.remove(map.keys.first())
    }
}
