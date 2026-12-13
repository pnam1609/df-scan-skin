package vn.dfscanskin.app.data.auth

import java.net.URI

const val OPENAI_ISSUER = "https://auth.openai.com"
const val OPENAI_AUTHORIZATION_ENDPOINT = "$OPENAI_ISSUER/api/accounts/authorize"
const val OPENAI_TOKEN_ENDPOINT = "$OPENAI_ISSUER/api/accounts/oauth/token"
const val OPENAI_RESOURCE = "https://api.openai.com/v1"
const val OPENAI_MODEL_ENDPOINT = "$OPENAI_RESOURCE/models"
const val CHATGPT_DIRECT_SCOPE = "chatgpt.tokens.use.direct"
const val AUTHORIZATION_CALLBACK_TIMEOUT_SECONDS = 600L

class AuthorizationCallbackTimeout : java.net.SocketTimeoutException("Authorization callback timed out")

/** Values bound to one browser authorization attempt. */
data class AuthorizationAttempt(
    val clientId: String,
    val redirectUri: URI,
    val state: String,
    val nonce: String,
    val codeVerifier: String,
    val isNewRegistration: Boolean,
    val idTokenHint: String? = null,
    val loginHint: String? = null,
) {
    override fun toString() = "AuthorizationAttempt(clientId=<redacted>, redirectUri=<redacted>, state=<redacted>, nonce=<redacted>, codeVerifier=<redacted>, isNewRegistration=$isNewRegistration, hints=<redacted>)"
}

data class OAuthCallback(
    val state: String?,
    val code: String?,
    val clientId: String?,
    val error: String?,
) {
    override fun toString() = "OAuthCallback(state=<redacted>, code=<redacted>, clientId=<redacted>, error=<redacted>)"
}

data class OAuthTokenResponse(
    val accessToken: String?,
    val idToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Long?,
    val grantedScopes: Set<String>,
) {
    override fun toString() = "OAuthTokenResponse(accessToken=<redacted>, idToken=<redacted>, refreshToken=<redacted>, expiresInSeconds=<redacted>, grantedScopes=<redacted>)"
}

data class VerifiedIdentity(val issuer: String, val subject: String, val email: String?)

data class AuthorizationResult(val profileId: String, val identity: VerifiedIdentity, val planUseEnabled: Boolean)

sealed class AuthorizationFailure(message: String) : Exception(message) {
    data object StateMismatch : AuthorizationFailure("Authorization response was not for the active sign-in attempt")
    data object ConsentDeclined : AuthorizationFailure("Sign-in was declined")
    data object RegistrationIncomplete : AuthorizationFailure("New account registration did not return an issued client ID")
    data object ClientMismatch : AuthorizationFailure("Authorization response did not match the selected account")
    data object IdentityMismatch : AuthorizationFailure("The authenticated identity did not match the selected profile")
    data object InvalidCallback : AuthorizationFailure("Authorization response was incomplete or invalid")
    data object NoPendingRegistration : AuthorizationFailure("There is no incomplete account registration to resume")
}

class OAuthProtocolException(message: String, safeCode: String? = null) : Exception(message) {
    val safeCode: String? = safeCode?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,80}")) }
}
class ReauthenticationRequired : Exception("This profile must sign in again")
class PlanUseNotAuthorized : Exception("This profile has no direct ChatGPT plan-use permission")
class InvalidPlanGrant : Exception("The direct ChatGPT plan-use grant did not include usable credentials")
