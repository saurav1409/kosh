package app.kosh.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small things kept on this phone with a key held by Android's hardware-backed Keystore. The key
 * never leaves the Keystore and cannot be copied off the device, so a file encrypted with it is useless
 * anywhere else (including in a phone backup restored to another device).
 */
object DeviceCipher {
    private const val ALIAS = "kosh_local_v1"
    private const val PREFIX = "KV1:"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return PREFIX + Base64.getEncoder().encodeToString(c.iv + c.doFinal(plain))
    }

    fun decrypt(text: String): ByteArray {
        val all = Base64.getDecoder().decode(text.removePrefix(PREFIX))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        return c.doFinal(all, 12, all.size - 12)
    }

    fun isEncrypted(text: String) = text.startsWith(PREFIX)
}

/**
 * The vault key made from the user's vault passphrase (see [VaultCrypto]), kept on this phone so the vault
 * can be synced and backed up without asking for the passphrase every time. Stored encrypted by
 * [DeviceCipher]; the passphrase itself is never kept.
 */
class VaultKeys(context: Context) {
    private val prefs = context.getSharedPreferences("vault_keys", Context.MODE_PRIVATE)

    data class Key(val key: ByteArray, val salt: ByteArray, val iterations: Int)

    fun get(): Key? = runCatching {
        val wrapped = prefs.getString("key", null) ?: return null
        Key(
            DeviceCipher.decrypt(wrapped),
            Base64.getDecoder().decode(prefs.getString("salt", null)!!),
            prefs.getInt("iter", VaultCrypto.ITERATIONS),
        )
    }.getOrNull()

    val isSet: Boolean get() = prefs.contains("key")

    fun set(key: ByteArray, salt: ByteArray, iterations: Int) {
        prefs.edit()
            .putString("key", DeviceCipher.encrypt(key))
            .putString("salt", Base64.getEncoder().encodeToString(salt))
            .putInt("iter", iterations)
            .apply()
    }

    fun clear() = prefs.edit().clear().apply()
}
