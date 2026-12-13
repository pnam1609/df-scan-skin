package vn.dfscanskin.app.composition

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import vn.dfscanskin.app.data.ai.ModelRepository
import vn.dfscanskin.app.data.ai.ModelCatalogDiagnosticStore
import vn.dfscanskin.app.data.ai.SingleImageAnalysisClient
import vn.dfscanskin.app.data.auth.ChatGptAuthRepository
import vn.dfscanskin.app.data.auth.ProfileTokenProvider
import vn.dfscanskin.app.data.auth.SystemBrowser
import vn.dfscanskin.app.data.auth.UrlConnectionTransport
import vn.dfscanskin.app.data.storage.EncryptedSecretStore
import vn.dfscanskin.app.data.storage.FileCaptureRepository
import vn.dfscanskin.app.data.storage.InMemoryProfileRefreshLock
import vn.dfscanskin.app.data.storage.SecretStore
import vn.dfscanskin.app.data.storage.AndroidKeystoreCipher
import vn.dfscanskin.app.data.storage.AtomicFileStoreImpl
import vn.dfscanskin.app.data.storage.AtomicListingRuleStore
import vn.dfscanskin.app.data.telegram.EncryptedTelegramDeliveryConfigStore
import vn.dfscanskin.app.data.telegram.TelegramBotApiTextTransport
import vn.dfscanskin.app.data.telegram.TelegramDeliveryConfigRepository
import vn.dfscanskin.app.data.telegram.TelegramTestMessageSender
import vn.dfscanskin.app.platform.auth.AndroidPendingRegistrationStore
import vn.dfscanskin.app.platform.auth.AndroidStableHostIdStore
import vn.dfscanskin.app.platform.auth.LoopbackCallbackListenerFactory
import vn.dfscanskin.app.data.auth.CallbackListener
import vn.dfscanskin.app.data.auth.CallbackListenerFactory
import vn.dfscanskin.app.data.telegram.TelegramSettingsState
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Creates one app-process graph shared by Activity recreations. */
object DFScanSkinAppGraph {
    @Volatile private var probeState: AuthProbeState? = null
    @Volatile private var rulesState: ListingRulesState? = null
    @Volatile private var telegramSettingsState: TelegramSettingsState? = null

    fun telegramSettings(context: Context): TelegramSettingsState = telegramSettingsState ?: synchronized(this) {
        telegramSettingsState ?: run {
            val appContext = context.applicationContext
            val config = TelegramDeliveryConfigRepository(
                EncryptedTelegramDeliveryConfigStore(
                    File(appContext.noBackupFilesDir, "telegram-delivery-config.bin"),
                    AndroidKeystoreCipher(),
                    AtomicFileStoreImpl(),
                ),
            )
            TelegramSettingsState(config, TelegramTestMessageSender(config, TelegramBotApiTextTransport()))
                .also { telegramSettingsState = it }
        }
    }

    fun listingRules(context: Context): ListingRulesState = rulesState ?: synchronized(this) {
        rulesState ?: ListingRulesState(
            AtomicListingRuleStore(File(context.applicationContext.noBackupFilesDir, "listing-rules.json"), AtomicFileStoreImpl()),
        ).also { rulesState = it }
    }

    fun authProbe(context: Context): AuthProbeState = probeState ?: synchronized(this) {
        probeState ?: create(context.applicationContext).also { probeState = it }
    }

