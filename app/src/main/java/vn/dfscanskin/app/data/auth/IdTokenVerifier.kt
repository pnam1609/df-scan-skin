package vn.dfscanskin.app.data.auth

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jose.proc.SimpleSecurityContext
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import com.nimbusds.jwt.proc.JWTClaimsSetVerifier
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import kotlinx.serialization.json.jsonPrimitive
import java.net.URL
import java.time.Instant

fun interface IdTokenVerifier {
    fun verify(idToken: String, issuedClientId: String, expectedNonce: String?): VerifiedIdentity
}

/** Fetches OpenID metadata only from the pinned issuer and accepts JWKS only on that issuer's HTTPS host. */
class OpenAiIdTokenVerifier(
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val testOrPinnedKeySource: JWKSource<SecurityContext>? = null,
    private val nowEpochSeconds: () -> Long = { Instant.now().epochSecond },
    private val clockSkewSeconds: Long = 5,
) : IdTokenVerifier {
    override fun verify(idToken: String, issuedClientId: String, expectedNonce: String?): VerifiedIdentity {
        val processor = DefaultJWTProcessor<SecurityContext>().apply {
            jwsKeySelector = JWSVerificationKeySelector(allowedAlgorithms, getKeySet())
            jwtClaimsSetVerifier = JWTClaimsSetVerifier<SecurityContext> { claims: JWTClaimsSet, _: SecurityContext ->
                validateClaims(claims, issuedClientId, expectedNonce)
            }
        }
        val claims = try {
            processor.process(idToken, SimpleSecurityContext())
        } catch (_: Exception) {
            throw OAuthProtocolException("ID token validation failed")
        }
        val subject = claims.subject?.takeIf(String::isNotBlank) ?: throw OAuthProtocolException("ID token has no subject")
        return VerifiedIdentity(OPENAI_ISSUER, subject, runCatching { claims.getStringClaim("email") }.getOrNull())
    }

    private fun validateClaims(claims: JWTClaimsSet, clientId: String, nonce: String?) {
        val audience = claims.audience
        val now = nowEpochSeconds()
        val authorizedParty = claims.getStringClaim("azp")
        if (claims.issuer != OPENAI_ISSUER || clientId !in audience ||
            (audience.size > 1 && authorizedParty != clientId) || (authorizedParty != null && authorizedParty != clientId) ||
            claims.expirationTime == null || claims.expirationTime.toInstant().epochSecond < now - clockSkewSeconds ||
            claims.issueTime == null || claims.issueTime.toInstant().epochSecond > now + clockSkewSeconds ||
            claims.notBeforeTime?.toInstant()?.epochSecond?.let { it > now + clockSkewSeconds } == true || claims.subject.isNullOrBlank()) {
            throw OAuthProtocolException("ID token claims are invalid")
        }
        if (nonce != null && claims.getStringClaim("nonce") != nonce) throw OAuthProtocolException("ID token nonce did not match")
    }

    private fun getKeySet(): JWKSource<SecurityContext> = testOrPinnedKeySource ?: run {
        val metadata = parseJsonObject(checkedResponse(transport.execute(
            "$OPENAI_ISSUER/.well-known/openid-configuration", "GET", emptyMap(),
        )), "OpenID issuer metadata is invalid")
        val issuer = runCatching { metadata["issuer"]?.jsonPrimitive?.content }.getOrNull()
        if (issuer != OPENAI_ISSUER) throw OAuthProtocolException("OpenID issuer metadata is invalid")
        val jwksUri = runCatching { metadata["jwks_uri"]?.jsonPrimitive?.content }.getOrNull()
            ?: throw OAuthProtocolException("OpenID signing keys are unavailable")
        val jwksUrl = try { URL(jwksUri) } catch (_: Exception) { throw OAuthProtocolException("OpenID signing keys are unavailable") }
        if (jwksUrl.protocol != "https" || jwksUrl.host != "auth.openai.com") throw OAuthProtocolException("OpenID signing keys are unavailable")
        val jwks = checkedResponse(transport.execute(jwksUrl.toExternalForm(), "GET", emptyMap()))
        try { ImmutableJWKSet<SecurityContext>(JWKSet.parse(jwks)) }
        catch (_: Exception) { throw OAuthProtocolException("OpenID signing keys are invalid") }
    }

    private companion object {
        val allowedAlgorithms = setOf(
            JWSAlgorithm.RS256, JWSAlgorithm.RS384, JWSAlgorithm.RS512,
            JWSAlgorithm.PS256, JWSAlgorithm.PS384, JWSAlgorithm.PS512,
            JWSAlgorithm.ES256, JWSAlgorithm.ES384, JWSAlgorithm.ES512, JWSAlgorithm.EdDSA,
        )
    }
}
