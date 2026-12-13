package vn.dfscanskin.app.data.telegram

import vn.dfscanskin.app.data.storage.AtomicFileStore
import vn.dfscanskin.app.data.storage.AtomicFileStoreImpl
import vn.dfscanskin.app.data.storage.AuthenticatedCipher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

enum class TelegramConfigStatus { NOT_CONFIGURED, READY, INVALID }
enum class TelegramConfigError { INVALID_BOT_TOKEN, INVALID_CHAT_DESTINATION, STORAGE_UNAVAILABLE }

class TelegramDeliveryConfig internal constructor(
    val botToken: String,
    val chatId: String,
) {
    override fun toString() = "TelegramDeliveryConfig(botToken=<redacted>, chatId=<redacted>)"
}

data class TelegramConfigSnapshot(val status: TelegramConfigStatus)

sealed interface TelegramConfigWriteResult {
    data object Saved : TelegramConfigWriteResult
    data class Rejected(val error: TelegramConfigError) : TelegramConfigWriteResult
}

object TelegramConfigValidator {
    fun isValidBotToken(value: String): Boolean {
        if (value.length !in 8..256 || value.any(Char::isWhitespace)) return false
        val separator = value.indexOf(':')
        if (separator <= 0 || separator != value.lastIndexOf(':')) return false
        val botId = value.substring(0, separator)
        val secret = value.substring(separator + 1)
        return botId.matches(Regex("[0-9]{1,20}")) && botId.any { it != '0' } &&
            secret.isNotEmpty() && secret.length <= 220 && secret.matches(Regex("[A-Za-z0-9_-]+"))
    }

    fun isValidChatId(value: String): Boolean {
        if (value.length !in 1..128 || value.any(Char::isWhitespace)) return false
        if (value.matches(Regex("-?[0-9]{1,20}"))) return value.toLongOrNull()?.let { it != 0L } == true
        return value.matches(Regex("@[A-Za-z0-9_]{1,64}"))
    }
}

interface TelegramDeliveryConfigStore {
    fun replace(botToken: String, chatId: String)
    fun read(): TelegramDeliveryConfig?
    fun delete()
}

/** Encrypts the token and destination as one atomic configuration record. */
class EncryptedTelegramDeliveryConfigStore(
    private val file: File,
    private val cipher: AuthenticatedCipher,
    private val files: AtomicFileStore = AtomicFileStoreImpl(),
) : TelegramDeliveryConfigStore {
    @Synchronized
    override fun replace(botToken: String, chatId: String) {
        require(TelegramConfigValidator.isValidBotToken(botToken) && TelegramConfigValidator.isValidChatId(chatId))
        val bytes = ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { output ->
                output.writeInt(FORMAT_VERSION)
                output.writeUTF(botToken)
                output.writeUTF(chatId)
            }
            buffer.toByteArray()
        }
        files.write(file, cipher.encrypt(bytes, ASSOCIATED_DATA))
    }

    @Synchronized
    override fun read(): TelegramDeliveryConfig? {
        val encrypted = files.read(file) ?: return null
        require(encrypted.size <= MAX_ENCRYPTED_BYTES) { "Telegram destination record is too large" }
        return try {
            DataInputStream(ByteArrayInputStream(cipher.decrypt(encrypted, ASSOCIATED_DATA))).use { input ->
                require(input.readInt() == FORMAT_VERSION)
                val botToken = input.readUTF()
                val chatId = input.readUTF()
                require(
                    input.available() == 0 && TelegramConfigValidator.isValidBotToken(botToken) &&
                        TelegramConfigValidator.isValidChatId(chatId),
                )
                TelegramDeliveryConfig(botToken, chatId)
            }
        } catch (_: Exception) {
            throw IllegalStateException("Telegram delivery configuration is unavailable or invalid")
        }
    }

    @Synchronized
    override fun delete() = files.delete(file)

    private companion object {
        const val FORMAT_VERSION = 1
        const val MAX_ENCRYPTED_BYTES = 4 * 1024
        val ASSOCIATED_DATA = "telegram-chat-destination:v1".toByteArray(Charsets.US_ASCII)
    }
}

/** Validates before writing secrets and never exposes stored values in the settings status. */
class TelegramDeliveryConfigRepository(
    private val store: TelegramDeliveryConfigStore,
) {
    @Synchronized
    fun replace(botToken: String, chatId: String): TelegramConfigWriteResult {
        if (!TelegramConfigValidator.isValidBotToken(botToken)) return TelegramConfigWriteResult.Rejected(TelegramConfigError.INVALID_BOT_TOKEN)
        if (!TelegramConfigValidator.isValidChatId(chatId)) return TelegramConfigWriteResult.Rejected(TelegramConfigError.INVALID_CHAT_DESTINATION)
        return try {
            store.replace(botToken, chatId)
            TelegramConfigWriteResult.Saved
        } catch (_: Exception) {
            TelegramConfigWriteResult.Rejected(TelegramConfigError.STORAGE_UNAVAILABLE)
        }
    }

    @Synchronized
    fun status(): TelegramConfigSnapshot {
        return try {
            val config = store.read()
            when {
                config == null -> TelegramConfigSnapshot(TelegramConfigStatus.NOT_CONFIGURED)
                TelegramConfigValidator.isValidBotToken(config.botToken) && TelegramConfigValidator.isValidChatId(config.chatId) ->
                    TelegramConfigSnapshot(TelegramConfigStatus.READY)
                else -> TelegramConfigSnapshot(TelegramConfigStatus.INVALID)
            }
        } catch (_: Exception) {
            TelegramConfigSnapshot(TelegramConfigStatus.INVALID)
        }
    }

    @Synchronized
    internal fun readValidated(): TelegramDeliveryConfig? = try {
        store.read()?.takeIf { TelegramConfigValidator.isValidBotToken(it.botToken) && TelegramConfigValidator.isValidChatId(it.chatId) }
    } catch (_: Exception) {
        null
    }

    @Synchronized
    fun clear() {
        store.delete()
    }
}

sealed interface TelegramTestMessageResult {
    data object NotExplicitlyRequested : TelegramTestMessageResult
    data object ConfigurationUnavailable : TelegramTestMessageResult
    data class Sent(val messageId: Long) : TelegramTestMessageResult
    data object RateLimited : TelegramTestMessageResult
    data object Rejected : TelegramTestMessageResult
    data object DeliveryUnknown : TelegramTestMessageResult
}

/** Test delivery is only callable through an explicit user action and sends fixed text. */
class TelegramTestMessageSender(
    private val config: TelegramDeliveryConfigRepository,
    private val transport: TelegramTextTransport,
) {
    fun sendAfterUserAction(explicitlyRequested: Boolean): TelegramTestMessageResult {
        if (!explicitlyRequested) return TelegramTestMessageResult.NotExplicitlyRequested
        val deliveryConfig = config.readValidated() ?: return TelegramTestMessageResult.ConfigurationUnavailable
        return when (val result = transport.send(deliveryConfig.botToken, deliveryConfig.chatId, TEST_MESSAGE)) {
            is TelegramSendOutcome.Confirmed -> TelegramTestMessageResult.Sent(result.messageId)
            is TelegramSendOutcome.RateLimited -> TelegramTestMessageResult.RateLimited
            is TelegramSendOutcome.Rejected -> TelegramTestMessageResult.Rejected
            TelegramSendOutcome.DeliveryUnknown -> TelegramTestMessageResult.DeliveryUnknown
        }
    }

    private companion object { const val TEST_MESSAGE = "DFScanSkin: Telegram test message" }
}
