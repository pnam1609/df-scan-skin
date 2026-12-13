package vn.dfscanskin.app.data.auth

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

data class HttpResult(val status: Int, val body: String, val requestId: String?)

fun interface HttpTransport {
    fun execute(url: String, method: String, headers: Map<String, String>, body: ByteArray?): HttpResult
}

fun HttpTransport.execute(url: String, method: String, headers: Map<String, String>): HttpResult = execute(url, method, headers, null)

class UrlConnectionTransport : HttpTransport {
    override fun execute(url: String, method: String, headers: Map<String, String>, body: ByteArray?): HttpResult {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            headers.forEach(connection::setRequestProperty)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            HttpResult(status, stream?.use(::readBody).orEmpty(), connection.getHeaderField("openai-request-id") ?: connection.getHeaderField("x-request-id"))
        } catch (_: IOException) {
            throw OAuthProtocolException("OpenAI network request failed")
        } finally {
            connection.disconnect()
        }
    }

    private fun readBody(stream: InputStream): String {
        val body = ByteArrayOutputStream()
        val buffer = ByteArray(4_096)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            if (body.size() + count > MAX_RESPONSE_BYTES) throw OAuthProtocolException("OpenAI response exceeded the size limit")
            body.write(buffer, 0, count)
        }
        return body.toString(StandardCharsets.UTF_8.name())
    }

    private companion object { const val MAX_RESPONSE_BYTES = 1_048_576 }
}

internal fun formBody(fields: Map<String, String>): ByteArray = fields.entries.joinToString("&") { (key, value) ->
    "${URLEncoder.encode(key, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(value, StandardCharsets.UTF_8.name())}"
}.toByteArray(StandardCharsets.UTF_8)

internal fun parseJsonObject(body: String, errorMessage: String): JsonObject = try {
    Json.parseToJsonElement(body).jsonObject
} catch (_: Exception) {
    throw OAuthProtocolException(errorMessage)
}

internal fun checkedResponse(result: HttpResult, expectedStatus: Int = 200): String {
    if (result.status != expectedStatus) {
        val code = runCatching {
            val error = kotlinx.serialization.json.Json.parseToJsonElement(result.body)
                .let { it as? kotlinx.serialization.json.JsonObject }?.get("error")
            when (error) {
                is kotlinx.serialization.json.JsonObject -> error["code"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                is kotlinx.serialization.json.JsonPrimitive -> error.content
                else -> null
            }?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,80}")) }
        }.getOrNull()
        throw OAuthProtocolException("OpenAI authentication request failed (HTTP ${result.status})", code)
    }
    return result.body
}
