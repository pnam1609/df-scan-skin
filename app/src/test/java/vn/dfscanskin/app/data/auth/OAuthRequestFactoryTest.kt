package vn.dfscanskin.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

class OAuthRequestFactoryTest {
    private val factory = OAuthRequestFactory(bytesPerValue = 32)
    private val redirect = URI("http://127.0.0.1:1455/auth/callback")

    @Test fun createsFreshAttemptAndCorrectRegistrationRequest() {
        val first = factory.createAttempt(redirect, null, "urn:uuid:host")
        val second = factory.createAttempt(redirect, null, "urn:uuid:host")
        assertNotEquals(first.state, second.state)
        assertNotEquals(first.nonce, second.nonce)
        assertNotEquals(first.codeVerifier, second.codeVerifier)
        val parameters = query(factory.authorizationUri(first, "urn:uuid:host", "DFScanSkin").rawQuery)
        assertEquals("dynamic_agent_client", parameters["client_id"])
        assertEquals("DFScanSkin", parameters["agent_name_hint"])
        assertEquals("urn:uuid:host", parameters["ext_agent_host_id"])
        assertEquals("S256", parameters["code_challenge_method"])
        assertEquals(
            Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(first.codeVerifier.toByteArray(StandardCharsets.US_ASCII))),
            parameters["code_challenge"],
        )
        assertTrue(parameters.getValue("scope").contains(CHATGPT_DIRECT_SCOPE))
    }

    @Test fun returningRegistrationUsesIssuedIdAndNeverDynamicRegistrationHints() {
        val attempt = factory.createAttempt(redirect, "oaiapp_issued", "urn:uuid:host", "retained-id-token")
        val parameters = query(factory.authorizationUri(attempt, "urn:uuid:host", "DFScanSkin").rawQuery)
        assertEquals("oaiapp_issued", parameters["client_id"])
        assertEquals("retained-id-token", parameters["id_token_hint"])
        assertTrue("agent_name_hint" !in parameters)
    }

    @Test fun encodesUtf8ValuesUsingTheAndroidCompatibleOverload() {
        val attempt = factory.createAttempt(redirect, "oaiapp_issued", "urn:uuid:host", loginHint = "người-dùng@example.com")
        val parameters = query(factory.authorizationUri(attempt, "urn:uuid:host", "DFScanSkin").rawQuery)
        assertEquals("người-dùng@example.com", parameters["login_hint"])
        val registration = factory.createAttempt(redirect, null, "urn:uuid:host")
        val registrationParameters = query(factory.authorizationUri(registration, "urn:uuid:host", "ĐFScanSkin").rawQuery)
        assertEquals("ĐFScanSkin", registrationParameters["agent_name_hint"])
    }

    @Test fun callbackParserRejectsDuplicateStateAndReadsEncodedValues() {
        val callback = OAuthCallbackParser.parse("/auth/callback?state=s&code=a%2Bb&client_id=issued", redirect)
        assertEquals("a+b", callback.code)
        assertTrue(runCatching { OAuthCallbackParser.parse("/auth/callback?state=a&state=b&code=x", redirect) }.isFailure)
    }

    private fun query(rawQuery: String) = rawQuery.split('&').associate {
        URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), StandardCharsets.UTF_8)
    }
}
