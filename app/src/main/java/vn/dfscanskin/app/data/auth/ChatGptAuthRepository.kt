package vn.dfscanskin.app.data.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import vn.dfscanskin.app.data.storage.CredentialSet
import vn.dfscanskin.app.data.storage.InMemoryProfileRefreshLock
import vn.dfscanskin.app.data.storage.ProfileRefreshLock
import vn.dfscanskin.app.data.storage.SecretStore
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit

fun interface CallbackListenerFactory { fun start(): CallbackListener }
interface CallbackListener : AutoCloseable {
    val redirectUri: URI
    fun awaitCallback(timeout: Long, unit: TimeUnit): OAuthCallback
}
fun interface SystemBrowser { fun open(uri: URI) }
fun interface StableHostIdStore { fun getOrCreate(): String }
interface PendingRegistrationStore {
    fun get(): String?
    fun save(issuedClientId: String)
    fun clear()
}

/** Owns OAuth exchange and profile replacement; secrets are only persisted through T011's SecretStore. */
class ChatGptAuthRepository(
    private val secretStore: SecretStore,
    private val hostIdStore: StableHostIdStore,
    private val pendingRegistrationStore: PendingRegistrationStore,
    private val listenerFactory: CallbackListenerFactory,
    private val browser: SystemBrowser,
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val tokenVerifier: IdTokenVerifier = OpenAiIdTokenVerifier(transport),
    private val requestFactory: OAuthRequestFactory = OAuthRequestFactory(),
    private val appName: String = "DFScanSkin",
    private val profileRefreshLock: ProfileRefreshLock = InMemoryProfileRefreshLock(),
    private val stageLogger: (String) -> Unit = {},
    private val prepareSecureStorage: () -> Unit = {},
) {
    @Synchronized
    fun signIn(selectedProfileId: String? = null, resumePendingRegistration: Boolean = false, timeoutSeconds: Long = AUTHORIZATION_CALLBACK_TIMEOUT_SECONDS): AuthorizationResult {
        verifySecureStorage()
        val selected = selectedProfileId?.let(secretStore::read)
        if (selectedProfileId != null && selected == null) throw ReauthenticationRequired()
        if (resumePendingRegistration && selected != null) throw AuthorizationFailure.NoPendingRegistration
        val pendingClientId = if (resumePendingRegistration) pendingRegistrationStore.get() ?: throw AuthorizationFailure.NoPendingRegistration else null
        val hostId = selected?.stableHostId ?: hostIdStore.getOrCreate()
        val listener = listenerFactory.start()
        stageLogger("listener_started")
        listener.use {
            val attempt = requestFactory.createAttempt(listener.redirectUri, selected?.issuedClientId ?: pendingClientId, hostId, selected?.idToken)
            val authorizationUri = requestFactory.authorizationUri(attempt, hostId, appName)
            browser.open(authorizationUri)
            stageLogger("browser_opened")
            val callback = listener.awaitCallback(timeoutSeconds, TimeUnit.SECONDS)
            stageLogger("callback_received")
            if (!constantTimeEquals(attempt.state, callback.state)) throw AuthorizationFailure.StateMismatch
            callback.error?.let { error ->
                if (error == "access_denied") throw AuthorizationFailure.ConsentDeclined
                throw OAuthProtocolException("Authorization could not be completed", error.take(80))
            }
            val issuedClientId = when {
                attempt.isNewRegistration -> callback.clientId?.takeIf { it.isNotBlank() && it != "dynamic_agent_client" }
                    ?: throw AuthorizationFailure.RegistrationIncomplete
                callback.clientId == null -> attempt.clientId
                callback.clientId == attempt.clientId -> attempt.clientId
                else -> throw AuthorizationFailure.ClientMismatch
            }
            if (attempt.isNewRegistration) pendingRegistrationStore.save(issuedClientId)
            val code = callback.code?.takeIf(String::isNotBlank) ?: throw AuthorizationFailure.InvalidCallback
            val tokenResponse = exchangeCode(code, attempt, issuedClientId)
            stageLogger("token_exchange_completed")
            val identity = tokenVerifier.verify(tokenResponse.idToken, issuedClientId, attempt.nonce)
            stageLogger("identity_verified")
            if (selected != null && (selected.issuer != identity.issuer || selected.subject != identity.subject || selected.issuedClientId != issuedClientId)) {
                throw AuthorizationFailure.IdentityMismatch
            }
            val profileId = profileId(identity, issuedClientId)
            val hasPlanScope = CHATGPT_DIRECT_SCOPE in tokenResponse.grantedScopes
            val usablePlanGrant = tokenResponse.accessToken != null && tokenResponse.expiresInSeconds != null
            if (hasPlanScope && !usablePlanGrant) throw InvalidPlanGrant()
            profileRefreshLock.withProfileLock(profileId) {
                stageLogger("credential_commit_started")
                secretStore.replace(profileId, CredentialSet(
                    profileId = profileId,
                    issuedClientId = issuedClientId,
                    issuer = identity.issuer,
                    subject = identity.subject,
                    grantedScopes = tokenResponse.grantedScopes,
                    expiresAtEpochSeconds = tokenResponse.expiresInSeconds?.let { Instant.now().epochSecond + it },
                    idToken = tokenResponse.idToken,
                    accessToken = tokenResponse.accessToken,
                    refreshToken = tokenResponse.refreshToken,
                    stableHostId = hostId,
                ))
                stageLogger("credential_commit_completed")
                if (selected == null && pendingRegistrationStore.get() == issuedClientId) pendingRegistrationStore.clear()
            }
            return AuthorizationResult(profileId, identity, hasPlanScope && usablePlanGrant)
        }
    }

    fun hasPendingRegistration(): Boolean = pendingRegistrationStore.get() != null

    fun verifySecureStorage() = prepareSecureStorage()

    private fun exchangeCode(code: String, attempt: AuthorizationAttempt, issuedClientId: String): OAuthTokenResponse {
        val body = formBody(mapOf(
            "grant_type" to "authorization_code", "client_id" to issuedClientId, "code" to code,
            "code_verifier" to attempt.codeVerifier, "redirect_uri" to attempt.redirectUri.toASCIIString(),
            "resource" to OPENAI_RESOURCE,
        ))
        return parseTokenResponse(checkedResponse(transport.execute(
            OPENAI_TOKEN_ENDPOINT, "POST", mapOf("Content-Type" to "application/x-www-form-urlencoded"), body,
        )))
    }

    private fun constantTimeEquals(expected: String, actual: String?): Boolean = actual != null &&
        MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), actual.toByteArray(Charsets.UTF_8))

    private fun profileId(identity: VerifiedIdentity, clientId: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
        MessageDigest.getInstance("SHA-256").digest("${identity.issuer}\u0000${identity.subject}\u0000$clientId".toByteArray(Charsets.UTF_8)),
    )
}

