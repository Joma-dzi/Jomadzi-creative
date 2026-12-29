package com.groo.app.security

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Software AES-256-GCM implementation for local unit/Robolectric tests where
 * AndroidKeyStore hardware backing is unavailable.
 */
class InMemoryAesGcmNoteCryptoManager(
    keyBytes: ByteArray = ByteArray(32).apply { SecureRandom().nextBytes(this) },
) : NoteCryptoManager {

    private val secretKey: SecretKey = SecretKeySpec(keyBytes, "AES")
    var requireAuthentication: Boolean = false
    var keyInvalidated: Boolean = false

    override fun isKeyValid(): Boolean = !keyInvalidated

    override fun encryptField(
        noteId: String,
        fieldName: String,
        plaintext: String,
    ): CryptoResult<String> {
        if (keyInvalidated) return CryptoResult.KeyInvalidated
        if (requireAuthentication) return CryptoResult.AuthenticationRequired
        return try {
            val cipher = Cipher.getInstance(AndroidKeystoreNoteCryptoManager.AES_GCM_TRANSFORMATION)
            val iv = ByteArray(12).apply { SecureRandom().nextBytes(this) }
            cipher.init(
                Cipher.ENCRYPT_MODE,
                secretKey,
                GCMParameterSpec(AndroidKeystoreNoteCryptoManager.GCM_TAG_LENGTH_BITS, iv),
            )
            cipher.updateAAD(AndroidKeystoreNoteCryptoManager.buildAad(noteId, fieldName))
            val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            CryptoResult.Success(Base64.getEncoder().encodeToString(combined))
        } catch (t: Throwable) {
            CryptoResult.Error(t)
        }
    }

    override fun decryptField(
        noteId: String,
        fieldName: String,
        ciphertextBase64: String,
    ): CryptoResult<String> {
        if (keyInvalidated) return CryptoResult.KeyInvalidated
        if (requireAuthentication) return CryptoResult.AuthenticationRequired
        return try {
            val combined = Base64.getDecoder().decode(ciphertextBase64)
            val ivLength = combined[0].toInt() and 0xFF
            val iv = combined.copyOfRange(1, 1 + ivLength)
            val encrypted = combined.copyOfRange(1 + ivLength, combined.size)
            val cipher = Cipher.getInstance(AndroidKeystoreNoteCryptoManager.AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey,
                GCMParameterSpec(AndroidKeystoreNoteCryptoManager.GCM_TAG_LENGTH_BITS, iv),
            )
            cipher.updateAAD(AndroidKeystoreNoteCryptoManager.buildAad(noteId, fieldName))
            val decrypted = cipher.doFinal(encrypted)
            CryptoResult.Success(String(decrypted, StandardCharsets.UTF_8))
        } catch (t: Throwable) {
            CryptoResult.Error(t)
        }
    }
}
