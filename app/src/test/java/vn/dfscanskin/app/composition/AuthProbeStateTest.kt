package vn.dfscanskin.app.composition

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.dfscanskin.app.data.ai.ModelRepository
import vn.dfscanskin.app.data.auth.CallbackListener
import vn.dfscanskin.app.data.auth.CallbackListenerFactory
import vn.dfscanskin.app.data.auth.ChatGptAuthRepository
import vn.dfscanskin.app.data.auth.AuthorizationResult
import vn.dfscanskin.app.data.auth.AuthorizationCallbackTimeout
import vn.dfscanskin.app.data.auth.HttpTransport
import vn.dfscanskin.app.data.auth.HttpResult
import vn.dfscanskin.app.data.auth.OAuthCallback
import vn.dfscanskin.app.data.auth.OPENAI_ISSUER
import vn.dfscanskin.app.data.auth.OPENAI_MODEL_ENDPOINT
import vn.dfscanskin.app.data.auth.CHATGPT_DIRECT_SCOPE
import vn.dfscanskin.app.data.auth.PendingRegistrationStore
import vn.dfscanskin.app.data.auth.ProfileTokenProvider
import vn.dfscanskin.app.data.auth.StableHostIdStore
import vn.dfscanskin.app.data.auth.SystemBrowser
import vn.dfscanskin.app.data.auth.VerifiedIdentity
import vn.dfscanskin.app.data.storage.CredentialSet
import vn.dfscanskin.app.data.storage.InMemoryProfileRefreshLock
import vn.dfscanskin.app.data.storage.SecretStore
import vn.dfscanskin.app.data.storage.SecureStorageUnavailable
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

