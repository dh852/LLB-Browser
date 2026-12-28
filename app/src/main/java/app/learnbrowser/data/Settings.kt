package app.learnbrowser.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Null until the first launch is completed. */
    var target: Language?
        get() = prefs.getString("target", null)?.let(::Language)
        set(value) = prefs.edit { putString("target", value?.code) }

    var native: Language
        get() = prefs.getString("native", null)?.let(::Language) ?: Languages.ofSystem()
        set(value) = prefs.edit { putString("native", value.code) }

    var translateOnTap: Boolean
        get() = prefs.getBoolean("translate_on_tap", true)
        set(value) = prefs.edit { putBoolean("translate_on_tap", value) }

    /** Page to reopen after a restart, so a book continues where it was left. */
    var lastUrl: String?
        get() = prefs.getString("last_url", null)
        set(value) = prefs.edit { putString("last_url", value) }

    var model: String
        get() = prefs.getString("model", null) ?: AI_MODELS.first()
        set(value) = prefs.edit { putString("model", value) }

    /** Temporary, until the project has its own server. Stored encrypted. */
    var apiKey: String
        get() = prefs.getString("api_key", null)?.let(::decrypt).orEmpty()
        set(value) = prefs.edit {
            if (value.isBlank()) remove("api_key") else putString("api_key", encrypt(value.trim()))
        }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        return listOf(cipher.iv, cipher.doFinal(text.toByteArray()))
            .joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
    }

    /** Null when the system has dropped the key; the user then enters the API key again. */
    private fun decrypt(stored: String): String? = try {
        val (iv, data) = stored.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data))
    } catch (_: GeneralSecurityException) {
        null
    }

    companion object {
        val AI_MODELS = listOf("claude-opus-5-6", "claude-sonnet-5-6", "claude-haiku-5-5")
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "settings"
        private const val CIPHER = "AES/GCM/NoPadding"
    }
}