/** Performs refresh while holding the T011 profile lock and re-reads credentials after acquiring it. */
class ProfileTokenProvider(
    private val secretStore: SecretStore,
    private val refreshLock: ProfileRefreshLock,
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val idTokenVerifier: IdTokenVerifier = OpenAiIdTokenVerifier(transport),
    private val clock: () -> Long = { Instant.now().epochSecond },
    private val refreshWindowSeconds: Long = 120,
) {
    /** Removes local credentials even when remote revocation cannot be confirmed. */
    fun signOut(profileId: String): Boolean = refreshLock.withProfileLock(profileId) {
        val current = secretStore.read(profileId) ?: return@withProfileLock true
        val revoked = runCatching {
            val refreshToken = current.refreshToken ?: return@runCatching false
            val discovery = Json.parseToJsonElement(checkedResponse(transport.execute(
                "$OPENAI_ISSUER/.well-known/openid-configuration", "GET", emptyMap(),
            ))).jsonObject
            if (discovery["issuer"]?.jsonPrimitive?.content != OPENAI_ISSUER) return@runCatching false
            val endpoint = discovery["revocation_endpoint"]?.jsonPrimitive?.content ?: return@runCatching false
            val uri = java.net.URI(endpoint)
            if (uri.scheme != "https" || uri.host != "auth.openai.com") return@runCatching false
            transport.execute(endpoint, "POST", mapOf("Content-Type" to "application/x-www-form-urlencoded"), formBody(mapOf(
                "token" to refreshToken, "token_type_hint" to "refresh_token", "client_id" to current.issuedClientId,
            ))).status == 200
        }.getOrDefault(false)
        secretStore.delete(profileId)
        revoked
    }

    fun accessToken(profileId: String): String = refreshLock.withProfileLock(profileId) {
        val current = secretStore.read(profileId) ?: throw ReauthenticationRequired()
        if (CHATGPT_DIRECT_SCOPE !in current.grantedScopes) throw PlanUseNotAuthorized()
        val accessToken = current.accessToken
        val expiresAt = current.expiresAtEpochSeconds
        if (accessToken == null || expiresAt == null) throw InvalidPlanGrant()
        if (expiresAt - clock() > refreshWindowSeconds) return@withProfileLock accessToken
        val refreshToken = current.refreshToken ?: throw ReauthenticationRequired()
        val result = transport.execute(OPENAI_TOKEN_ENDPOINT, "POST", mapOf("Content-Type" to "application/x-www-form-urlencoded"), formBody(mapOf(
            "grant_type" to "refresh_token", "client_id" to current.issuedClientId,
            "refresh_token" to refreshToken, "resource" to OPENAI_RESOURCE,
        )))
        if (result.status != 200) {
            val code = parseErrorCode(result.body)
            if (result.status == 400 && code in setOf("invalid_grant", "invalid_token", "refresh_token_reused")) throw ReauthenticationRequired()
            throw OAuthProtocolException("Token refresh failed (HTTP ${result.status})", code)
        }
        val parsed = parseJsonObject(result.body, "Token refresh response is invalid")
        val access = parsed.requiredString("access_token")
        val refresh = parsed.optionalString("refresh_token") ?: refreshToken
        val idToken = parsed.optionalString("id_token") ?: current.idToken
        val scopes = parsed.optionalString("scope")?.split(Regex("\\s+"))?.filter(String::isNotBlank)?.toSet() ?: current.grantedScopes
        val expires = parsed.requiredLong("expires_in")
        if (idToken != current.idToken) {
            val verified = try { idTokenVerifier.verify(idToken, current.issuedClientId, expectedNonce = null) }
            catch (_: Exception) { throw ReauthenticationRequired() }
            if (verified.issuer != current.issuer || verified.subject != current.subject) throw ReauthenticationRequired()
        }
        secretStore.replace(profileId, current.copy(
            grantedScopes = scopes,
            expiresAtEpochSeconds = clock() + expires,
            idToken = idToken,
            accessToken = access,
            refreshToken = refresh,
        ))
        if (CHATGPT_DIRECT_SCOPE !in scopes) throw PlanUseNotAuthorized()
        access
    }
}

