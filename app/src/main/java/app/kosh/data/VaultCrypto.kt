package app.kosh.data

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seals the vault with a key made from the user's vault passphrase, so it can leave the phone (cloud sync,
 * backup files) without anyone else being able to read it — Firebase, Google, or whoever finds the file.
 *
 * Key: PBKDF2-HMAC-SHA256 over the passphrase and a random salt. Cipher: AES-256-GCM, which also detects a
 * wrong passphrase or a tampered file. The web app uses the same format through the browser's WebCrypto.
 *
 * Envelope: {"enc":"AES-256-GCM","kdf":"PBKDF2-HMAC-SHA256","iter":…,"salt":…,"iv":…,"ct":…}, all binary
 * values Base64. The passphrase itself is never stored anywhere.
 */
object VaultCrypto {
    const val ENC = "AES-256-GCM"
    const val KDF = "PBKDF2-HMAC-SHA256"
    const val ITERATIONS = 310_000
    const val MIN_PASSPHRASE = 8

    private val random = SecureRandom()
    private val b64e = Base64.getEncoder()
    private val b64d = Base64.getDecoder()

    class WrongPassphrase : Exception("That vault passphrase is not right")

    fun newSalt(): ByteArray = ByteArray(16).also(random::nextBytes)

    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun seal(plain: String, key: ByteArray, salt: ByteArray, iterations: Int = ITERATIONS): String {
        val iv = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return JSONObject().put("enc", ENC).put("kdf", KDF).put("iter", iterations)
            .put("salt", b64e.encodeToString(salt)).put("iv", b64e.encodeToString(iv)).put("ct", b64e.encodeToString(ct))
            .toString()
    }

    /** @throws WrongPassphrase when [key] does not open it */
    fun open(envelope: String, key: ByteArray): String {
        val o = JSONObject(envelope)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b64d.decode(o.getString("iv"))))
        return try {
            String(c.doFinal(b64d.decode(o.getString("ct"))), Charsets.UTF_8)
        } catch (e: javax.crypto.BadPaddingException) { // includes AEADBadTagException: the key is wrong or the data was changed
            throw WrongPassphrase()
        }
    }

    /** Opens an envelope with the passphrase alone, using the salt and work factor it carries. */
    fun openWithPassphrase(envelope: String, passphrase: String): String =
        open(envelope, deriveKey(passphrase, saltOf(envelope), iterationsOf(envelope)))

    fun isSealed(payload: String?): Boolean =
        payload != null && runCatching { JSONObject(payload).optString("enc") == ENC }.getOrDefault(false)

    fun saltOf(envelope: String): ByteArray = b64d.decode(JSONObject(envelope).getString("salt"))
    fun iterationsOf(envelope: String): Int = JSONObject(envelope).optInt("iter", ITERATIONS)
}
