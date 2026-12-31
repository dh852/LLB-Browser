package app.learnbrowser.ai

import app.learnbrowser.isPortOpen
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.sockaddr_in

/** Looks for the computer with the model in the Wi-Fi network the phone is in. */
class ComputerFinder(private val ownAddresses: () -> List<String> = ::wifiAddresses, private val port: Int = DEFAULT_PORT) {
    /** Addresses ("192.168.0.5:11434") where the port is open. Takes a few seconds at most. */
    suspend fun candidates(): List<String> = withContext(Dispatchers.IO) {
        val limit = Semaphore(32)
        coroutineScope {
            ownAddresses().flatMap(::neighbours).distinct()
                .map { host -> async { limit.withPermit { host.takeIf { isPortOpen(it, port, 600) } } } }
                .awaitAll().filterNotNull().map { "$it:$port" }
        }
    }

    fun network(): List<String> = ownAddresses().sorted()

    companion object {
        const val DEFAULT_PORT = 11434

        fun neighbours(own: String): List<String> {
            val prefix = own.substringBeforeLast('.')
            return (1..254).map { "$prefix.$it" }.filter { it != own }
        }
    }
}

/** en0 is the Wi-Fi of every iPhone; mobile internet has other names. */
private fun wifiAddresses(): List<String> = memScoped {
    val first = allocPointerTo<ifaddrs>()
    if (getifaddrs(first.ptr) != 0) return emptyList()
    val found = ArrayList<String>()
    var next = first.value
    while (next != null) {
        val one = next.pointed
        val address = one.ifa_addr
        if (address != null && address.pointed.sa_family.toInt() == AF_INET && one.ifa_name?.toKString().orEmpty().matches(Regex("en\\d+"))) {
            val number = address.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr
            found += (0..3).joinToString(".") { (number shr (8 * it) and 0xFFu).toString() }
        }
        next = one.ifa_next
    }
    freeifaddrs(first.value)
    found.filter { it.startsWith("192.168.") || it.startsWith("10.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(it) }
}
