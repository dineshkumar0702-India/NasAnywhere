package app.nasanywhere

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Saves the login; the password is encrypted with a key held by the Android Keystore. */
class Credentials(context: Context) {
    private val prefs = context.getSharedPreferences("login", Context.MODE_PRIVATE)

    val host: String get() = prefs.getString("host", null) ?: "192.168.0.206"
    val user: String get() = prefs.getString("user", null) ?: ""
    val saved: Boolean get() = prefs.contains("password")

    fun password(): String? = try {
        val (iv, data) = prefs.getString("password", null)!!.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance(ALGORITHM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(c.doFinal(data))
    } catch (_: Exception) { null }

    fun save(host: String, user: String, password: String) {
        val c = Cipher.getInstance(ALGORITHM)
        c.init(Cipher.ENCRYPT_MODE, key())
        val data = c.doFinal(password.toByteArray())
        val text = listOf(c.iv, data).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        prefs.edit().putString("host", host).putString("user", user).putString("password", text).apply()
    }

    fun forgetPassword() = prefs.edit().remove("password").apply()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("login", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder("login", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    private companion object { const val ALGORITHM = "AES/GCM/NoPadding" }
}
