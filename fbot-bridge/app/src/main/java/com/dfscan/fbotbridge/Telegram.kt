package com.dfscan.fbotbridge

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Telegram client that does not resend a request whose delivery is uncertain. */
object Telegram {
    private const val PREFS = "fbot_accounts"
    private const val API = "https://api.telegram.org/bot"

    enum class Outcome { SENT, FAILED, UNCERTAIN }

    data class SendResult(
        val outcome: Outcome,
        val messageId: Long? = null,
        val attempts: Int = 0,
        val reason: String? = null,
        val retryAfterSeconds: Long? = null
    )

    private data class AttemptResult(
        val result: SendResult,
        val stage: String,
        val httpCode: Int? = null,
        val retryAfterSeconds: Long? = null,
        val safeToRetry: Boolean = false
    )

    fun token(ctx: Context): String =
        (ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tg_token", "") ?: "")
            .removePrefix("bot").trim()

    fun chat(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tg_chat", "") ?: ""

    /** Optional Telegram Forum Topic ID (0 = normal chat/group without topic). */
    fun threadId(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("tg_thread", 0L).coerceAtLeast(0L)

    fun setCredentials(ctx: Context, token: String, chat: String, messageThreadId: Long = 0L) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("tg_token", token.removePrefix("bot").trim())
            .putString("tg_chat", chat.trim())
            .putLong("tg_thread", messageThreadId.coerceAtLeast(0L))
            .commit()
    }

    fun maskedChat(ctx: Context): String {
        val c = chat(ctx).trim()
        return if (c.length > 5) "···${c.takeLast(4)}" else c
    }

    fun configured(ctx: Context): Boolean = token(ctx).isNotBlank() && chat(ctx).isNotBlank()

    /** Persist metadata only: URLs, tokens, captions and response bodies never enter this log. */
    @Synchronized
    private fun deliveryLog(ctx: Context, endpoint: String, attempt: Int, stage: String,
        outcome: String, httpCode: Int? = null, messageId: Long? = null, reason: String? = null,
        elapsedMs: Long? = null, requestBytes: Int? = null) {
        try {
            val now = System.currentTimeMillis()
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
            val directory = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "telegram_delivery")
            check(directory.isDirectory || directory.mkdirs())
            val event = JSONObject().put("at", now)
                .put("localTime", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date(now)))
                .put("endpoint", endpoint).put("attempt", attempt).put("stage", stage).put("outcome", outcome)
                .put("httpCode", httpCode ?: JSONObject.NULL).put("messageId", messageId ?: JSONObject.NULL)
                .put("reason", reason ?: JSONObject.NULL)
                .put("elapsedMs", elapsedMs ?: JSONObject.NULL).put("requestBytes", requestBytes ?: JSONObject.NULL)
            File(directory, "$day.jsonl").appendText(event.toString() + "\n", Charsets.UTF_8)
        } catch (e: Exception) {
            android.util.Log.w("FBOT", "telegram delivery log unavailable: ${e.javaClass.simpleName}")
        }
    }

    private fun post(urlStr: String, body: ByteArray, contentType: String): AttemptResult {
        var connection: HttpURLConnection? = null
        var bodyStarted = false
        var stage = "CONNECT"
        var httpCode: Int? = null
        try {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            connection = conn
            conn.requestMethod = "POST"
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.setRequestProperty("Content-Type", contentType)
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use {
                stage = "BODY_WRITE"
                // Even a failed write can have delivered the full body to the peer.
                bodyStarted = true
                it.write(body)
            }
            stage = "RESPONSE_HEADERS"
            val code = conn.responseCode
            httpCode = code
            stage = "RESPONSE_BODY"
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val response = try { JSONObject(text) } catch (e: Exception) { null }
            if (code in 200..299 && response?.optBoolean("ok", false) == true) {
                val messageId = response.optJSONObject("result")?.optLong("message_id", 0L)?.takeIf { it > 0L }
                return AttemptResult(SendResult(Outcome.SENT, messageId), "RESPONSE_PARSED", code)
            }
            if (urlStr.endsWith("/editMessageMedia") && code == 400 && response?.optString("description", "")?.lowercase(Locale.ROOT)
                    ?.contains("message is not modified") == true) {
                return AttemptResult(SendResult(Outcome.SENT, reason = "message_not_modified"), "RESPONSE_PARSED", code)
            }
            if (code == 429 && response?.optBoolean("ok", true) == false && response.optInt("error_code", 0) == 429) {
                val retryAfter = response.optJSONObject("parameters")?.optLong("retry_after", 5L) ?: 5L
                return AttemptResult(SendResult(Outcome.FAILED, reason = "rate_limited"), "RESPONSE_PARSED", code,
                    retryAfterSeconds = retryAfter.coerceAtLeast(0L) + 1L, safeToRetry = true)
            }
            if (code in 400..499 && response?.optBoolean("ok", true) == false) {
                return AttemptResult(SendResult(Outcome.FAILED, reason = "telegram_rejected"), "RESPONSE_PARSED", code)
            }
            // A missing/invalid reply or a server/proxy error does not prove that Telegram rejected the message.
            return AttemptResult(SendResult(Outcome.UNCERTAIN, reason = "unconfirmed_response"), stage, code)
        } catch (e: Exception) {
            val result = SendResult(if (bodyStarted) Outcome.UNCERTAIN else Outcome.FAILED,
                reason = "${e.javaClass.simpleName}:$stage")
            return AttemptResult(result, stage, httpCode, safeToRetry = !bodyStarted)
        } finally {
            connection?.disconnect()
        }
    }

