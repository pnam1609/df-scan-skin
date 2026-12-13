package vn.dfscanskin.app.data.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.dfscanskin.app.data.storage.AtomicFileStore
import vn.dfscanskin.app.data.storage.AuthenticatedCipher
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class TelegramDeliveryConfigTest {
    @Test
    fun validatesTokenAndDestinationWithoutEchoingValues() {
        val token = "123456789:abcdefghijklmnopqrstuvwxyz_ABC-123"
        val chat = "-1001234567890"

        assertTrue(TelegramConfigValidator.isValidBotToken(token))
        assertTrue(TelegramConfigValidator.isValidChatId(chat))
        assertTrue(TelegramConfigValidator.isValidChatId("@my_watch_channel"))
        assertFalse(TelegramConfigValidator.isValidChatId("0"))
        assertFalse(TelegramConfigValidator.isValidBotToken("$token/extra"))
        assertFalse(TelegramConfigValidator.isValidBotToken("$token\n"))
        assertFalse(TelegramConfigValidator.isValidChatId("https://t.me/someone"))
        assertFalse(TelegramConfigValidator.isValidChatId("-999999999999999999999999"))
        assertFalse(TelegramDeliveryConfig(token, chat).toString().contains(token))
        assertFalse(TelegramDeliveryConfig(token, chat).toString().contains(chat))
    }

    @Test
    fun savesTokenAndDestinationAsOneEncryptedRecord() {
        val files = MemoryFiles()
        val file = File("telegram-config.bin")
        val store = EncryptedTelegramDeliveryConfigStore(file, JvmAesGcm(), files)
        val repository = TelegramDeliveryConfigRepository(store)
        val token = "123456789:abcdefghijklmnopqrstuvwxyz_ABC-123"
        val chat = "-1001234567890"

        assertEquals(TelegramConfigWriteResult.Saved, repository.replace(token, chat))
        assertEquals(TelegramConfigSnapshot(TelegramConfigStatus.READY), repository.status())
        assertEquals("<redacted>", repository.readValidated()?.botToken?.replace(token, "<redacted>"))
        val encrypted = files.read(file)!!
        assertFalse(String(encrypted, Charsets.UTF_8).contains(token))
        assertFalse(String(encrypted, Charsets.UTF_8).contains(chat))
        assertNotEquals(token, repository.readValidated().toString())
    }

    @Test
    fun rejectsInvalidInputBeforeWritingAnyConfiguration() {
        val files = MemoryFiles()
        val repository = TelegramDeliveryConfigRepository(EncryptedTelegramDeliveryConfigStore(File("config"), JvmAesGcm(), files))

        assertEquals(
            TelegramConfigWriteResult.Rejected(TelegramConfigError.INVALID_BOT_TOKEN),
            repository.replace("invalid-token", "123456"),
        )
        assertEquals(TelegramConfigSnapshot(TelegramConfigStatus.NOT_CONFIGURED), repository.status())
        assertTrue(files.contents.isEmpty())
    }

    @Test
    fun failedAtomicWriteDoesNotReplaceExistingConfiguration() {
        val backing = MemoryFiles()
        val file = File("config")
        val cipher = JvmAesGcm()
        val repository = TelegramDeliveryConfigRepository(EncryptedTelegramDeliveryConfigStore(file, cipher, backing))
        val oldToken = "123456789:abcdefghijklmnopqrstuvwxyz_ABC-123"
        val oldChat = "-1001234567890"
        val nextToken = "987654321:zyxwvutsrqponmlkjihgfedcba_321-CBA"
        assertEquals(TelegramConfigWriteResult.Saved, repository.replace(oldToken, oldChat))
        val failedWrite = object : AtomicFileStore by backing {
            override fun write(file: File, bytes: ByteArray) { throw IllegalStateException("write failed") }
        }
        val failedRepository = TelegramDeliveryConfigRepository(EncryptedTelegramDeliveryConfigStore(file, cipher, failedWrite))

        assertEquals(TelegramConfigWriteResult.Rejected(TelegramConfigError.STORAGE_UNAVAILABLE), failedRepository.replace(nextToken, "987654321"))
        assertEquals(oldToken.replace(oldToken, "<redacted>"), repository.readValidated()?.botToken?.replace(oldToken, "<redacted>"))
        assertEquals(TelegramConfigSnapshot(TelegramConfigStatus.READY), repository.status())
    }

    @Test
    fun explicitTestActionIsRequiredBeforeAnyNetworkCall() {
        val token = "123456789:abcdefghijklmnopqrstuvwxyz_ABC-123"
        val repository = TelegramDeliveryConfigRepository(
            EncryptedTelegramDeliveryConfigStore(File("config"), JvmAesGcm(), MemoryFiles()),
        )
        repository.replace(token, "123456")
        var sends = 0
        val sender = TelegramTestMessageSender(repository, TelegramTextTransport { _, _, _ ->
            sends++
            TelegramSendOutcome.Confirmed(12)
        })

        assertEquals(TelegramTestMessageResult.NotExplicitlyRequested, sender.sendAfterUserAction(false))
        assertEquals(0, sends)
        assertEquals(TelegramTestMessageResult.Sent(12), sender.sendAfterUserAction(true))
        assertEquals(1, sends)
    }

    private class MemoryFiles : AtomicFileStore {
        val contents = mutableMapOf<String, ByteArray>()
        override fun write(file: File, bytes: ByteArray) { contents[file.path] = bytes.copyOf() }
        override fun read(file: File) = contents[file.path]?.copyOf()
        override fun delete(file: File) { contents.remove(file.path) }
        override fun files(directory: File) = emptyList<File>()
    }

    private class JvmAesGcm : AuthenticatedCipher {
        private val key = SecretKeySpec(ByteArray(16) { it.toByte() }, "AES")
        override fun encrypt(plainText: ByteArray, associatedData: ByteArray): ByteArray {
            val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(associatedData)
            return nonce + cipher.doFinal(plainText)
        }
        override fun decrypt(cipherText: ByteArray, associatedData: ByteArray): ByteArray {
            val nonce = cipherText.copyOfRange(0, 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(associatedData)
            return cipher.doFinal(cipherText, 12, cipherText.size - 12)
        }
    }
}
