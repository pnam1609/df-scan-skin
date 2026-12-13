package vn.dfscanskin.app.data.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** A bot credential value whose diagnostic representation never contains its identifier or token. */
class TelegramBotSecret internal constructor(
    val secretId: String,
    val botToken: String,
) {
    override fun toString() = "TelegramBotSecret(secretId=<redacted>, botToken=<redacted>)"
}

/** Encrypted bot-token operations kept separate from OAuth profile credentials. */
interface TelegramBotSecretStore {
    fun replace(secretId: String, botToken: String)
    fun read(secretId: String): TelegramBotSecret?
    fun delete(secretId: String)
}

/** Stores each Telegram bot token in a separate authenticated, atomically replaced record. */
class EncryptedTelegramBotSecretStore(
    private val directory: File,
    private val cipher: AuthenticatedCipher,
    private val files: AtomicFileStore = AtomicFileStoreImpl(),
) : TelegramBotSecretStore {
    init {
        directory.mkdirs()
    }

    override fun replace(secretId: String, botToken: String) {
        require(secretId.isNotBlank()) { "Secret ID is required" }
        require(botToken.isNotBlank()) { "Bot token is required" }
        files.write(fileFor(secretId), cipher.encrypt(encode(secretId, botToken), associatedData(secretId)))
    }

    override fun read(secretId: String): TelegramBotSecret? {
        require(secretId.isNotBlank()) { "Secret ID is required" }
        val encrypted = files.read(fileFor(secretId)) ?: return null
        return try {
            decode(cipher.decrypt(encrypted, associatedData(secretId))).also {
                require(it.secretId == secretId) { "Secret identity mismatch" }
            }
        } catch (_: Exception) {
            throw IllegalStateException("Telegram secret record is unavailable or invalid")
        }
    }

    override fun delete(secretId: String) {
        require(secretId.isNotBlank()) { "Secret ID is required" }
        files.delete(fileFor(secretId))
    }

    private fun fileFor(secretId: String): File = File(directory, "${sha256(domainId(secretId))}.secret")

    private fun associatedData(secretId: String) = domainId(secretId).toByteArray(StandardCharsets.UTF_8)

    private fun domainId(secretId: String) = "$DOMAIN_PREFIX:$secretId"

    private fun encode(secretId: String, botToken: String): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(secretId)
            output.writeUTF(botToken)
        }
        bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): TelegramBotSecret = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == FORMAT_VERSION) { "Unsupported Telegram secret format" }
        val result = TelegramBotSecret(input.readUTF(), input.readUTF())
        require(input.available() == 0) { "Unexpected Telegram secret data" }
        result
    }

    private fun sha256(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private companion object {
        const val DOMAIN_PREFIX = "telegram-bot-token:v1"
        const val FORMAT_VERSION = 1
    }
}
