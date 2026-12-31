package java.security

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import okio.Buffer
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

class MessageDigest private constructor() {
    private val all = okio.HashingSink.sha256(okio.blackholeSink())
    fun update(data: ByteArray, from: Int, count: Int) { all.write(Buffer().write(data, from, count), count.toLong()) }
    fun digest(): ByteArray = all.hash.toByteArray()
    fun digest(data: ByteArray): ByteArray { update(data, 0, data.size); return digest() }

    companion object { fun getInstance(name: String): MessageDigest = MessageDigest().also { require(name == "SHA-256") } }
}

class SecureRandom {
    fun nextBytes(to: ByteArray) { to.usePinned { SecRandomCopyBytes(kSecRandomDefault, to.size.convert(), it.addressOf(0)) } }
}