class AuthProbeStateTest {
    @Test fun startupResolvesFixedModelUsingTheAccountSlugWithoutUserSelection() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val credentials = identityOnlyProfile().copy(
            grantedScopes = setOf("openid", CHATGPT_DIRECT_SCOPE),
            accessToken = "account-plan-token", expiresAtEpochSeconds = Long.MAX_VALUE,
        )
        val fixture = Fixture(dispatcher, dispatcher, credentials, credentials.profileId,
            catalog = """{"models":[{"visibility":"list","slug":"other-model","display_name":"Other"},{"visibility":"list","slug":"account-issued-56","display_name":"GPT-5.6-Sol"}]}""")
        fixture.state.initialize()
        advanceUntilIdle()
        assertEquals("account-issued-56", fixture.state.uiState.value.fixedModel?.slug)
        assertFalse(fixture.state.uiState.value.isLoadingModels)
        assertEquals(1, fixture.networkCalls)
    }

    @Test fun missingFixedModelNeverFallsBackAndCatalogRefreshCanRestoreIt() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val credentials = identityOnlyProfile().copy(
            grantedScopes = setOf("openid", CHATGPT_DIRECT_SCOPE),
            accessToken = "account-plan-token", expiresAtEpochSeconds = Long.MAX_VALUE,
        )
        val fixture = Fixture(dispatcher, dispatcher, credentials, credentials.profileId,
            catalog = """{"models":[{"visibility":"list","slug":"other-model","display_name":"GPT-5.6 Pro"}]}""")
        fixture.state.initialize()
        advanceUntilIdle()
        assertNull(fixture.state.uiState.value.fixedModel)
        assertTrue(fixture.state.uiState.value.notice?.contains("Chưa tìm được mục GPT 5.6 khớp") == true)
        fixture.catalog = """{"models":[{"visibility":"list","slug":"live-56","display_name":"GPT 5.6"}]}"""
        fixture.state.refreshModels()
        advanceUntilIdle()
        assertEquals("live-56", fixture.state.uiState.value.fixedModel?.slug)
        assertEquals(2, fixture.networkCalls)
    }

    @Test fun initializesWithoutProfileAndAllowsUserStartedConnect() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fixture = Fixture(dispatcher, dispatcher)

        fixture.state.initialize()
        advanceUntilIdle()

        assertFalse(fixture.state.uiState.value.isInitializing)
        assertFalse(fixture.state.uiState.value.hasVerifiedIdentity)
        assertFalse(fixture.state.uiState.value.hasPlanUsePermission)
        fixture.state.connect()
        advanceUntilIdle()
        assertEquals(1, fixture.listenerStarts)
        assertFalse(fixture.state.uiState.value.isBusy)
    }

    @Test fun callbackExpiryUsesTenMinuteWaitAndRestoresConnectWithoutAuthenticating() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fixture = Fixture(dispatcher, dispatcher, callbackFailure = AuthorizationCallbackTimeout())
        fixture.state.initialize()
        advanceUntilIdle()
        fixture.state.connect()
        advanceUntilIdle()

        assertEquals(600L, fixture.callbackWaitSeconds)
        assertFalse(fixture.state.uiState.value.isBusy)
        assertFalse(fixture.state.uiState.value.isSigningIn)
        assertFalse(fixture.state.uiState.value.hasVerifiedIdentity)
        assertEquals(0, fixture.networkCalls)
        assertTrue(fixture.state.uiState.value.notice?.contains("Đã hết 10 phút") == true)
        assertTrue(fixture.state.uiState.value.notice?.contains("phiên mới") == true)
        assertTrue(fixture.state.uiState.value.notice?.contains("không tải lại trang 127.0.0.1 cũ") == true)

        fixture.state.connect()
        advanceUntilIdle()
        assertEquals(2, fixture.listenerStarts)
        assertFalse(fixture.state.uiState.value.isBusy)
    }

    @Test fun restoresStoredIdentityWithoutClaimingPlanPermissionOrQueryingModels() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val credentials = identityOnlyProfile()
        val fixture = Fixture(dispatcher, dispatcher, credentials = credentials, activeProfileId = credentials.profileId)

        fixture.state.initialize()
        advanceUntilIdle()

        assertFalse(fixture.state.uiState.value.isInitializing)
        assertTrue(fixture.state.uiState.value.hasVerifiedIdentity)
        assertFalse(fixture.state.uiState.value.hasPlanUsePermission)
        assertFalse(fixture.state.uiState.value.canLoadModels)
        assertEquals(0, fixture.networkCalls)
        assertEquals(0, fixture.listenerStarts)
    }

    @Test fun initializationReadFailureLeavesConnectActionReachable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fixture = Fixture(dispatcher, dispatcher, indexReadFailure = true)

        fixture.state.initialize()
        advanceUntilIdle()

        assertFalse(fixture.state.uiState.value.isInitializing)
        assertTrue(fixture.state.uiState.value.notice?.contains("Không thể đọc trạng thái") == true)
        fixture.state.connect()
        advanceUntilIdle()
        assertEquals(1, fixture.listenerStarts)
    }

    @Test fun unavailableSecureStorageShowsActionableErrorBeforeStartupReadOrBrowser() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var preflightCalls = 0
        val fixture = Fixture(dispatcher, dispatcher, prepareSecureStorage = {
            preflightCalls++
            throw SecureStorageUnavailable(IllegalStateException("synthetic-key-unavailable"))
        })
        fixture.state.initialize()
        advanceUntilIdle()
        assertEquals(1, preflightCalls)
        assertEquals(0, fixture.index.readCount)
        assertFalse(fixture.state.uiState.value.hasVerifiedIdentity)
        assertFalse(fixture.state.uiState.value.isInitializing)
        assertTrue(fixture.state.uiState.value.notice?.contains("Kho lưu phiên Android") == true)

        fixture.state.connect()
        advanceUntilIdle()
        assertEquals(2, preflightCalls)
        assertEquals(0, fixture.listenerStarts)
        assertEquals(0, fixture.networkCalls)
        assertEquals(0, fixture.index.readCount)
        assertFalse(fixture.state.uiState.value.isBusy)
        assertFalse(fixture.state.uiState.value.hasVerifiedIdentity)
        assertTrue(fixture.state.uiState.value.notice?.contains("Android 11") == true)
    }

    @Test fun signOutClearsStoredProfileAndConnectCanStartAgain() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val credentials = identityOnlyProfile()
        val fixture = Fixture(dispatcher, dispatcher, credentials = credentials, activeProfileId = credentials.profileId)

        fixture.state.initialize()
        advanceUntilIdle()
        fixture.state.signOut()
        advanceUntilIdle()

        assertFalse(fixture.state.uiState.value.isInitializing)
        assertFalse(fixture.state.uiState.value.hasVerifiedIdentity)
        assertNull(fixture.store.read(credentials.profileId))
        assertNull(fixture.index.profileId)
        assertTrue(fixture.state.uiState.value.notice?.contains("chưa xác nhận thu hồi từ xa") == true)
        fixture.state.connect()
        advanceUntilIdle()
        assertEquals(1, fixture.listenerStarts)
    }

    @Test fun activeIndexFailurePreservesNewCredentialsAndExistingActiveProfile() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val previous = identityOnlyProfile().copy(profileId = "previous-profile")
        val result = AuthorizationResult("new-profile", VerifiedIdentity(OPENAI_ISSUER, "new-subject", null), false)
        val fixture = Fixture(dispatcher, dispatcher, credentials = previous, activeProfileId = previous.profileId, indexWriteFailure = true, signInResult = result)

        fixture.state.initialize()
        advanceUntilIdle()
        fixture.state.connect()
        advanceUntilIdle()

        assertEquals(previous.profileId, fixture.index.profileId)
        assertEquals(previous, fixture.store.read(previous.profileId))
        assertEquals("new-profile", fixture.store.read(result.profileId)?.profileId)
        assertTrue(fixture.state.uiState.value.hasVerifiedIdentity)
        assertTrue(fixture.state.uiState.value.notice?.contains("Dữ liệu đăng nhập hiện có được giữ nguyên") == true)
    }

    private class Fixture(
        mainDispatcher: CoroutineDispatcher,
        ioDispatcher: CoroutineDispatcher,
        credentials: CredentialSet? = null,
        activeProfileId: String? = null,
        indexReadFailure: Boolean = false,
        indexWriteFailure: Boolean = false,
        signInResult: AuthorizationResult? = null,
        var catalog: String? = null,
        prepareSecureStorage: () -> Unit = {},
        callbackFailure: Exception? = null,
    ) {
        val index = FakeActiveProfileIndex(activeProfileId, indexReadFailure, indexWriteFailure)
        val store = FakeSecretStore(credentials)
        var listenerStarts = 0
        var networkCalls = 0
        var callbackWaitSeconds: Long? = null
        private val transport = HttpTransport { url, _, _, _ ->
            networkCalls++
            check(url == OPENAI_MODEL_ENDPOINT) { "Unexpected network endpoint in state test" }
            catalog?.let { HttpResult(200, it, null) } ?: error("Unexpected network request in state test")
        }
        private val pending = object : PendingRegistrationStore {
            override fun get() = null
            override fun save(issuedClientId: String) = Unit
            override fun clear() = Unit
        }
        private val listenerFactory = CancellableCallbackListenerFactory(CallbackListenerFactory {
            listenerStarts++
            object : CallbackListener {
                override val redirectUri = URI("http://127.0.0.1:40513/auth/callback")
                override fun awaitCallback(timeout: Long, unit: TimeUnit): OAuthCallback {
                    callbackWaitSeconds = unit.toSeconds(timeout)
                    callbackFailure?.let { throw it }
                    return OAuthCallback(null, null, null, null)
                }
                override fun close() = Unit
            }
        })
        private val authRepository = ChatGptAuthRepository(
            secretStore = store,
            hostIdStore = StableHostIdStore { "urn:uuid:00000000-0000-4000-8000-000000000001" },
            pendingRegistrationStore = pending,
            listenerFactory = listenerFactory,
            browser = SystemBrowser { },
            transport = transport,
            prepareSecureStorage = prepareSecureStorage,
        )
        private val tokenProvider = ProfileTokenProvider(store, InMemoryProfileRefreshLock(), transport)
        val state = AuthProbeState(
            secretStore = store,
            authRepository = authRepository,
            tokenProvider = tokenProvider,
            modelRepository = ModelRepository(tokenProvider, transport),
            activeProfileIndex = index,
            callbackListenerFactory = listenerFactory,
            mainDispatcher = mainDispatcher,
            ioDispatcher = ioDispatcher,
            signInOperation = signInResult?.let { result ->
                { _, _ ->
                    store.replace(result.profileId, identityOnlyProfile().copy(profileId = result.profileId))
                    result
                }
            },
        )
    }

    private class FakeActiveProfileIndex(var profileId: String?, private val readFailure: Boolean, private val writeFailure: Boolean) : ActiveProfileIndex {
        var readCount = 0
        override fun read(): String? {
            readCount++
            if (readFailure) throw IOException("index read failed")
            return profileId
        }
        override fun write(profileId: String) {
            if (writeFailure) throw IOException("index write failed")
            this.profileId = profileId
        }
        override fun clear() { profileId = null }
    }

    private class FakeSecretStore(initial: CredentialSet?) : SecretStore {
        private val values = mutableMapOf<String, CredentialSet>().apply { initial?.let { put(it.profileId, it) } }
        override fun replace(profileId: String, credentials: CredentialSet) { values[profileId] = credentials }
        override fun read(profileId: String): CredentialSet? = values[profileId]
        override fun delete(profileId: String) { values.remove(profileId) }
    }

    private companion object {
        fun identityOnlyProfile() = CredentialSet(
            profileId = "opaque-profile-id",
            issuedClientId = "issued-public-client",
            issuer = OPENAI_ISSUER,
            subject = "verified-subject",
            grantedScopes = setOf("openid", "profile"),
            expiresAtEpochSeconds = null,
            idToken = "verified-id-token",
            accessToken = null,
            refreshToken = null,
            stableHostId = "urn:uuid:00000000-0000-4000-8000-000000000001",
        )
    }
}
