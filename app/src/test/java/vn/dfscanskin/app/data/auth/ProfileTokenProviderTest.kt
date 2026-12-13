package vn.dfscanskin.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.dfscanskin.app.data.storage.CredentialSet
import vn.dfscanskin.app.data.storage.ProfileRefreshLock
import vn.dfscanskin.app.data.storage.SecretStore
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class ProfileTokenProviderTest {
    private val profile = "profile-a"
    private val store = MemorySecretStore(credentials())
    private var network: (String, String, Map<String, String>, ByteArray?) -> HttpResult = { _, _, _, _ -> error("Unexpected network request") }
    private val provider = ProfileTokenProvider(store, UnlockedProfileRefreshLock(), HttpTransport { url, method, headers, body -> network(url, method, headers, body) },
        idTokenVerifier = IdTokenVerifier { _, _, _ -> VerifiedIdentity(OPENAI_ISSUER, "subject-a", null) }, clock = { 1_000L })

    @Test fun returnsValidTokenWithoutRefreshing() {
        assertEquals("access-old", provider.accessToken(profile))
    }

    @Test fun serialRefreshUsesIssuedClientAndCommitsRotatedTokenSet() {
        store.replace(profile, credentials().copy(expiresAtEpochSeconds = 1_050))
        network = { url, method, _, body ->
            assertEquals(OPENAI_TOKEN_ENDPOINT, url)
            assertEquals("POST", method)
            val fields = body!!.toString(StandardCharsets.UTF_8).split('&').associate {
                URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), StandardCharsets.UTF_8)
            }
            assertEquals("issued-client", fields["client_id"])
            assertEquals("refresh-old", fields["refresh_token"])
            assertEquals(OPENAI_RESOURCE, fields["resource"])
            assertTrue("scope" !in fields)
            HttpResult(200, """{"access_token":"access-new","refresh_token":"refresh-new","expires_in":3600,"scope":"openid profile chatgpt.tokens.use.direct"}""", null)
        }
        assertEquals("access-new", provider.accessToken(profile))
        assertEquals("refresh-new", store.read(profile)!!.refreshToken)
        assertEquals(4_600L, store.read(profile)!!.expiresAtEpochSeconds)
    }

    @Test fun networkFailureRetainsStoredCredentials() {
        store.replace(profile, credentials().copy(expiresAtEpochSeconds = 1_050))
        network = { _, _, _, _ -> throw IOException("offline") }
        assertThrows(IOException::class.java) { provider.accessToken(profile) }
        assertEquals("refresh-old", store.read(profile)!!.refreshToken)
    }

    @Test fun revokedRefreshRequiresReauthenticationWithoutDeletingProfile() {
        store.replace(profile, credentials().copy(expiresAtEpochSeconds = 1_050))
        network = { _, _, _, _ -> HttpResult(400, """{"error":"invalid_grant"}""", null) }
        assertThrows(ReauthenticationRequired::class.java) { provider.accessToken(profile) }
        assertEquals("refresh-old", store.read(profile)!!.refreshToken)
    }

    @Test fun expiredTokenWithoutRefreshRequiresSignInWithoutNetworkOrProfileDeletion() {
        store.replace(profile, credentials().copy(expiresAtEpochSeconds = 1_000, refreshToken = null))
        assertThrows(ReauthenticationRequired::class.java) { provider.accessToken(profile) }
        assertEquals(null, store.read(profile)!!.refreshToken)
    }

    @Test fun directScopeWithMissingAccessOrExpiryIsRejectedBeforeRefresh() {
        store.replace(profile, credentials().copy(expiresAtEpochSeconds = null, accessToken = null))
        assertThrows(InvalidPlanGrant::class.java) { provider.accessToken(profile) }
        assertEquals(null, store.read(profile)!!.accessToken)
    }

    private fun credentials() = CredentialSet(profile, "issued-client", OPENAI_ISSUER, "subject-a", setOf("openid", CHATGPT_DIRECT_SCOPE),
        3_000, "id-token", "access-old", "refresh-old", "urn:uuid:host")

    private class MemorySecretStore(initial: CredentialSet) : SecretStore {
        private var value: CredentialSet? = initial
        override fun replace(profileId: String, credentials: CredentialSet) { value = credentials }
        override fun read(profileId: String) = value?.takeIf { it.profileId == profileId }
        override fun delete(profileId: String) { value = null }
    }

    private class UnlockedProfileRefreshLock : ProfileRefreshLock {
        override fun <T> withProfileLock(profileId: String, action: () -> T): T = action()
    }
}
