package java.util.concurrent

enum class TimeUnit(private val nanos: Long) {
    MILLISECONDS(1_000_000), SECONDS(1_000_000_000), MINUTES(60_000_000_000);
    fun toNanos(value: Long) = value * nanos
    fun toMillis(value: Long) = value * nanos / 1_000_000
}

/** The callers do not depend on more than plain calls, which are held one by one. */
class ConcurrentHashMap<K, V> {
    private val map = HashMap<K, V>()
    operator fun get(key: K): V? = shim.synchronized(this) { map[key] }
    operator fun set(key: K, value: V) { shim.synchronized(this) { map[key] = value } }
    fun remove(key: K): V? = shim.synchronized(this) { map.remove(key) }
    operator fun contains(key: K) = get(key) != null
    val keys: Set<K> get() = shim.synchronized(this) { map.keys.toSet() }
    fun clear() = shim.synchronized(this) { map.clear() }
}

/** Opens once and for all. */
class CountDownLatch(private var count: Int) {
    fun countDown() { count = 0 }
    fun await(time: Long, unit: TimeUnit): Boolean = count == 0
}
