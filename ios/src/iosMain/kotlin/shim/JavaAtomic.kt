package java.util.concurrent.atomic

class AtomicInteger(private var value: Int = 0) {
    fun incrementAndGet() = shim.synchronized(this) { ++value }
    fun getAndSet(new: Int) = shim.synchronized(this) { value.also { value = new } }
    fun set(new: Int) { getAndSet(new) }
    fun get() = shim.synchronized(this) { value }
}
