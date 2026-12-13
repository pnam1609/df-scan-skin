package vn.dfscanskin.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.dfscanskin.app.data.storage.CredentialSet
import vn.dfscanskin.app.data.storage.SecretStore
import vn.dfscanskin.app.data.storage.SecureStorageUnavailable
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class ChatGptAuthRepositoryTest {
    private val callbackState = MutableCallbackState()
    private val store = MemorySecretStore()
    private val pendingStore = MemoryPendingRegistrationStore()
    private var exchangeCount = 0
    private var callback = OAuthCallback(null, null, null, null)
    private var tokenBody = """{"access_token":"access","id_token":"signed-id","refresh_token":"refresh","expires_in":3600,"scope":"openid profile email"}"""

    private fun repository(): ChatGptAuthRepository = ChatGptAuthRepository(
        store,
        StableHostIdStore { "urn:uuid:stable-host" },
        pendingStore,
        CallbackListenerFactory { object : CallbackListener {
            override val redirectUri = URI("http://127.0.0.1:1455/auth/callback")
            override fun awaitCallback(timeout: Long, unit: TimeUnit) = callback
            override fun close() = Unit
        } },
        SystemBrowser { uri ->
            val params = query(uri.rawQuery)
            callbackState.value = params.getValue("state")
            callback = OAuthCallback(callbackState.value, "one-use-code", "oaiapp-new", null)
        },
        HttpTransport { _, method, _, body ->
            exchangeCount++
            assertEquals("POST", method)
            val fields = body!!.toString(StandardCharsets.UTF_8).split('&').associate {
                URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), StandardCharsets.UTF_8)
            }
            assertEquals("oaiapp-new", fields["client_id"])
            assertEquals("authorization_code", fields["grant_type"])
            assertTrue("code_verifier" in fields)
            HttpResult(200, tokenBody, null)
        },
        IdTokenVerifier { token, clientId, nonce ->
            assertEquals("signed-id", token)
            assertEquals("oaiapp-new", clientId)
            assertTrue(nonce!!.isNotBlank())
            VerifiedIdentity(OPENAI_ISSUER, "subject", "email@example.test")
        },
    )

    @Test fun validatesAttemptAndPersistsIdentityWithoutClaimingPlanUse() {
        tokenBody = """{"id_token":"signed-id","access_token":null,"refresh_token":null,"expires_in":null,"scope":"openid profile email"}"""
        val result = repository().signIn()
        assertFalse(result.planUseEnabled)
        assertEquals("subject", result.identity.subject)
        val saved = store.read(result.profileId)!!
        assertEquals("oaiapp-new", saved.issuedClientId)
        assertEquals("urn:uuid:stable-host", saved.stableHostId)
        assertEquals(setOf("openid", "profile", "email"), saved.grantedScopes)
        assertEquals(null, saved.accessToken)
        assertEquals(null, saved.refreshToken)
        assertEquals(null, saved.expiresAtEpochSeconds)
        assertEquals(1, exchangeCount)
    }

    @Test fun unavailableSecureStorageStopsBeforeProfileReadOrOauthSideEffects() {
        val existing = CredentialSet("existing-profile", "issued-client", OPENAI_ISSUER, "subject", setOf("openid"), null, "synthetic-id", null, null, "host")
        var reads = 0
        var writes = 0
        val values = mutableMapOf(existing.profileId to existing)
        val trackedStore = object : SecretStore {
            override fun read(profileId: String): CredentialSet? { reads++; return values[profileId] }
            override fun replace(profileId: String, credentials: CredentialSet) { writes++; values[profileId] = credentials }
            override fun delete(profileId: String) { error("Preflight must not delete credentials") }
        }
        var pendingReads = 0
        val pending = object : PendingRegistrationStore {
            override fun get(): String? { pendingReads++; return "issued-pending-client" }
            override fun save(issuedClientId: String) { error("Preflight must not change pending registration") }
            override fun clear() { error("Preflight must not clear pending registration") }
        }
        var preflightCalls = 0
        val failure = SecureStorageUnavailable(IllegalStateException("synthetic-key-unavailable"))
        val repo = ChatGptAuthRepository(
            secretStore = trackedStore,
            hostIdStore = StableHostIdStore { error("Preflight must precede host ID creation") },
            pendingRegistrationStore = pending,
            listenerFactory = CallbackListenerFactory { error("Preflight must precede listener startup") },
            browser = SystemBrowser { error("Preflight must precede browser launch") },
            transport = HttpTransport { _, _, _, _ -> error("Preflight must precede network requests") },
            tokenVerifier = IdTokenVerifier { _, _, _ -> error("Preflight must precede token verification") },
            prepareSecureStorage = { preflightCalls++; throw failure },
        )

        assertTrue(assertThrows(SecureStorageUnavailable::class.java) { repo.signIn(selectedProfileId = existing.profileId) } === failure)
        assertEquals(1, preflightCalls)
        assertEquals(0, reads)
        assertEquals(0, writes)
        assertEquals(0, pendingReads)
        assertEquals(existing, values[existing.profileId])
        assertEquals(1, values.size)
    }

    @Test fun directScopeWithoutUsableCredentialsPreservesExistingProfile() {
        tokenBody = """{"id_token":"signed-id","scope":"openid profile email"}"""
        val existing = repository().signIn()
        val original = store.read(existing.profileId)
        assertEquals(1, store.profileCount())

        tokenBody = """{"id_token":"signed-id","scope":"openid profile chatgpt.tokens.use.direct"}"""
        assertThrows(InvalidPlanGrant::class.java) { repository().signIn(selectedProfileId = existing.profileId) }
        assertEquals(original, store.read(existing.profileId))
        assertEquals(1, store.profileCount())
        assertFalse(pendingStore.hasPending())
    }

    @Test fun directScopeWithoutUsableCredentialsDoesNotCreateNewProfile() {
        tokenBody = """{"id_token":"signed-id","scope":"openid profile chatgpt.tokens.use.direct"}"""
        assertThrows(InvalidPlanGrant::class.java) { repository().signIn() }
        assertEquals(0, store.profileCount())
        assertTrue(pendingStore.hasPending())
    }

    @Test fun rejectsWrongJsonTypesForTokenFields() {
        val malformedResponses = listOf(
            """{"access_token":false,"id_token":"signed-id","scope":"openid"}""",
            """{"id_token":3000,"scope":"openid"}""",
            """{"id_token":"signed-id","scope":true}""",
            """{"id_token":"signed-id","refresh_token":42,"scope":"openid"}""",
            """{"id_token":"signed-id","scope":"openid","expires_in":"3600"}""",
        )
        malformedResponses.forEach { response ->
            tokenBody = response
            assertThrows(OAuthProtocolException::class.java) { repository().signIn() }
        }
        assertEquals(0, store.profileCount())
    }

    @Test fun refusesAStateMismatchBeforeTokenExchange() {
        val browser = SystemBrowser { uri ->
            val params = query(uri.rawQuery)
            callback = OAuthCallback("wrong-state", "one-use-code", "oaiapp-new", null)
            callbackState.value = params.getValue("state")
        }
        val repo = repositoryWithBrowser(browser)
        assertThrows(AuthorizationFailure.StateMismatch::class.java) { repo.signIn() }
        assertEquals(0, exchangeCount)
    }

    @Test fun retriesAnExpiredRegistrationCodeWithItsIssuedClientId() {
        val requestedClients = mutableListOf<String?>()
        var firstExchange = true
        val repo = ChatGptAuthRepository(
            store,
            StableHostIdStore { "urn:uuid:stable-host" },
            pendingStore,
            CallbackListenerFactory { object : CallbackListener {
                override val redirectUri = URI("http://127.0.0.1:1455/auth/callback")
                override fun awaitCallback(timeout: Long, unit: TimeUnit) = callback
                override fun close() = Unit
            } },
            SystemBrowser { uri ->
                val params = query(uri.rawQuery)
                requestedClients += params["client_id"]
                callback = OAuthCallback(params.getValue("state"), "one-use-code", "oaiapp-issued", null)
            },
            HttpTransport { _, _, _, _ ->
                if (firstExchange) {
                    firstExchange = false
                    HttpResult(400, """{"error":"invalid_grant"}""", null)
                } else HttpResult(200, """{"access_token":"access","id_token":"id","refresh_token":"refresh","expires_in":3600,"scope":"openid profile"}""", null)
            },
            IdTokenVerifier { _, _, _ -> VerifiedIdentity(OPENAI_ISSUER, "subject", null) },
        )

        assertThrows(OAuthProtocolException::class.java) { repo.signIn() }
        assertTrue(repo.hasPendingRegistration())
        val result = repo.signIn(resumePendingRegistration = true)
        assertTrue(result.profileId.isNotBlank())
        assertEquals(listOf("dynamic_agent_client", "oaiapp-issued"), requestedClients)
        assertFalse(repo.hasPendingRegistration())
    }

    private fun repositoryWithBrowser(browser: SystemBrowser) = ChatGptAuthRepository(
        store, StableHostIdStore { "urn:uuid:stable-host" }, pendingStore,
        CallbackListenerFactory { object : CallbackListener {
            override val redirectUri = URI("http://127.0.0.1:1455/auth/callback")
            override fun awaitCallback(timeout: Long, unit: TimeUnit) = callback
            override fun close() = Unit
        } }, browser, HttpTransport { _, _, _, _ -> error("State mismatch must stop before exchange") },
        IdTokenVerifier { _, _, _ -> error("State mismatch must stop before validation") },
    )

    private fun query(raw: String) = raw.split('&').associate {
        URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), StandardCharsets.UTF_8)
    }

    private class MutableCallbackState { var value: String = "" }
    private class MemoryPendingRegistrationStore : PendingRegistrationStore {
        private var value: String? = null
        override fun get() = value
        override fun save(issuedClientId: String) { value = issuedClientId }
        override fun clear() { value = null }
        fun hasPending() = value != null
    }
    private class MemorySecretStore : SecretStore {
        private val values = mutableMapOf<String, CredentialSet>()
        override fun replace(profileId: String, credentials: CredentialSet) { values[profileId] = credentials }
        override fun read(profileId: String) = values[profileId]
        override fun delete(profileId: String) { values.remove(profileId) }
        fun onlyProfile() = values.values.single()
        fun profileCount() = values.size
    }
}
