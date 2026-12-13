package vn.dfscanskin.app.data.storage

import java.io.File

/** Describes one app-owned image and the evidence retained with it. */
data class CaptureManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val captureId: String,
    val runId: String?,
    val watchItemId: String?,
    val source: String,
    val imageFileName: String,
    val imageSha256: String,
    val imageSizeBytes: Long,
    val capturedAtUtc: String,
    val capturedElapsedMs: Long?,
    val bootSessionId: String?,
    val width: Int?,
    val height: Int?,
    val orientationDegrees: Int?,
    val pageId: String?,
    val viewportId: String?,
    val sequence: Int?,
    val pairedCaptureId: String?,
    val sourceUriForDisplay: String?,
    val metadata: Map<String, String> = emptyMap(),
    val processingState: ProcessingState = ProcessingState.PENDING,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

enum class ProcessingState { PENDING, COMPLETE, DELETING }

/** A manifest safe to expose in a redacted export; never includes image bytes or source URIs. */
data class RedactedCaptureManifest(
    val schemaVersion: Int,
    val captureId: String,
    val runId: String?,
    val watchItemId: String?,
    val capturedAtUtc: String,
    val capturedElapsedMs: Long?,
    val bootSessionId: String?,
    val width: Int?,
    val height: Int?,
    val orientationDegrees: Int?,
    val pageId: String?,
    val viewportId: String?,
    val sequence: Int?,
    val pairedCaptureId: String?,
    val metadata: Map<String, String> = emptyMap(),
)

interface AtomicFileStore {
    fun write(file: File, bytes: ByteArray)
    fun read(file: File): ByteArray?
    fun delete(file: File)
    fun files(directory: File): List<File>
}

interface CaptureRepository {
    fun save(image: ByteArray, manifest: CaptureManifest): CaptureManifest
    fun get(captureId: String): CaptureManifest?
    fun readImage(captureId: String): ByteArray?
    fun delete(captureId: String)
    fun recover(): RecoveryReport
    fun enforceRetention(maxOwnedImages: Int, activeEvidenceIds: Set<String>): List<String>
    fun exportManifest(captureId: String): RedactedCaptureManifest?
}

/** Optional bounded-retention capability; the established CaptureRepository API stays unchanged. */
interface ByteBoundedCaptureRetention {
    /** Caps aggregate app-owned canonical UUID image bytes, not manifests or total app disk use. */
    fun enforceOwnedImageByteLimit(maxOwnedImageBytes: Long, activeEvidenceIds: Set<String>): ByteRetentionResult
}

enum class ByteRetentionStatus { WITHIN_LIMIT, LIMIT_UNMET_PROTECTED_DATA }

enum class ByteRetentionBlocker {
    ACTIVE_EVIDENCE,
    FUTURE_SCHEMA,
    UNREADABLE_OR_MISMATCHED_MANIFEST,
    INCOMPLETE_CAPTURE,
    IMAGE_INTEGRITY_FAILURE,
    REFERENCED_BY_UNRESOLVED_MANIFEST,
    CLEANUP_FAILED,
}

data class ByteRetentionResult(
    val maxOwnedImageBytes: Long,
    val bytesBefore: Long,
    val bytesAfter: Long,
    val removedCaptureIds: List<String>,
    val removedOrphanImageNames: List<String>,
    val protectedCaptureIds: Map<String, Set<ByteRetentionBlocker>>,
    val status: ByteRetentionStatus,
) {
    val limitMet: Boolean get() = status == ByteRetentionStatus.WITHIN_LIMIT
}

data class RecoveryReport(
    val removedIncompleteIds: List<String>,
    val removedOrphanImageNames: List<String>,
    val removedTemporaryNames: List<String> = emptyList(),
)

/** A complete set is replaced as one encrypted file, so token fields cannot be mixed across refreshes. */
data class CredentialSet(
    val profileId: String,
    val issuedClientId: String,
    val issuer: String,
    val subject: String,
    val grantedScopes: Set<String>,
    val expiresAtEpochSeconds: Long?,
    val idToken: String,
    val accessToken: String?,
    val refreshToken: String?,
    val stableHostId: String,
) {
    override fun toString() = "CredentialSet(profileId=<redacted>, issuedClientId=<redacted>, issuer=<redacted>, subject=<redacted>, grantedScopes=<redacted>, expiresAtEpochSeconds=<redacted>, idToken=<redacted>, accessToken=<redacted>, refreshToken=<redacted>, stableHostId=<redacted>)"
}

interface SecretStore {
    fun replace(profileId: String, credentials: CredentialSet)
    /** Returns null only when no record exists; corrupt or unavailable records throw a generic error. */
    fun read(profileId: String): CredentialSet?
    fun delete(profileId: String)
}

class SecureStorageUnavailable(cause: Throwable) : Exception("Android secure storage cannot restore encrypted records", cause)

interface ProfileRefreshLock {
    fun <T> withProfileLock(profileId: String, action: () -> T): T
}
