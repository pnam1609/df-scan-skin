package vn.dfscanskin.app.platform.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import vn.dfscanskin.app.data.auth.OAuthCallback
import vn.dfscanskin.app.data.auth.AuthorizationCallbackTimeout
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LoopbackCallbackListenerTest {
    @Test fun loopbackAcceptsOnlyCallbackPathAndKeepsSocketOpenForReply() {
        val listener = LoopbackCallbackListenerFactory().start()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val callbackFuture = executor.submit<OAuthCallback> { listener.awaitCallback(5, TimeUnit.SECONDS) }
            val invalid = send(listener.redirectUri.port, "//other/auth/callback?state=bad&code=bad")
            assertEquals("HTTP/1.1 404 Not Found", invalid.lineSequence().first())

            val success = send(listener.redirectUri.port, "/auth/callback?state=expected&code=authorization-code")
            assertEquals("HTTP/1.1 200 OK", success.lineSequence().first())
            val callback = callbackFuture.get(5, TimeUnit.SECONDS)
            assertEquals("expected", callback.state)
            assertEquals("authorization-code", callback.code)
        } finally {
            listener.close()
            executor.shutdownNow()
        }
    }

    @Test fun loopbackCallbackTimesOutWhenNoBrowserReturnArrives() {
        val listener = LoopbackCallbackListenerFactory().start()
        try {
            assertThrows(AuthorizationCallbackTimeout::class.java) { listener.awaitCallback(1, TimeUnit.MILLISECONDS) }
        } finally {
            listener.close()
        }
    }

    @Test fun stalledBrowserPreconnectionDoesNotAbortTheAuthorizationWait() {
        assertStalledClientDiscarded("")
    }

    @Test fun stalledRequestHeadersDoNotAbortTheAuthorizationWait() {
        assertStalledClientDiscarded("GET /auth/callback?state=expected&code=synthetic HTTP/1.1\r\nHost:")
    }

    private fun assertStalledClientDiscarded(partialRequest: String) {
        val listener = LoopbackCallbackListenerFactory().start()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val callbackFuture = executor.submit<OAuthCallback> { listener.awaitCallback(10, TimeUnit.SECONDS) }
            Socket("127.0.0.1", listener.redirectUri.port).use { stalled ->
                stalled.soTimeout = 5_000
                stalled.getOutputStream().write(partialRequest.toByteArray(Charsets.US_ASCII))
                stalled.getOutputStream().flush()
                assertEquals(-1, stalled.getInputStream().read())
            }
            val success = send(listener.redirectUri.port, "/auth/callback?state=expected&code=synthetic")
            assertEquals("HTTP/1.1 200 OK", success.lineSequence().first())
            assertEquals("synthetic", callbackFuture.get(5, TimeUnit.SECONDS).code)
        } finally {
            listener.close()
            executor.shutdownNow()
        }
    }

    private fun send(port: Int, target: String): String = Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 2_000
        socket.getOutputStream().write("GET $target HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n".toByteArray(Charsets.US_ASCII))
        socket.getOutputStream().flush()
        socket.getInputStream().bufferedReader(Charsets.US_ASCII).readText()
    }
}
