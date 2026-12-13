package vn.dfscanskin.app.data.telegram

import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

sealed interface TelegramSendOutcome {
    data class Confirmed(val messageId: Long) : TelegramSendOutcome
    data class RateLimited(val retryAfterSeconds: Long?) : TelegramSendOutcome
    data class Rejected(val httpStatus: Int, val apiErrorCode: Int?) : TelegramSendOutcome
    data object DeliveryUnknown : TelegramSendOutcome
}

fun interface TelegramTextTransport {
    /** Network failures are ambiguous: the remote send may have been accepted before the response was lost. */
    fun send(botToken: String, chatId: String, text: String): TelegramSendOutcome
}

fun interface TelegramHttpConnectionFactory {
    fun open(url: URL): HttpURLConnection
}

class TelegramBotApiTextTransport(
    private val connections: TelegramHttpConnectionFactory = TelegramHttpConnectionFactory { url -> url.openConnection() as HttpURLConnection },
) : TelegramTextTransport {
    override fun send(botToken: String, chatId: String, text: String): TelegramSendOutcome {
        if (!TelegramConfigValidator.isValidBotToken(botToken) || !TelegramConfigValidator.isValidChatId(chatId) || !isValidMessage(text)) {
            return TelegramSendOutcome.Rejected(400, null)
        }
        val connection = try {
            connections.open(URL("https://api.telegram.org/bot$botToken/sendMessage"))
        } catch (_: Exception) {
            return TelegramSendOutcome.DeliveryUnknown
        }
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(requestBody(chatId, text)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use(::readBounded) ?: ByteArray(0)
            parseOutcome(status, bytes)
        } catch (_: Exception) {
            TelegramSendOutcome.DeliveryUnknown
        } finally {
            connection.disconnect()
        }
    }

    private fun requestBody(chatId: String, text: String): ByteArray = Json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("chat_id", if (chatId.matches(Regex("-?[0-9]+"))) JsonPrimitive(chatId.toLong()) else JsonPrimitive(chatId))
            put("text", text)
        },
    ).toByteArray(Charsets.UTF_8)

    private fun parseOutcome(status: Int, bytes: ByteArray): TelegramSendOutcome {
        val root = runCatching { Json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject }.getOrNull()
        if (status == 429) {
            val retryAfter = (root?.get("parameters") as? JsonObject)?.get("retry_after")
                ?.let(::safePositiveLong)
            return TelegramSendOutcome.RateLimited(retryAfter)
        }
        if (status in 400..499) return TelegramSendOutcome.Rejected(status, root?.get("error_code")?.let(::safePositiveLong)?.takeIf { it <= 599 }?.toInt())
        if (status !in 200..299) return TelegramSendOutcome.DeliveryUnknown
        if (root == null) return TelegramSendOutcome.DeliveryUnknown
        val okValue = (root["ok"] as? JsonPrimitive)?.booleanOrNull
        if (okValue == false) return TelegramSendOutcome.Rejected(status, root["error_code"]?.let(::safePositiveLong)?.takeIf { it <= 599 }?.toInt())
        val messageId = (root["result"] as? JsonObject)?.get("message_id")?.let(::safePositiveLong)
        val ok = okValue == true
        return if (ok && messageId != null) TelegramSendOutcome.Confirmed(messageId) else TelegramSendOutcome.DeliveryUnknown
    }

    private fun safePositiveLong(value: JsonElement): Long? = runCatching {
        val primitive = value.jsonPrimitive
        require(!primitive.isString)
        primitive.long.also { require(it > 0L) }
    }.getOrNull()

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_RESPONSE_BYTES)
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun isValidMessage(text: String) = text.isNotBlank() && text.codePointCount(0, text.length) <= MAX_MESSAGE_CODE_POINTS

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 10_000
        const val READ_TIMEOUT_MILLIS = 20_000
        const val MAX_RESPONSE_BYTES = 64 * 1024
        const val MAX_MESSAGE_CODE_POINTS = 4_096
    }
}
