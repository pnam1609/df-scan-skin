package vn.dfscanskin.app.data.storage

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM backed by a non-exportable Android Keystore key. */
class AndroidKeystoreCipher(private val keyAlias: String = DEFAULT_KEY_ALIAS) : AuthenticatedCipher {
    /** Exercises both key purposes before OAuth; never replaces an existing alias or writes credentials. */
    fun verifyAvailable() {
        try {
            val plain = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val associatedData = "dfscanskin-storage-preflight".toByteArray(Charsets.US_ASCII)
            check(decrypt(encrypt(plain, associatedData), associatedData).contentEquals(plain))
        } catch (error: Exception) {
            throw SecureStorageUnavailable(error)
        }
    }

    override fun encrypt(plainText: ByteArray, associatedData: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(associatedData)
        check(cipher.iv.size == NONCE_SIZE) { "Unexpected AES-GCM nonce size" }
        val encrypted = cipher.doFinal(plainText)
        return ByteBuffer.allocate(1 + cipher.iv.size + encrypted.size)
            .put(FORMAT_VERSION).put(cipher.iv).put(encrypted).array()
    }

    override fun decrypt(cipherText: ByteArray, associatedData: ByteArray): ByteArray {
        require(cipherText.size > NONCE_SIZE + 1 && cipherText[0] == FORMAT_VERSION) { "Unsupported credential record" }
        val nonce = cipherText.copyOfRange(1, 1 + NONCE_SIZE)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getExistingKey(), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData)
        return cipher.doFinal(cipherText, 1 + NONCE_SIZE, cipherText.size - 1 - NONCE_SIZE)
    }

    private fun getOrCreateKey(): SecretKey = synchronized(KEY_LOCK) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return@synchronized it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        generator.generateKey()
    }

    private fun getExistingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(keyAlias, null) as? SecretKey
            ?: throw IllegalStateException("Credential encryption key is unavailable")
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "vn.dfscanskin.oauth.credentials.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION: Byte = 1
        const val NONCE_SIZE = 12
        const val TAG_BITS = 128
        val KEY_LOCK = Any()
    }
}
