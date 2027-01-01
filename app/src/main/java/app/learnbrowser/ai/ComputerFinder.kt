package app.learnbrowser.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** Looks for the computer with the model in the Wi-Fi network the phone is in. */
class ComputerFinder(
    private val ownAddresses: () -> List<InetAddress> = ::wifiAddresses,
    private val port: Int = DEFAULT_PORT,
) {
    /** Addresses ("192.168.0.5:11434") where the port is open. Takes a few seconds at most. */
    suspend fun candidates(): List<String> = withContext(Dispatchers.IO) {
        val limit = Semaphore(PARALLEL)
        coroutineScope {
            ownAddresses().flatMap(::neighbours).distinct()
                .map { host -> async { limit.withPermit { host.takeIf(::isOpen) } } }
                .awaitAll().filterNotNull().map { "$it:$port" }
        }
    }

    /** The Wi-Fi network the phone is in, by the phone's own addresses. Empty on mobile internet. */
    fun network(): List<String> = ownAddresses().map { it.hostAddress.orEmpty() }.sorted()

    private fun isOpen(host: String): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), CONNECT_MS) }
        true
    } catch (_: IOException) {
        false
    }

    companion object {
        const val DEFAULT_PORT = 11434
        private const val PARALLEL = 64
        private const val CONNECT_MS = 600

        /** Home networks have up to 254 devices that differ in the last number of the address. */
        fun neighbours(own: InetAddress): List<String> {
            val prefix = own.hostAddress.orEmpty().substringBeforeLast('.')
            return (1..254).map { "$prefix.$it" }.filter { it != own.hostAddress }
        }

        /** Only Wi-Fi and cable: a mobile operator's network must not be scanned. */
        private fun wifiAddresses(): List<InetAddress> =
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && Regex("^(wlan|swlan|ap|eth)\\d*$").matches(it.name) }
                .flatMap { it.inetAddresses.asSequence() }
                .filter { it is Inet4Address && it.isSiteLocalAddress }
                .toList()
    }
}
