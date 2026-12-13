package vn.dfscanskin.app.composition

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.util.Log
import vn.dfscanskin.app.data.ai.AvailableModel
import vn.dfscanskin.app.data.ai.AnalysisHttpFailure
import vn.dfscanskin.app.data.ai.AnalysisIncomplete
import vn.dfscanskin.app.data.ai.AnalysisInvalidOutput
import vn.dfscanskin.app.data.ai.AnalysisNetworkFailure
import vn.dfscanskin.app.data.ai.ImageAnalysisFailure
import vn.dfscanskin.app.data.ai.InvalidCapture
import vn.dfscanskin.app.data.ai.ModelRepository
import vn.dfscanskin.app.data.ai.FixedModelError
import vn.dfscanskin.app.data.ai.FixedModelUnavailable
import vn.dfscanskin.app.data.ai.SingleImageAnalysisClient
import vn.dfscanskin.app.data.ai.SingleImageAnalysisResult
import vn.dfscanskin.app.data.auth.AuthorizationFailure
import vn.dfscanskin.app.data.auth.AuthorizationCallbackTimeout
import vn.dfscanskin.app.data.auth.AUTHORIZATION_CALLBACK_TIMEOUT_SECONDS
import vn.dfscanskin.app.data.auth.AuthorizationResult
import vn.dfscanskin.app.data.auth.ChatGptAuthRepository
import vn.dfscanskin.app.data.auth.CHATGPT_DIRECT_SCOPE
import vn.dfscanskin.app.data.auth.InvalidPlanGrant
import vn.dfscanskin.app.data.auth.OAuthProtocolException
import vn.dfscanskin.app.data.auth.ProfileTokenProvider
import vn.dfscanskin.app.data.auth.PlanUseNotAuthorized
import vn.dfscanskin.app.data.auth.ReauthenticationRequired
import vn.dfscanskin.app.data.storage.CredentialSet
import vn.dfscanskin.app.data.storage.SecretStore
import vn.dfscanskin.app.data.storage.SecureStorageUnavailable
import android.net.Uri
import java.io.IOException
import java.util.concurrent.TimeUnit

