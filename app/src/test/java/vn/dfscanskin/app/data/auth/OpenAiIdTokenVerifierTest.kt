package vn.dfscanskin.app.data.auth

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.util.Date

class OpenAiIdTokenVerifierTest {
    private val key: RSAKey = RSAKeyGenerator(2048).keyID("test-key").generate()
    private val verifier = OpenAiIdTokenVerifier(testOrPinnedKeySource = ImmutableJWKSet<SecurityContext>(JWKSet(key.toPublicJWK())))

    @Test fun validatesSignedIdentityClaims() {
        val token = signedToken(OPENAI_ISSUER, listOf("issued-client"), "expected-nonce", Instant.now().plusSeconds(60))
        val identity = verifier.verify(token, "issued-client", "expected-nonce")
        assertEquals(OPENAI_ISSUER, identity.issuer)
        assertEquals("subject-1", identity.subject)
        assertEquals("person@example.test", identity.email)
    }

    @Test fun acceptsMultipleAudiencesOnlyWithMatchingAuthorizedParty() {
        val token = signedToken(OPENAI_ISSUER, listOf("issued-client", "another-audience"), "expected-nonce", Instant.now().plusSeconds(60), "issued-client")
        assertEquals("subject-1", verifier.verify(token, "issued-client", "expected-nonce").subject)
        val wrongAzp = signedToken(OPENAI_ISSUER, listOf("issued-client", "another-audience"), "expected-nonce", Instant.now().plusSeconds(60), "another-audience")
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(wrongAzp, "issued-client", "expected-nonce") }
    }

    @Test fun rejectsTamperedSignatureAndWrongNonceIssuerAudienceOrExpiry() {
        val valid = signedToken(OPENAI_ISSUER, listOf("issued-client"), "expected-nonce", Instant.now().plusSeconds(60))
        val parts = valid.split('.')
        val altered = parts[0] + "." + parts[1] + "." + (if (parts[2][0] == 'A') "B" else "A") + parts[2].drop(1)
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(altered, "issued-client", "expected-nonce") }
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(valid, "issued-client", "different") }
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(signedToken("https://wrong.test", listOf("issued-client"), "expected-nonce", Instant.now().plusSeconds(60)), "issued-client", "expected-nonce") }
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(signedToken(OPENAI_ISSUER, listOf("other-client"), "expected-nonce", Instant.now().plusSeconds(60)), "issued-client", "expected-nonce") }
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(signedToken(OPENAI_ISSUER, listOf("issued-client"), "expected-nonce", Instant.now().minusSeconds(10)), "issued-client", "expected-nonce") }
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(signedToken(OPENAI_ISSUER, listOf("issued-client"), "expected-nonce", Instant.now().plusSeconds(60), subject = null), "issued-client", "expected-nonce") }
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(signedToken(OPENAI_ISSUER, listOf("issued-client"), "expected-nonce", Instant.now().plusSeconds(60), notBefore = Instant.now().plusSeconds(20)), "issued-client", "expected-nonce") }
        assertThrows(OAuthProtocolException::class.java) { verifier.verify(signedToken(OPENAI_ISSUER, listOf("issued-client"), "expected-nonce", Instant.now().plusSeconds(60), includeIssuedAt = false), "issued-client", "expected-nonce") }
    }

    private fun signedToken(
        issuer: String,
        audience: List<String>,
        nonce: String,
        expires: Instant,
        azp: String? = null,
        subject: String? = "subject-1",
        notBefore: Instant? = null,
        includeIssuedAt: Boolean = true,
    ): String {
        val builder = JWTClaimsSet.Builder().issuer(issuer).claim("aud", audience)
            .expirationTime(Date.from(expires))
            .claim("nonce", nonce).claim("email", "person@example.test")
        if (includeIssuedAt) builder.issueTime(Date.from(Instant.now()))
        subject?.let(builder::subject)
        azp?.let { builder.claim("azp", it) }
        notBefore?.let { builder.notBeforeTime(Date.from(it)) }
        val claims = builder.build()
        return SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build(), claims)
            .also { it.sign(RSASSASigner(key.toPrivateKey())) }.serialize()
    }
}
