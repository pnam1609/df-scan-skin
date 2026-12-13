package vn.dfscanskin.app.platform.auth

import vn.dfscanskin.app.data.auth.AuthorizationFailure
import vn.dfscanskin.app.data.auth.AuthorizationCallbackTimeout
import vn.dfscanskin.app.data.auth.CallbackListener
import vn.dfscanskin.app.data.auth.CallbackListenerFactory
import vn.dfscanskin.app.data.auth.OAuthCallback
import vn.dfscanskin.app.data.auth.OAuthCallbackParser
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit

/** One-request 127.0.0.1 listener; callback query data is never included in an error or log. */
class LoopbackCallbackListenerFactory : CallbackListenerFactory {
    override fun start(): CallbackListener = LoopbackCallbackListener()
}

private class LoopbackCallbackListener : CallbackListener {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    override val redirectUri = URI("http", null, "127.0.0.1", server.localPort, "/auth/callback", null, null)

    override fun awaitCallback(timeout: Long, unit: TimeUnit): OAuthCallback {
        val deadline = System.nanoTime() + unit.toNanos(timeout)
        callbackLoop@ while (true) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw AuthorizationCallbackTimeout()
            server.soTimeout = (remaining / 1_000_000).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
            val client = try { server.accept() } catch (_: SocketTimeoutException) { throw AuthorizationCallbackTimeout() }
            client.use {
                client.soTimeout = 3_000
                val requestLine = try { readAsciiLine(client, MAX_LINE_BYTES)?.text } catch (_: SocketTimeoutException) { continue@callbackLoop }
                val request = requestLine?.split(' ')
                val target = request?.getOrNull(1)
                if (request == null || request.size != 3 || request[0] != "GET" || !isCallbackTarget(target)) {
                    respond(client, 404, "This callback is not available.")
                    continue
                }
                var headerBytes = requestLine.toByteArray(Charsets.US_ASCII).size
                var validHeaders = false
                while (headerBytes <= MAX_HEADER_BYTES) {
                    val headerLine = try { readAsciiLine(client, MAX_LINE_BYTES) } catch (_: SocketTimeoutException) { continue@callbackLoop } ?: break
                    headerBytes += headerLine.bytesRead
                    if (headerLine.text.isEmpty()) {
                        validHeaders = true
                        break
                    }
                }
                if (!validHeaders) {
                    respond(client, 400, "Sign-in response was invalid.")
                    continue
                }
                return try {
                    OAuthCallbackParser.parse(target!!, redirectUri).also {
                        respond(client, 200, "Sign-in response received. You may return to DFScanSkin.")
                    }
                } catch (_: AuthorizationFailure) {
                    respond(client, 400, "Sign-in response was invalid.")
                    throw AuthorizationFailure.InvalidCallback
                }
            }
        }
    }

    private fun isCallbackTarget(target: String?): Boolean = runCatching {
        if (target == null) return@runCatching false
        val uri = URI.create(target)
        !uri.isAbsolute && uri.rawAuthority == null && uri.rawUserInfo == null && uri.rawFragment == null &&
            uri.rawPath == redirectUri.path && uri.rawQuery != null
    }.getOrDefault(false)

    private fun readAsciiLine(socket: Socket, maxBytes: Int): ReadLine? {
        val output = ByteArrayOutputStream()
        val input = socket.getInputStream()
        var bytes = 0
        while (bytes <= maxBytes) {
            val next = input.read()
            if (next < 0) return null
            bytes++
            if (next == '\n'.code) {
                val line = output.toByteArray().toString(Charsets.US_ASCII).removeSuffix("\r")
                return ReadLine(line, bytes)
            }
            output.write(next)
        }
        return null
    }

    private fun respond(socket: Socket, status: Int, message: String) {
        val payload = "<!doctype html><meta charset=utf-8><title>DFScanSkin</title><p>$message</p>".toByteArray(Charsets.UTF_8)
        val reason = when (status) { 200 -> "OK"; 404 -> "Not Found"; else -> "Bad Request" }
        val output = socket.getOutputStream()
        output.write("HTTP/1.1 $status $reason\r\n".toByteArray(Charsets.US_ASCII))
        output.write("Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: ${payload.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
        output.write(payload)
        output.flush()
    }

    override fun close() = server.close()

    private data class ReadLine(val text: String, val bytesRead: Int)

    private companion object {
        const val MAX_LINE_BYTES = 8_192
        const val MAX_HEADER_BYTES = 16_384
    }
}
