package vn.dfscanskin.app.data.storage

import java.io.File
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramBotSecretStoreTest {
    @Test
    fun encryptedRecordSurvivesStoreRecreationWithoutPersistingToken() = withTempDirectory { root ->
        val key = testKey()
        val token = "bot-token-test-sentinel"
        EncryptedTelegramBotSecretStore(root, JvmAesGcm(key)).replace("telegram-primary", token)

        val persisted = root.listFiles()!!.single().readBytes()
        val recovered = EncryptedTelegramBotSecretStore(root, JvmAesGcm(key)).read("telegram-primary")

        assertEquals(token, recovered?.botToken)
        assertEquals("telegram-primary", recovered?.secretId)
        assertFalse(String(persisted).contains(token))
    }

    @Test
    fun replacementFailurePreservesPreviousSecret() = withTempDirectory { root ->
        val key = testKey()
        EncryptedTelegramBotSecretStore(root, JvmAesGcm(key)).replace("primary", "old-test-token")
        val broken = EncryptedTelegramBotSecretStore(root, JvmAesGcm(key), FailWrite())

        runCatching { broken.replace("primary", "new-test-token") }

        assertEquals("old-test-token", EncryptedTelegramBotSecretStore(root, JvmAesGcm(key)).read("primary")?.botToken)
    }

    @Test
    fun recordsAreBoundToSecretIdAndUseSeparateFiles() = withTempDirectory { root ->
        val store = EncryptedTelegramBotSecretStore(root, JvmAesGcm(testKey()))
        store.replace("first", "first-token")
        store.replace("second", "second-token")

        assertEquals(2, root.listFiles()!!.size)
        assertEquals("first-token", store.read("first")?.botToken)
        assertEquals("second-token", store.read("second")?.botToken)
    }

    @Test
    fun copyingCiphertextToAnotherSecretIdIsRejected() = withTempDirectory { root ->
        val store = EncryptedTelegramBotSecretStore(root, JvmAesGcm(testKey()))
        store.replace("first", "first-token")
        val source = root.listFiles()!!.single()
        source.copyTo(File(root, fileNameFor("second")))

        org.junit.Assert.assertThrows(IllegalStateException::class.java) { store.read("second") }
    }

    @Test
    fun deletingSecretLeavesOtherSecretAndForeignFilesUntouched() = withTempDirectory { root ->
        val store = EncryptedTelegramBotSecretStore(root, JvmAesGcm(testKey()))
        store.replace("first", "first-token")
        store.replace("second", "second-token")
        val foreign = File(root, "notes.txt").apply { writeText("keep") }

        store.delete("first")

        assertNull(store.read("first"))
        assertEquals("second-token", store.read("second")?.botToken)
        assertTrue(foreign.exists())
    }

    @Test
    fun secretValueDiagnosticRepresentationRedactsIdentifierAndToken() {
        val secret = TelegramBotSecret("telegram-id-sentinel", "bot-token-sentinel")

        assertFalse(secret.toString().contains("telegram-id-sentinel"))
        assertFalse(secret.toString().contains("bot-token-sentinel"))
        assertTrue(secret.toString().contains("<redacted>"))
    }

    private fun testKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun fileNameFor(secretId: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest("telegram-bot-token:v1:$secretId".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) } + ".secret"

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("dfscan-telegram-secret-test-").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private class JvmAesGcm(private val key: SecretKey) : AuthenticatedCipher {
        override fun encrypt(plainText: ByteArray, associatedData: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(associatedData)
            return cipher.iv + cipher.doFinal(plainText)
        }

        override fun decrypt(cipherText: ByteArray, associatedData: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, cipherText.copyOfRange(0, 12)))
            cipher.updateAAD(associatedData)
            return cipher.doFinal(cipherText, 12, cipherText.size - 12)
        }
    }

    private class FailWrite : AtomicFileStore by AtomicFileStoreImpl() {
        override fun write(file: File, bytes: ByteArray) = error("simulated atomic replacement failure")
    }
}
