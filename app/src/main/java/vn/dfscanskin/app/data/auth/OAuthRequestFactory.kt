package vn.dfscanskin.app.data.auth

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class OAuthRequestFactory(
    private val random: SecureRandom = SecureRandom(),
    private val bytesPerValue: Int = 32,
) {
    init { require(bytesPerValue >= 32) }

    fun createAttempt(
        redirectUri: URI,
        selectedIssuedClientId: String?,
        stableHostId: String,
        idTokenHint: String? = null,
        loginHint: String? = null,
    ): AuthorizationAttempt {
        require(redirectUri.scheme == "http" && redirectUri.host == "127.0.0.1" && redirectUri.path == "/auth/callback")
        require(redirectUri.userInfo == null && redirectUri.query == null && redirectUri.fragment == null)
        require(stableHostId.isNotBlank())
        val clientId = selectedIssuedClientId?.takeIf(String::isNotBlank) ?: "dynamic_agent_client"
        require(clientId != "dynamic_agent_client" || selectedIssuedClientId == null)
        return AuthorizationAttempt(clientId, redirectUri, randomValue(), randomValue(), randomValue(), selectedIssuedClientId == null, idTokenHint, loginHint)
    }

    fun authorizationUri(attempt: AuthorizationAttempt, stableHostId: String, appName: String): URI {
        val parameters = linkedMapOf(
            "client_id" to attempt.clientId,
            "ext_agent_host_id" to stableHostId,
            "response_type" to "code",
            "redirect_uri" to attempt.redirectUri.toASCIIString(),
            "scope" to "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct",
            "resource" to OPENAI_RESOURCE,
            "state" to attempt.state,
            "nonce" to attempt.nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(attempt.codeVerifier.toByteArray(StandardCharsets.US_ASCII)),
            ),
        )
        if (attempt.isNewRegistration) parameters["agent_name_hint"] = appName
        else {
            attempt.idTokenHint?.let { parameters["id_token_hint"] = it }
            attempt.loginHint?.let { parameters["login_hint"] = it }
        }
        val query = parameters.entries.joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }
        return URI.create("$OPENAI_AUTHORIZATION_ENDPOINT?$query")
    }

    private fun randomValue(): String = ByteArray(bytesPerValue).also(random::nextBytes)
        .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