    /** Retry only a proven rejection (429) or a failure before attempting to write the request body. */
    private fun postWithRetry(ctx: Context, url: String, endpoint: String, body: ByteArray, contentType: String, maxAttempts: Int = 4): SendResult {
        var last = SendResult(Outcome.FAILED, reason = "not_attempted")
        val limit = maxAttempts.coerceIn(1, 4)
        for (attempt in 1..limit) {
            deliveryLog(ctx, endpoint, attempt, "CONNECT", "STARTED")
            val started = System.nanoTime()
            val response = post(url, body, contentType)
            last = response.result.copy(attempts = attempt, retryAfterSeconds = response.retryAfterSeconds)
            deliveryLog(ctx, endpoint, attempt, response.stage, last.outcome.name, response.httpCode, last.messageId,
                last.reason, (System.nanoTime() - started) / 1_000_000L, body.size)
            // Long flood waits belong to the durable queue, not a sleeping game/worker thread.
            if (!response.safeToRetry || attempt == limit || (response.retryAfterSeconds ?: 0L) > 5L) return last
            try {
                Thread.sleep(response.retryAfterSeconds?.times(1000L) ?: 2000L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return last
            }
        }
        return last
    }

    fun sendMessage(ctx: Context, text: String): Boolean =
        sendTextDetailed(ctx, text).outcome == Outcome.SENT

    /** Send the small notification first; maxAttempts=1 leaves retries to the durable worker. */
    fun sendTextDetailed(ctx: Context, text: String, maxAttempts: Int = 4): SendResult {
        val t = token(ctx); val c = chat(ctx); val thread = threadId(ctx)
        if (t.isBlank() || c.isBlank() || text.isBlank()) return SendResult(Outcome.FAILED, reason = "invalid_configuration")
        val threadParam = if (thread > 0L) "&message_thread_id=$thread" else ""
        val body = ("chat_id=" + java.net.URLEncoder.encode(c, "UTF-8") +
            threadParam +
            "&disable_web_page_preview=true&text=" + java.net.URLEncoder.encode(text, "UTF-8"))
            .toByteArray(Charsets.UTF_8)
        val result = postWithRetry(ctx, "$API$t/sendMessage", "sendMessage", body, "application/x-www-form-urlencoded", maxAttempts)
        return if (result.outcome == Outcome.SENT && result.messageId == null)
            result.copy(outcome = Outcome.UNCERTAIN, reason = "missing_message_id") else result
    }

    /** Attach media to the confirmed notification; retries edit the same message instead of posting again. */
    fun editPhotoDetailed(ctx: Context, messageId: Long, png: ByteArray, caption: String): SendResult {
        val t = token(ctx); val c = chat(ctx)
        if (t.isBlank() || c.isBlank() || png.isEmpty() || messageId <= 0L)
            return SendResult(Outcome.FAILED, reason = "invalid_configuration")
        val boundary = "----dsh" + System.nanoTime()
        val out = ByteArrayOutputStream()
        fun part(value: String) { out.write(value.toByteArray(Charsets.UTF_8)) }
        fun field(name: String, value: String) {
            part("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
        }
        field("chat_id", c)
        field("message_id", messageId.toString())
        field("media", JSONObject().put("type", "photo").put("media", "attach://photo").put("caption", caption).toString())
        part("--$boundary\r\nContent-Disposition: form-data; name=\"photo\"; filename=\"skin.png\"\r\n")
        part("Content-Type: image/png\r\n\r\n")
        out.write(png)
        part("\r\n--$boundary--\r\n")
        val started = System.nanoTime()
        deliveryLog(ctx, "editMessageMedia", 1, "CONNECT", "STARTED", messageId = messageId)
        // One attempt per queue visit keeps a slow photo from delaying every remaining skin.
        val attempt = post("$API$t/editMessageMedia", out.toByteArray(), "multipart/form-data; boundary=$boundary")
        val result = attempt.result.copy(messageId = messageId, attempts = 1, retryAfterSeconds = attempt.retryAfterSeconds)
        deliveryLog(ctx, "editMessageMedia", 1, attempt.stage, result.outcome.name, attempt.httpCode,
            messageId, result.reason, (System.nanoTime() - started) / 1_000_000L, out.size())
        return result
    }

    /** A Boolean result is retained for existing non-alert callers. */
    fun sendPhoto(ctx: Context, png: ByteArray, caption: String): Boolean =
        sendPhotoDetailed(ctx, png, caption).outcome == Outcome.SENT

    /** Return uncertainty separately so alert callers can retain their durable delivery reservation. */
    fun sendPhotoDetailed(ctx: Context, png: ByteArray, caption: String): SendResult {
        val t = token(ctx); val c = chat(ctx); val thread = threadId(ctx)
        if (t.isBlank() || c.isBlank() || png.isEmpty()) return SendResult(Outcome.FAILED, reason = "invalid_configuration")
        val boundary = "----dsh" + System.currentTimeMillis()
        val out = ByteArrayOutputStream()
        fun part(s: String) = out.write(s.toByteArray(Charsets.UTF_8))
        part("--$boundary\r\n")
        part("Content-Disposition: form-data; name=\"chat_id\"\r\n\r\n$c\r\n")
        if (thread > 0L) {
            part("--$boundary\r\n")
            part("Content-Disposition: form-data; name=\"message_thread_id\"\r\n\r\n$thread\r\n")
        }
        part("--$boundary\r\n")
        part("Content-Disposition: form-data; name=\"caption\"\r\n\r\n$caption\r\n")
        part("--$boundary\r\n")
        part("Content-Disposition: form-data; name=\"photo\"; filename=\"skin.png\"\r\n")
        part("Content-Type: image/png\r\n\r\n")
        out.write(png)
        part("\r\n--$boundary--\r\n")
        return postWithRetry(ctx, "$API$t/sendPhoto", "sendPhoto", out.toByteArray(), "multipart/form-data; boundary=$boundary")
    }
}
