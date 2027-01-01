package app.learnbrowser.files

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The PIN of the private folder. The PIN itself is not kept, so nobody can read it out, the app included. */
class PrivateLock(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("private", Context.MODE_PRIVATE)

    val hasPin get() = prefs.contains("hash")

    /** Seconds until the next try, after too many wrong ones. */
    val wait: Int get() = ((prefs.getLong("until", 0) - now() + 999) / 1000).coerceIn(0, LONGEST).toInt()

    fun set(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit {
            clear()
            putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            putString("hash", Base64.encodeToString(hash(pin, salt), Base64.NO_WRAP))
        }
    }

    fun remove() = prefs.edit { clear() }

    fun check(pin: String): Boolean {
        if (wait > 0) return false
        val salt = Base64.decode(prefs.getString("salt", null) ?: return true, Base64.NO_WRAP)
        val isRight = MessageDigest.isEqual(hash(pin, salt), Base64.decode(prefs.getString("hash", ""), Base64.NO_WRAP))
        val wrong = if (isRight) 0 else prefs.getInt("wrong", 0) + 1
        // 30 seconds after five wrong tries, then a minute, two and so on.
        val pause = if (wrong < TRIES) 0 else minOf(LONGEST, 30L shl minOf(wrong - TRIES, 10))
        prefs.edit {
            putInt("wrong", wrong)
            putLong("until", if (pause == 0L) 0 else now() + pause * 1000)
        }
        return isRight
    }

    private fun hash(pin: String, salt: ByteArray) =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)).encoded

    companion object {
        const val SHORTEST_PIN = 4
        const val LONGEST_PIN = 12
        private const val TRIES = 5
        private const val LONGEST = 3600L
    }
}
