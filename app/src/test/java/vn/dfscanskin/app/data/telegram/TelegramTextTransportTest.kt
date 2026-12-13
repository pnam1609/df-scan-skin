package vn.dfscanskin.app.data.telegram

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class TelegramTextTransportTest {
    @Test
    fun confirmedJsonResponseRequiresMessageIdAndRequestOmitsParseMode() {
        val token = validToken()
        val body = """{"ok":true,"result":{"message_id":34}}"""
        val connection = FakeConnection(URL("https://api.telegram.org/bot$token/sendMessage"), 200, body.toByteArray())
        var requestUrl: String? = null
        val transport = TelegramBotApiTextTransport(TelegramHttpConnectionFactory {
            requestUrl = it.toString()
            connection
        })

        val result = transport.send(token, "-1001234567890", "Detected: M7 Superior | C 2400")

        assertEquals(TelegramSendOutcome.Confirmed(34), result)
        assertTrue(requestUrl!!.endsWith("/bot$token/sendMessage"))
        val request = Json.parseToJsonElement(connection.requestBytes.toString(Charsets.UTF_8)).jsonObject
        assertEquals("Detected: M7 Superior | C 2400", request.getValue("text").jsonPrimitive.content)
        assertEquals("-1001234567890", request.getValue("chat_id").jsonPrimitive.content)
        assertFalse(request.containsKey("parse_mode"))
    }

    @Test
    fun rateLimitPreservesRetryAfter() {
        val connection = FakeConnection(
            URL("https://api.telegram.org/bot${validToken()}/sendMessage"), 429,
            """{"ok":false,"parameters":{"retry_after":30}}""".toByteArray(),
        )

        val result = transport(connection).send(validToken(), "123456", "test")

        assertEquals(TelegramSendOutcome.RateLimited(30), result)
    }

    @Test
    fun retryAfterAboveIntMaxIsPreservedExactly() {
        val connection = FakeConnection(
            URL("https://api.telegram.org/bot${validToken()}/sendMessage"), 429,
            """{"ok":false,"parameters":{"retry_after":2147483648}}""".toByteArray(),
        )

        val result = transport(connection).send(validToken(), "123456", "test")

        assertEquals(TelegramSendOutcome.RateLimited(2_147_483_648L), result)
    }

    @Test
    fun definiteClientRejectionUsesOnlyNumericErrorCode() {
        val connection = FakeConnection(
            URL("https://api.telegram.org/bot${validToken()}/sendMessage"), 400,
            """{"ok":false,"error_code":400,"description":"private response body"}""".toByteArray(),
        )

        val result = transport(connection).send(validToken(), "123456", "test")

        assertEquals(TelegramSendOutcome.Rejected(400, 400), result)
    }

    @Test
    fun serverFailureAndMalformedSuccessRemainDeliveryUnknown() {
        val serverFailure = FakeConnection(URL("https://api.telegram.org/bot${validToken()}/sendMessage"), 500, ByteArray(0))
        val malformedSuccess = FakeConnection(URL("https://api.telegram.org/bot${validToken()}/sendMessage"), 200, "not-json".toByteArray())

        assertEquals(TelegramSendOutcome.DeliveryUnknown, transport(serverFailure).send(validToken(), "123456", "test"))
        assertEquals(TelegramSendOutcome.DeliveryUnknown, transport(malformedSuccess).send(validToken(), "123456", "test"))
    }

    @Test
    fun transportIoFailureDoesNotExposeExceptionTextOrClaimNoDelivery() {
        val connection = FakeConnection(URL("https://api.telegram.org/bot${validToken()}/sendMessage"), 200, ByteArray(0), failOnResponse = true)

        assertEquals(TelegramSendOutcome.DeliveryUnknown, transport(connection).send(validToken(), "123456", "test"))
    }

    @Test
    fun invalidTokenChatOrTextNeverOpensAConnection() {
        var connections = 0
        val transport = TelegramBotApiTextTransport(TelegramHttpConnectionFactory {
            connections++
            FakeConnection(it, 200, """{"ok":true,"result":{"message_id":1}}""".toByteArray())
        })

        assertTrue(transport.send("invalid", "123456", "test") is TelegramSendOutcome.Rejected)
        assertTrue(transport.send(validToken(), "bad chat", "test") is TelegramSendOutcome.Rejected)
        assertTrue(transport.send(validToken(), "123456", "x".repeat(4_097)) is TelegramSendOutcome.Rejected)
        assertEquals(0, connections)
    }

    private fun transport(connection: FakeConnection) = TelegramBotApiTextTransport(TelegramHttpConnectionFactory { connection })

    private fun validToken() = "123456789:abcdefghijklmnopqrstuvwxyz_ABC-123"

    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val response: ByteArray,
        private val failOnResponse: Boolean = false,
    ) : HttpURLConnection(url) {
        private val request = ByteArrayOutputStream()
        val requestBytes get() = request.toByteArray()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream() = request
        override fun getResponseCode(): Int {
            if (failOnResponse) throw IOException("contains private URL ${url}")
            return status
        }
        override fun getInputStream() = ByteArrayInputStream(response)
        override fun getErrorStream() = ByteArrayInputStream(response)
    }
}
