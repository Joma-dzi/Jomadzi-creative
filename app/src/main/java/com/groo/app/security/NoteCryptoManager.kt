package com.groo.app.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

sealed interface CryptoResult<out T> {
    data class Success<T>(val value: T) : CryptoResult<T>
    data object AuthenticationRequired : CryptoResult<Nothing>
    data object KeyInvalidated : CryptoResult<Nothing>
    data class Error(val cause: Throwable) : CryptoResult<Nothing>
}

interface NoteCryptoManager {
    fun encryptField(noteId: String, fieldName: String, plaintext: String): CryptoResult<String>
    fun decryptField(noteId: String, fieldName: String, ciphertextBase64: String): CryptoResult<String>
    fun isKeyValid(): Boolean
}

class AndroidKeystoreNoteCryptoManager(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : NoteCryptoManager {

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existingKey = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existingKey != null) return existingKey

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val builder = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                AUTH_VALIDITY_DURATION_SECONDS,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(AUTH_VALIDITY_DURATION_SECONDS)
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    override fun isKeyValid(): Boolean {
        return try {
            val key = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            true
        } catch (_: KeyPermanentlyInvalidatedException) {
            false
        } catch (_: UserNotAuthenticatedException) {
            // Key exists and is valid, just waiting for user authentication.
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun encryptField(
        noteId: String,
        fieldName: String,
        plaintext: String,
    ): CryptoResult<String> {
        return try {
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            cipher.updateAAD(buildAad(noteId, fieldName))
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            CryptoResult.Success(Base64.encodeToString(combined, Base64.NO_WRAP))
        } catch (_: UserNotAuthenticatedException) {
            CryptoResult.AuthenticationRequired
        } catch (_: KeyPermanentlyInvalidatedException) {
            CryptoResult.KeyInvalidated
        } catch (e: Exception) {
            CryptoResult.Error(e)
        }
    }

    override fun decryptField(
        noteId: String,
        fieldName: String,
        ciphertextBase64: String,
    ): CryptoResult<String> {
        return try {
            val secretKey = getOrCreateSecretKey()
            val combined = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
            if (combined.size < 2) {
                return CryptoResult.Error(IllegalArgumentException("Malformed ciphertext"))
            }
            val ivLength = combined[0].toInt() and 0xFF
            if (ivLength <= 0 || combined.size <= 1 + ivLength) {
                return CryptoResult.Error(IllegalArgumentException("Invalid IV length"))
            }
            val iv = combined.copyOfRange(1, 1 + ivLength)
            val encrypted = combined.copyOfRange(1 + ivLength, combined.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            cipher.updateAAD(buildAad(noteId, fieldName))
            val decrypted = cipher.doFinal(encrypted)
            CryptoResult.Success(String(decrypted, StandardCharsets.UTF_8))
        } catch (_: UserNotAuthenticatedException) {
            CryptoResult.AuthenticationRequired
        } catch (_: KeyPermanentlyInvalidatedException) {
            CryptoResult.KeyInvalidated
        } catch (e: Exception) {
            CryptoResult.Error(e)
        }
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "groo_note_master_key_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        const val AES_KEY_SIZE_BITS = 256
        const val GCM_TAG_LENGTH_BITS = 128
        const val AUTH_VALIDITY_DURATION_SECONDS = 300

        const val FIELD_TITLE = "title"
        const val FIELD_CONTENT = "content"

        fun buildAad(noteId: String, fieldName: String): ByteArray {
            return "groo:$noteId:$fieldName".toByteArray(StandardCharsets.UTF_8)
        }
    }
}