/** App-scoped state for the manual ChatGPT account and model-catalog probe. */
class AuthProbeState internal constructor(
    private val secretStore: SecretStore,
    private val authRepository: ChatGptAuthRepository,
    private val tokenProvider: ProfileTokenProvider,
    private val modelRepository: ModelRepository,
    private val activeProfileIndex: ActiveProfileIndex,
    private val callbackListenerFactory: CancellableCallbackListenerFactory,
    private val screenshotRepository: ImportedScreenshotRepository? = null,
    private val imageAnalysisClient: SingleImageAnalysisClient? = null,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val signInOperation: ((selectedProfileId: String?, resumePendingRegistration: Boolean) -> AuthorizationResult)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val mutableUiState = MutableStateFlow(AuthProbeUiState())
    private var activeSignInJob: Job? = null
    private var activeProfileId: String? = null
    private var initialized = false
    private var selectedCaptureId: String? = null

    val uiState: StateFlow<AuthProbeUiState> = mutableUiState.asStateFlow()

    fun initialize() {
        if (initialized) return
        initialized = true
        scope.launch {
            try {
                val initial = withContext(ioDispatcher) {
                    authRepository.verifySecureStorage()
                    val profileId = activeProfileIndex.read()
                    val credentials = profileId?.let(secretStore::read)
                    if (profileId != null && credentials == null) activeProfileIndex.clear()
                    Triple(credentials, authRepository.hasPendingRegistration(), profileId != null && credentials == null)
                }
                val credentials = initial.first
                activeProfileId = credentials?.profileId
                mutableUiState.value = AuthProbeUiState(
                    isInitializing = false,
                    hasVerifiedIdentity = credentials != null,
                    hasPlanUsePermission = credentials?.grantedScopes?.contains(CHATGPT_DIRECT_SCOPE) == true,
                    canLoadModels = credentials?.let(::canRequestModels) == true,
                    hasPendingRegistration = initial.second,
                    notice = when {
                        initial.third -> "Phiên đăng nhập đã lưu không còn khả dụng trên thiết bị. Hãy kết nối lại."
                        credentials != null -> "Danh tính đã xác thực trên thiết bị này."
                        else -> null
                    },
                )
                if (credentials?.let(::canRequestModels) == true) loadModels(credentials.profileId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableUiState.value = mutableUiState.value.copy(
                    isInitializing = false,
                    notice = if (error is SecureStorageUnavailable) userMessage(error) else "Không thể đọc trạng thái đăng nhập trên thiết bị. Hãy thử lại sau.",
                )
            }
        }
    }

    fun connect() {
        if (activeProfileId == null && mutableUiState.value.hasPendingRegistration) return
        runOperation(signIn = true) {
            val selectedProfileId = activeProfileId
            val result = withContext(ioDispatcher) {
                runInterruptible { signIn(selectedProfileId, resumePendingRegistration = false) }
            }
            logAuthStage("authorization_result_received")
            activeSignInJob = null
            val credentials = withContext(NonCancellable + ioDispatcher) { readCommittedProfile(result.profileId) }
            activeProfileId = credentials.profileId
            mutableUiState.value = mutableUiState.value.copy(
                hasVerifiedIdentity = true,
                hasPlanUsePermission = CHATGPT_DIRECT_SCOPE in credentials.grantedScopes,
                canLoadModels = canRequestModels(credentials),
                hasPendingRegistration = withContext(NonCancellable + ioDispatcher) { authRepository.hasPendingRegistration() },
                fixedModel = null,
                notice = if (result.planUseEnabled) {
                    "Danh tính đã xác thực và quyền dùng gói ChatGPT đã được cấp."
                } else {
                    "Danh tính đã xác thực; quyền dùng gói ChatGPT chưa được cấp. Chưa thể tải danh sách model."
                },
            )
            if (canRequestModels(credentials)) loadModels(credentials.profileId)
        }
    }

    fun retryPendingRegistration() {
        runOperation(signIn = true) {
            val result = withContext(ioDispatcher) {
                runInterruptible { signIn(selectedProfileId = null, resumePendingRegistration = true) }
            }
            logAuthStage("authorization_result_received")
            activeSignInJob = null
            val credentials = withContext(NonCancellable + ioDispatcher) { readCommittedProfile(result.profileId) }
            activeProfileId = credentials.profileId
            mutableUiState.value = mutableUiState.value.copy(
                hasVerifiedIdentity = true,
                hasPlanUsePermission = CHATGPT_DIRECT_SCOPE in credentials.grantedScopes,
                canLoadModels = canRequestModels(credentials),
                hasPendingRegistration = false,
                fixedModel = null,
                notice = if (result.planUseEnabled) "Danh tính đã xác thực và quyền dùng gói ChatGPT đã được cấp."
                else "Danh tính đã xác thực; quyền dùng gói ChatGPT chưa được cấp. Chưa thể tải danh sách model.",
            )
            if (canRequestModels(credentials)) loadModels(credentials.profileId)
        }
    }

    fun refreshModels() {
        val profileId = activeProfileId ?: return
        if (!mutableUiState.value.canLoadModels) return
        runOperation {
            mutableUiState.value = mutableUiState.value.copy(fixedModel = null)
            loadModels(profileId)
        }
    }

    fun importScreenshot(uri: Uri) {
        val importer = screenshotRepository ?: return
        if (mutableUiState.value.isBusy || mutableUiState.value.isInitializing || mutableUiState.value.isLoadingModels) return
        scope.launch {
            mutableUiState.value = mutableUiState.value.copy(
                isBusy = true, isImportingImage = true, importedScreenshot = null, analysisResult = null, imageNotice = null,
            )
            selectedCaptureId = null
            try {
                val imported = withContext(ioDispatcher) { importer.import(uri) }
                selectedCaptureId = imported.captureId
                mutableUiState.value = mutableUiState.value.copy(
                    importedScreenshot = imported,
                    imageNotice = "Đã lưu bản sao ảnh gốc trong vùng dữ liệu riêng của ứng dụng. Thời điểm ghi nhận là lúc nhập ảnh; thời điểm chụp gốc không xác định.",
                )
            } catch (_: CancellationException) {
                throw CancellationException("Image import was cancelled")
            } catch (_: Exception) {
                mutableUiState.value = mutableUiState.value.copy(
                    imageNotice = "Không thể nhập ảnh này. Hãy chọn PNG, JPEG hoặc WebP hợp lệ, tối đa 15 MiB.",
                )
            } finally {
                mutableUiState.value = mutableUiState.value.copy(isBusy = false, isImportingImage = false)
            }
        }
    }

    fun analyzeImportedImage() {
        val profileId = activeProfileId ?: return
        val captureId = selectedCaptureId ?: return
        if (mutableUiState.value.fixedModel == null) return
        val client = imageAnalysisClient ?: return
        if (!mutableUiState.value.canLoadModels || mutableUiState.value.isBusy || mutableUiState.value.isLoadingModels) return
        scope.launch {
            mutableUiState.value = mutableUiState.value.copy(isBusy = true, isAnalyzingImage = true, analysisResult = null, imageNotice = null)
            try {
                val result = withContext(ioDispatcher) { runInterruptible { client.analyze(profileId, captureId) } }
                mutableUiState.value = mutableUiState.value.copy(analysisResult = result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ImageAnalysisFailure) {
                mutableUiState.value = mutableUiState.value.copy(imageNotice = safeAnalysisMessage(failure))
            } catch (_: Exception) {
                mutableUiState.value = mutableUiState.value.copy(imageNotice = "Không thể hoàn tất phân tích ảnh. Bạn có thể thử lại.")
            } finally {
                mutableUiState.value = mutableUiState.value.copy(isBusy = false, isAnalyzingImage = false)
            }
        }
    }

    fun signOut() {
        val profileId = activeProfileId ?: return
        runOperation {
            val revoked = withContext(ioDispatcher) { tokenProvider.signOut(profileId) }
            activeProfileId = null
            mutableUiState.value = AuthProbeUiState(
                isInitializing = false,
                hasPendingRegistration = withContext(NonCancellable + ioDispatcher) { authRepository.hasPendingRegistration() },
                notice = if (revoked) {
                    "Đã xóa dữ liệu đăng nhập trên thiết bị và xác nhận thu hồi từ xa."
                } else {
                    "Đã xóa dữ liệu đăng nhập trên thiết bị; chưa xác nhận thu hồi từ xa."
                },
            )
            withContext(ioDispatcher) { activeProfileIndex.clear() }
        }
    }

    fun cancelSignIn() {
        val job = activeSignInJob ?: return
        callbackListenerFactory.cancelActive()
        job.cancel(CancellationException("Sign-in was cancelled by the user"))
    }

    private fun runOperation(signIn: Boolean = false, action: suspend () -> Unit) {
        if (mutableUiState.value.isBusy || mutableUiState.value.isInitializing || mutableUiState.value.isLoadingModels) return
        scope.launch {
            val job = currentCoroutineContext()[Job]
            if (signIn) activeSignInJob = job
            mutableUiState.value = mutableUiState.value.copy(isBusy = true, isSigningIn = signIn, notice = null)
            try {
                action()
            } catch (cancelled: CancellationException) {
                if (signIn) {
                    val hasPending = withContext(NonCancellable + ioDispatcher) { authRepository.hasPendingRegistration() }
                    mutableUiState.value = mutableUiState.value.copy(
                        hasPendingRegistration = hasPending,
                        notice = "Đã hủy quá trình đăng nhập. Có thể tiếp tục đăng ký nếu bước trước chưa hoàn tất.",
                    )
                } else {
                    throw cancelled
                }
            } catch (error: Exception) {
                if (signIn) runCatching { Log.w("DFScanSkinAuth", "Sign-in failed: ${error::class.java.simpleName}") }
                val pending = if (signIn) runCatching { withContext(NonCancellable + ioDispatcher) { authRepository.hasPendingRegistration() } }.getOrDefault(mutableUiState.value.hasPendingRegistration) else mutableUiState.value.hasPendingRegistration
                mutableUiState.value = mutableUiState.value.copy(
                    hasPendingRegistration = pending,
                    notice = userMessage(error),
                )
            } finally {
                if (signIn) activeSignInJob = null
                mutableUiState.value = mutableUiState.value.copy(isBusy = false, isSigningIn = false)
            }
        }
    }

    private suspend fun loadModels(profileId: String) {
        mutableUiState.value = mutableUiState.value.copy(isLoadingModels = true)
        try {
            val resolution = withTimeoutOrNull(MODEL_REQUEST_TIMEOUT_MS) {
                withContext(ioDispatcher) { modelRepository.resolveFixedModel(profileId) }
            } ?: throw IOException("Model catalog request timed out")
            mutableUiState.value = mutableUiState.value.copy(
                fixedModel = resolution.model.takeIf { resolution.isAvailable },
                hasPlanUsePermission = mutableUiState.value.hasPlanUsePermission && resolution.error != FixedModelError.NOT_ENTITLED,
                canLoadModels = mutableUiState.value.canLoadModels && resolution.error != FixedModelError.NOT_ENTITLED,
                notice = when (resolution.error) {
                    FixedModelError.NOT_ENTITLED -> "Tài khoản chưa cấp quyền dùng gói ChatGPT. Hãy kết nối lại."
                    FixedModelError.MISSING -> "Chưa tìm được mục GPT 5.6 khớp trong danh sách model trả về. Chưa thể phân tích ảnh."
                    FixedModelError.AMBIGUOUS -> "Danh sách tài khoản có nhiều mục GPT 5.6 nên chưa xác định được model cần dùng."
                    null -> "GPT 5.6 đã sẵn sàng. Ứng dụng luôn dùng model này để phân tích."
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val latestCredentials = runCatching { withContext(ioDispatcher) { secretStore.read(profileId) } }.getOrNull()
            mutableUiState.value = mutableUiState.value.copy(
                hasPlanUsePermission = latestCredentials?.let { CHATGPT_DIRECT_SCOPE in it.grantedScopes } ?: false,
                canLoadModels = latestCredentials?.let(::canRequestModels) == true,
                fixedModel = null,
                notice = when (error) {
                    is ReauthenticationRequired -> "Hồ sơ cần được đăng nhập lại trước khi tải model."
                    is PlanUseNotAuthorized -> "Quyền dùng gói ChatGPT đã bị thu hồi. Kết nối lại để xem lại quyền."
                    else -> "Không tải được danh sách model. Kiểm tra kết nối hoặc quyền dùng gói rồi thử lại."
                },
            )
        } finally {
            mutableUiState.value = mutableUiState.value.copy(isLoadingModels = false)
        }
    }

    private fun readCommittedProfile(profileId: String): CredentialSet {
        logAuthStage("active_profile_index_write_started")
        activeProfileIndex.write(profileId)
        logAuthStage("active_profile_index_write_completed")
        logAuthStage("credential_readback_started")
        val credentials = secretStore.read(profileId) ?: throw IOException("Saved profile is unavailable")
        logAuthStage("credential_readback_completed")
        return credentials
    }

    private fun signIn(selectedProfileId: String?, resumePendingRegistration: Boolean): AuthorizationResult =
        signInOperation?.invoke(selectedProfileId, resumePendingRegistration)
            ?: authRepository.signIn(selectedProfileId, resumePendingRegistration, AUTHORIZATION_CALLBACK_TIMEOUT_SECONDS)

    private fun canRequestModels(credentials: CredentialSet): Boolean =
        CHATGPT_DIRECT_SCOPE in credentials.grantedScopes &&
            credentials.accessToken != null && credentials.expiresAtEpochSeconds != null &&
            (credentials.expiresAtEpochSeconds > System.currentTimeMillis() / 1_000 || credentials.refreshToken != null)

    private fun safeAnalysisMessage(failure: ImageAnalysisFailure): String = when (failure) {
        is InvalidCapture -> "Ảnh đã lưu không còn hợp lệ. Hãy nhập lại ảnh."
        is FixedModelUnavailable -> when (failure.reason) {
            FixedModelError.NOT_ENTITLED -> "Tài khoản chưa cấp quyền dùng gói ChatGPT. Hãy kết nối lại."
            FixedModelError.MISSING -> "Chưa tìm được mục GPT 5.6 khớp trong danh sách model trả về. Hãy kiểm tra lại danh sách."
            FixedModelError.AMBIGUOUS -> "Chưa xác định được duy nhất GPT 5.6 trong danh sách tài khoản."
        }
        is AnalysisNetworkFailure -> "Không kết nối được dịch vụ phân tích. Kiểm tra mạng rồi thử lại."
        is AnalysisHttpFailure -> when (failure.status) {
            401 -> "Phiên tài khoản cần được kết nối lại trước khi phân tích."
            403 -> "Tài khoản hiện không được phép phân tích ảnh."
            429 -> "Dịch vụ từ chối yêu cầu do giới hạn sử dụng. Hãy thử lại sau."
            else -> "Dịch vụ chưa thể phân tích ảnh (HTTP ${failure.status})."
        }
        is AnalysisIncomplete, is AnalysisInvalidOutput -> "Phản hồi phân tích chưa hoàn chỉnh hoặc không đọc được. Không có kết quả nào được xác nhận."
        else -> "Không thể hoàn tất phân tích ảnh. Bạn có thể thử lại."
    }

    private fun userMessage(error: Exception): String = when (error) {
        is SecureStorageUnavailable -> "Kho lưu phiên Android không giải mã được dữ liệu. Với BlueStacks, hãy thử instance Android 13 hoặc Android 11. Phiên đăng nhập chưa thể dùng trên instance hiện tại."
        AuthorizationFailure.StateMismatch -> "Phản hồi đăng nhập không khớp. Hãy thử kết nối lại."
        AuthorizationFailure.ConsentDeclined -> "Bạn đã từ chối đăng nhập hoặc quyền sử dụng gói."
        AuthorizationFailure.RegistrationIncomplete -> "Đăng ký chưa hoàn tất. Có thể thử lại bước đăng ký đang chờ."
        AuthorizationFailure.ClientMismatch, AuthorizationFailure.IdentityMismatch -> "Tài khoản trả về không khớp với hồ sơ đang chọn. Dữ liệu hiện có được giữ nguyên."
        AuthorizationFailure.NoPendingRegistration -> "Không có bước đăng ký đang chờ để tiếp tục."
        AuthorizationFailure.InvalidCallback -> "Phản hồi từ trình duyệt không đầy đủ. Hãy thử kết nối lại."
        is AuthorizationCallbackTimeout -> "Đã hết 10 phút chờ trình duyệt. Hãy bắt đầu lại đăng nhập hoặc đăng ký đang chờ trong ứng dụng để tạo phiên mới; không tải lại trang 127.0.0.1 cũ."
        is java.net.SocketTimeoutException -> "Máy chủ đăng nhập chưa phản hồi kịp. Hãy thử kết nối lại."
        is java.net.UnknownHostException, is java.net.ConnectException, is javax.net.ssl.SSLException -> "Không kết nối được máy chủ đăng nhập. Kiểm tra mạng BlueStacks rồi thử lại."
        is OAuthProtocolException -> "Không thể hoàn tất kết nối ChatGPT. Vui lòng thử lại sau."
        is ReauthenticationRequired -> "Hồ sơ cần được đăng nhập lại."
        is PlanUseNotAuthorized -> "Tài khoản chưa cấp quyền sử dụng gói ChatGPT."
        is InvalidPlanGrant -> "Tài khoản chưa cấp thông tin phiên hợp lệ cho quyền dùng gói."
        else -> "Thao tác chưa hoàn tất. Dữ liệu đăng nhập hiện có được giữ nguyên."
    }

    private fun logAuthStage(stage: String) {
        runCatching { Log.d("DFScanSkinAuth", stage) }
    }

    private companion object {
        const val MODEL_REQUEST_TIMEOUT_MS = 30_000L
    }
}

data class AuthProbeUiState(
    val isInitializing: Boolean = true,
    val isBusy: Boolean = false,
    val isLoadingModels: Boolean = false,
    val isSigningIn: Boolean = false,
    val hasVerifiedIdentity: Boolean = false,
    val hasPlanUsePermission: Boolean = false,
    val canLoadModels: Boolean = false,
    val hasPendingRegistration: Boolean = false,
    val fixedModel: AvailableModel? = null,
    val notice: String? = null,
    val isImportingImage: Boolean = false,
    val isAnalyzingImage: Boolean = false,
    val importedScreenshot: ImportedScreenshot? = null,
    val analysisResult: SingleImageAnalysisResult? = null,
    val imageNotice: String? = null,
)

/** The active record contains only the opaque, non-secret profile ID; tokens stay in SecretStore. */
interface ActiveProfileIndex {
    fun read(): String?
    fun write(profileId: String)
    fun clear()
}