private fun parseTokenResponse(body: String): OAuthTokenResponse {
    return try {
        val json = parseJsonObject(body, "Token response is incomplete")
        val expires = json.optionalLong("expires_in")
        OAuthTokenResponse(
            accessToken = json.optionalString("access_token"),
            idToken = json.requiredString("id_token"),
            refreshToken = json.optionalString("refresh_token"),
            expiresInSeconds = expires,
            grantedScopes = json.requiredString("scope").split(Regex("\\s+")).filter(String::isNotBlank).toSet(),
        )
    } catch (error: OAuthProtocolException) {
        throw error
    } catch (_: Exception) {
        throw OAuthProtocolException("Token response is incomplete")
    }
}

private fun parseErrorCode(body: String): String? = runCatching {
    val error = Json.parseToJsonElement(body).jsonObject["error"]
    val code = (error as? kotlinx.serialization.json.JsonObject)?.get("code")?.jsonPrimitive?.content
        ?: error?.jsonPrimitive?.content
    code?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,80}")) }
}.getOrNull()

private fun kotlinx.serialization.json.JsonObject.requiredString(name: String): String =
    optionalString(name) ?: throw OAuthProtocolException("Token response is incomplete")

private fun kotlinx.serialization.json.JsonObject.optionalString(name: String): String? {
    return try {
        val value = this[name] ?: return null
        if (value == kotlinx.serialization.json.JsonNull) return null
        val primitive = value as? kotlinx.serialization.json.JsonPrimitive
            ?: throw OAuthProtocolException("Token response is incomplete")
        if (!primitive.isString) throw OAuthProtocolException("Token response is incomplete")
        primitive.content.takeIf(String::isNotBlank)
    } catch (_: Exception) {
        throw OAuthProtocolException("Token response is incomplete")
    }
}

private fun kotlinx.serialization.json.JsonObject.optionalLong(name: String): Long? {
    return try {
        val value = this[name] ?: return null
        if (value == kotlinx.serialization.json.JsonNull) return null
        val primitive = value as? kotlinx.serialization.json.JsonPrimitive
            ?: throw OAuthProtocolException("Token response is incomplete")
        if (primitive.isString) throw OAuthProtocolException("Token response is incomplete")
        primitive.content.toLongOrNull()?.takeIf { it > 0 }
            ?: throw OAuthProtocolException("Token response is incomplete")
    } catch (error: OAuthProtocolException) {
        throw error
    } catch (_: Exception) {
        throw OAuthProtocolException("Token response is incomplete")
    }
}

private fun kotlinx.serialization.json.JsonObject.requiredLong(name: String): Long =
    try {
        val value = this[name] as? kotlinx.serialization.json.JsonPrimitive
        value?.takeIf { !it.isString }?.content?.toLongOrNull()?.takeIf { it > 0 }
            ?: throw OAuthProtocolException("Token response is incomplete")
    } catch (error: OAuthProtocolException) {
        throw error
    } catch (_: Exception) {
        throw OAuthProtocolException("Token response is incomplete")
    }
