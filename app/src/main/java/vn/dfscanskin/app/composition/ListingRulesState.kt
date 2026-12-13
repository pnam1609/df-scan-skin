package vn.dfscanskin.app.composition

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import vn.dfscanskin.app.data.storage.AtomicListingRuleStore
import vn.dfscanskin.app.domain.rules.ListingRuleRepository
import vn.dfscanskin.app.domain.rules.ListingRuleSet
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Collections

/** Immutable configuration snapshot for a future scan run. */
data class ListingRuleSnapshot(val ruleSet: ListingRuleSet, val revisionHash: String)

data class ListingRulesUiState(
    val snapshot: ListingRuleSnapshot? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

/** Imports validated user supplied JSON and keeps the active configuration unchanged on failure. */
class ListingRulesState(
    private val store: AtomicListingRuleStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private var initialized = false
    private val mutableState = MutableStateFlow(ListingRulesUiState(isLoading = true))
    val uiState: StateFlow<ListingRulesUiState> = mutableState.asStateFlow()

    suspend fun initialize() = mutex.withLock {
        if (initialized) return@withLock
        mutableState.value = mutableState.value.copy(isLoading = true)
        try {
            val saved = withContext(ioDispatcher) { store.read() }
            mutableState.value = if (saved == null) ListingRulesUiState()
            else ListingRulesUiState(snapshot = validatedSnapshot(saved))
            initialized = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            initialized = true
            mutableState.value = ListingRulesUiState(errorMessage = LOAD_ERROR)
        } finally {
            mutableState.value = mutableState.value.copy(isLoading = false)
        }
    }

    /** Reads, validates, and atomically activates a selected document; read errors are redacted. */
    suspend fun importFrom(readJson: suspend () -> ByteArray) = mutex.withLock {
        mutableState.value = mutableState.value.copy(isLoading = true, errorMessage = null)
        try {
            withContext(ioDispatcher) {
                val bytes = readJson()
                require(bytes.size <= AtomicListingRuleStore.MAX_BYTES)
                val rules = ListingRuleRepository.parseRules(decodeUtf8(bytes))
                store.replace(bytes)
                initialized = true
                mutableState.value = ListingRulesUiState(snapshot = snapshot(rules, bytes))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutableState.value = mutableState.value.copy(errorMessage = IMPORT_ERROR)
        } finally {
            mutableState.value = mutableState.value.copy(isLoading = false)
        }
    }

    suspend fun importJson(bytes: ByteArray) = importFrom { bytes }

    suspend fun removeConfiguration() = mutex.withLock {
        mutableState.value = mutableState.value.copy(isLoading = true, errorMessage = null)
        try {
            withContext(ioDispatcher) {
                store.delete()
                initialized = true
                mutableState.value = ListingRulesUiState()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutableState.value = mutableState.value.copy(errorMessage = REMOVE_ERROR)
        } finally {
            mutableState.value = mutableState.value.copy(isLoading = false)
        }
    }

    fun snapshotForRun(): ListingRuleSnapshot? = mutableState.value.snapshot

    private fun validatedSnapshot(bytes: ByteArray): ListingRuleSnapshot {
        require(bytes.size <= AtomicListingRuleStore.MAX_BYTES)
        val rules = ListingRuleRepository.parseRules(decodeUtf8(bytes))
        return snapshot(rules, bytes)
    }

    private fun snapshot(rules: ListingRuleSet, bytes: ByteArray) = ListingRuleSnapshot(
        ListingRuleSet(rules.version, Collections.unmodifiableList(rules.rules.toList())),
        sha256(bytes),
    )

    private fun decodeUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val LOAD_ERROR = "Không thể đọc cấu hình quy tắc đã lưu. Cấu hình chưa được kích hoạt."
        const val IMPORT_ERROR = "Không thể nhập JSON. Cấu hình hiện tại vẫn được giữ nguyên."
        const val REMOVE_ERROR = "Không thể xóa cấu hình. Cấu hình hiện tại vẫn được giữ nguyên."
    }
}