    private fun create(context: Context): AuthProbeState {
        val credentialCipher = AndroidKeystoreCipher()
        val secrets: SecretStore = EncryptedSecretStore(
            File(context.noBackupFilesDir, "credential-records"),
            credentialCipher,
        )
        val transport = UrlConnectionTransport()
        val listeners = CancellableCallbackListenerFactory(LoopbackCallbackListenerFactory())
        val tokenProvider = ProfileTokenProvider(secrets, InMemoryProfileRefreshLock(), transport)
        val catalogDiagnostics = ModelCatalogDiagnosticStore(
            File(context.noBackupFilesDir, "model-catalog-diagnostic.json"), AtomicFileStoreImpl(),
        )
        val models = ModelRepository(tokenProvider, transport, catalogDiagnostics::record)
        val captures = FileCaptureRepository(
            File(context.noBackupFilesDir, "capture-manifests"),
            File(context.noBackupFilesDir, "capture-images"),
        )
        val auth = ChatGptAuthRepository(
            secretStore = secrets,
            hostIdStore = AndroidStableHostIdStore(context),
            pendingRegistrationStore = AndroidPendingRegistrationStore(context),
            listenerFactory = listeners,
            browser = MainThreadSystemBrowser(context),
            transport = transport,
            stageLogger = { stage -> android.util.Log.d("DFScanSkinAuth", stage) },
            prepareSecureStorage = credentialCipher::verifyAvailable,
        )
        return AuthProbeState(
            secretStore = secrets,
            authRepository = auth,
            tokenProvider = tokenProvider,
            modelRepository = models,
            activeProfileIndex = AndroidActiveProfileIndex(context),
            callbackListenerFactory = listeners,
            screenshotRepository = ImportedScreenshotRepository(context.contentResolver, captures),
            imageAnalysisClient = SingleImageAnalysisClient(captures, tokenProvider, models),
        ).also(AuthProbeState::initialize)
    }
}

/** A single non-secret pointer to the active encrypted profile record. */
private class AndroidActiveProfileIndex(context: Context) : ActiveProfileIndex {
    private val file = File(context.noBackupFilesDir, "active-profile-id")
    private val files = AtomicFileStoreImpl()

    @Synchronized
    override fun read(): String? {
        if (!file.exists()) return null
        val value = files.read(file)?.let { String(it, Charsets.US_ASCII) }
            ?: throw IllegalStateException("Active profile index is invalid")
        return value.takeIf { PROFILE_ID.matches(it) }
            ?: throw IllegalStateException("Active profile index is invalid")
    }

    @Synchronized
    override fun write(profileId: String) {
        require(PROFILE_ID.matches(profileId))
        try { files.write(file, profileId.toByteArray(Charsets.US_ASCII)) }
        catch (error: Exception) { throw IllegalStateException("Active profile index could not be saved", error) }
    }

    @Synchronized
    override fun clear() = files.delete(file)

    private companion object { val PROFILE_ID = Regex("[A-Za-z0-9_-]{43}") }
}

/** Waits for the UI thread to launch the browser without blocking it during the callback wait. */
private class MainThreadSystemBrowser(context: Context) : SystemBrowser {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun open(uri: URI) {
        val completed = CountDownLatch(1)
        val failure = AtomicReference<Exception?>(null)
        val action = Runnable {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri.toASCIIString()))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
            } catch (error: Exception) {
                failure.set(error)
            } finally {
                completed.countDown()
            }
        }
        if (!mainHandler.post(action)) throw IllegalStateException("Browser launch could not be scheduled")
        try {
            if (!completed.await(BROWSER_LAUNCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                mainHandler.removeCallbacks(action)
                throw IllegalStateException("Browser launch timed out")
            }
        } catch (interrupted: InterruptedException) {
            mainHandler.removeCallbacks(action)
            Thread.currentThread().interrupt()
            throw IllegalStateException("Browser launch was interrupted", interrupted)
        }
        if (failure.get() != null) throw IllegalStateException("System browser could not be opened")
    }

    private companion object { const val BROWSER_LAUNCH_TIMEOUT_SECONDS = 10L }
}
/** Tracks the blocking callback socket so an explicit UI cancel closes the listener immediately. */
internal class CancellableCallbackListenerFactory(
    private val delegate: CallbackListenerFactory,
) : CallbackListenerFactory {
    private var activeListener: CallbackListener? = null

    @Synchronized
    override fun start(): CallbackListener {
        check(activeListener == null) { "An authorization callback is already active" }
        val listener = delegate.start()
        val closed = AtomicBoolean(false)
        lateinit var tracked: CallbackListener
        tracked = object : CallbackListener {
            override val redirectUri get() = listener.redirectUri
            override fun awaitCallback(timeout: Long, unit: TimeUnit) = listener.awaitCallback(timeout, unit)
            override fun close() {
                if (closed.compareAndSet(false, true)) {
                    listener.close()
                    synchronized(this@CancellableCallbackListenerFactory) {
                        if (activeListener === tracked) activeListener = null
                    }
                }
            }
        }
        activeListener = tracked
        return tracked
    }

    @Synchronized
    fun cancelActive() { activeListener?.close() }
}
