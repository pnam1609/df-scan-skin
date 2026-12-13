package vn.dfscanskin.app.data.telegram

import vn.dfscanskin.app.data.storage.AtomicFileStore
import vn.dfscanskin.app.data.storage.AtomicFileStoreImpl
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.domain.opportunity.CaptureFreshnessEvaluator
import vn.dfscanskin.app.domain.opportunity.CaptureRefreshEvidence
import vn.dfscanskin.app.domain.opportunity.FreshnessClock
import vn.dfscanskin.app.domain.opportunity.ListingObservation
import vn.dfscanskin.app.domain.opportunity.ListingScreenEvidence
import vn.dfscanskin.app.domain.opportunity.ObservationFreshness
import vn.dfscanskin.app.domain.opportunity.OpportunityDecision
import vn.dfscanskin.app.domain.rules.ListingRuleMatcher
import vn.dfscanskin.app.domain.rules.PriceDisplayFormat
import vn.dfscanskin.app.domain.rules.RuleMatchStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class TelegramOutboxState { PENDING, SENDING, SENT, RETRYABLE_FAILURE, DELIVERY_UNKNOWN, EXPIRED, CANCELLED }
enum class TelegramAttemptState { SENDING, SENT, RETRYABLE_FAILURE, DELIVERY_UNKNOWN }

data class TelegramDeliveryAttempt(
    val number: Int,
    val state: TelegramAttemptState,
    val startedAtUtc: String,
    val renderedPayload: String,
    val outcomeCode: String? = null,
    val messageId: Long? = null,
    val retryAfterSeconds: Long? = null,
    val nextAttemptAtUtc: String? = null,
    val authorizedAfterUnknown: Boolean = false,
)

data class TelegramOutboxEntry(
    val alertId: String,
    val opportunityId: String,
    val destinationRef: String,
    val createdAtUtc: String,
    val state: TelegramOutboxState,
    val attempts: List<TelegramDeliveryAttempt>,
    val failureCode: String? = null,
    val manualResendAuthorized: Boolean = false,
)

interface TelegramOutboxStore {
    fun readAll(): List<TelegramOutboxEntry>
    fun replaceAll(entries: List<TelegramOutboxEntry>)
}

class AtomicTelegramOutboxStore(
    private val file: File,
    private val files: AtomicFileStore = AtomicFileStoreImpl(),
) : TelegramOutboxStore {
    @Synchronized
    override fun readAll(): List<TelegramOutboxEntry> {
        val bytes = files.read(file) ?: return emptyList()
        require(bytes.size <= MAX_FILE_BYTES)
        return try {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(input.readInt() == MAGIC && input.readInt() == FORMAT_VERSION)
                val count = input.readInt().also { require(it in 0..MAX_ENTRIES) }
                val entries = List(count) { readEntry(input) }
                require(input.available() == 0)
                entries.also(::validateEntries)
            }
        } catch (_: Exception) {
            throw IllegalStateException("Telegram outbox record is unavailable or invalid")
        }
    }

    @Synchronized
    override fun replaceAll(entries: List<TelegramOutboxEntry>) {
        validateEntries(entries)
        val bytes = ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(FORMAT_VERSION)
                output.writeInt(entries.size)
                entries.forEach { writeEntry(output, it) }
            }
            buffer.toByteArray()
        }
        require(bytes.size <= MAX_FILE_BYTES)
        files.write(file, bytes)
    }

    private fun writeEntry(output: DataOutputStream, entry: TelegramOutboxEntry) {
        output.writeUTF(entry.alertId)
        output.writeUTF(entry.opportunityId)
        output.writeUTF(entry.destinationRef)
        output.writeUTF(entry.createdAtUtc)
        output.writeUTF(entry.state.name)
        output.writeNullable(entry.failureCode)
        output.writeBoolean(entry.manualResendAuthorized)
        output.writeInt(entry.attempts.size)
        entry.attempts.forEach { attempt ->
            output.writeInt(attempt.number)
            output.writeUTF(attempt.state.name)
            output.writeUTF(attempt.startedAtUtc)
            output.writeUTF(attempt.renderedPayload)
            output.writeNullable(attempt.outcomeCode)
            output.writeBoolean(attempt.messageId != null)
            attempt.messageId?.let(output::writeLong)
            output.writeBoolean(attempt.retryAfterSeconds != null)
            attempt.retryAfterSeconds?.let(output::writeLong)
            output.writeNullable(attempt.nextAttemptAtUtc)
            output.writeBoolean(attempt.authorizedAfterUnknown)
        }
    }

    private fun readEntry(input: DataInputStream): TelegramOutboxEntry {
        val alertId = input.readUTF()
        val opportunityId = input.readUTF()
        val destinationRef = input.readUTF()
        val createdAtUtc = input.readUTF()
        val state = TelegramOutboxState.valueOf(input.readUTF())
        val failureCode = input.readNullable()
        val manualResendAuthorized = input.readBoolean()
        val attemptCount = input.readInt().also { require(it in 0..MAX_ATTEMPTS_PER_ENTRY) }
        val attempts = List(attemptCount) {
            TelegramDeliveryAttempt(
                number = input.readInt(),
                state = TelegramAttemptState.valueOf(input.readUTF()),
                startedAtUtc = input.readUTF(),
                renderedPayload = input.readUTF(),
                outcomeCode = input.readNullable(),
                messageId = if (input.readBoolean()) input.readLong() else null,
                retryAfterSeconds = if (input.readBoolean()) input.readLong() else null,
                nextAttemptAtUtc = input.readNullable(),
                authorizedAfterUnknown = input.readBoolean(),
            )
        }
        return TelegramOutboxEntry(alertId, opportunityId, destinationRef, createdAtUtc, state, attempts, failureCode, manualResendAuthorized)
    }

    private fun validateEntries(entries: List<TelegramOutboxEntry>) {
        require(entries.size <= MAX_ENTRIES)
        require(entries.map(TelegramOutboxEntry::alertId).distinct().size == entries.size)
        entries.forEach { entry ->
            require(entry.alertId.matches(ID_PATTERN) && entry.opportunityId.matches(ID_PATTERN))
            require(entry.destinationRef.matches(DESTINATION_PATTERN))
            Instant.parse(entry.createdAtUtc)
            require(entry.failureCode == null || entry.failureCode.matches(CODE_PATTERN))
            require(entry.attempts.size <= MAX_ATTEMPTS_PER_ENTRY)
            entry.attempts.forEachIndexed { index, attempt ->
                require(attempt.number == index + 1)
                Instant.parse(attempt.startedAtUtc)
                require(attempt.renderedPayload.isNotBlank() && attempt.renderedPayload.codePointCount(0, attempt.renderedPayload.length) <= MAX_MESSAGE_CODE_POINTS)
                require(attempt.outcomeCode == null || attempt.outcomeCode.matches(CODE_PATTERN))
                require(attempt.messageId == null || attempt.messageId > 0L)
                require(attempt.retryAfterSeconds == null || attempt.retryAfterSeconds > 0L)
                attempt.nextAttemptAtUtc?.let(Instant::parse)
            }
            when (entry.state) {
                TelegramOutboxState.SENDING -> require(entry.attempts.lastOrNull()?.state == TelegramAttemptState.SENDING)
                TelegramOutboxState.SENT -> require(entry.attempts.lastOrNull()?.let { it.state == TelegramAttemptState.SENT && it.messageId != null } == true)
                TelegramOutboxState.DELIVERY_UNKNOWN -> require(entry.attempts.lastOrNull()?.state == TelegramAttemptState.DELIVERY_UNKNOWN)
                TelegramOutboxState.RETRYABLE_FAILURE -> require(entry.attempts.lastOrNull()?.state == TelegramAttemptState.RETRYABLE_FAILURE)
                TelegramOutboxState.PENDING, TelegramOutboxState.EXPIRED, TelegramOutboxState.CANCELLED -> Unit
            }
        }
    }

    private fun DataOutputStream.writeNullable(value: String?) {
        writeBoolean(value != null)
        value?.let(::writeUTF)
    }

    private fun DataInputStream.readNullable(): String? = if (readBoolean()) readUTF() else null

    private companion object {
        const val MAGIC = 0x4446544f
        const val FORMAT_VERSION = 1
        const val MAX_FILE_BYTES = 2 * 1024 * 1024
        const val MAX_ENTRIES = 2_000
        const val MAX_ATTEMPTS_PER_ENTRY = 20
        const val MAX_MESSAGE_CODE_POINTS = 4_096
        val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,128}")
        val DESTINATION_PATTERN = Regex("[A-Za-z0-9_-]{1,80}")
        val CODE_PATTERN = Regex("[A-Za-z0-9_.-]{1,80}")
    }
}

data class TelegramOpportunityEvidence(val observation: ListingObservation, val manifest: CaptureManifest)

fun interface TelegramOpportunityEvidenceSource {
    /** Re-resolves the current configured rule and capture evidence for this opportunity immediately before an attempt. */
    fun resolve(opportunityId: String): TelegramOpportunityEvidence?
}

sealed interface TelegramDeliveryResult {
    data object SessionInactive : TelegramDeliveryResult
    data object NotFound : TelegramDeliveryResult
    data object NotDue : TelegramDeliveryResult
    data object ConfigurationUnavailable : TelegramDeliveryResult
    data object EvidenceUnavailable : TelegramDeliveryResult
    data object OpportunityExpired : TelegramDeliveryResult
    data object AttemptLimitReached : TelegramDeliveryResult
    data class Sent(val messageId: Long) : TelegramDeliveryResult
    data class RateLimited(val nextAttemptAtUtc: String?) : TelegramDeliveryResult
    data class Rejected(val safeCode: String) : TelegramDeliveryResult
    data object DeliveryUnknown : TelegramDeliveryResult
}

/** Persists SENDING before the request and treats every ambiguous transport result as DELIVERY_UNKNOWN. */
class TelegramOutboxRepository(
    private val store: TelegramOutboxStore,
    private val config: TelegramDeliveryConfigRepository,
    private val transport: TelegramTextTransport,
    private val evidenceSource: TelegramOpportunityEvidenceSource,
    private val currentClock: () -> FreshnessClock,
    private val freshnessBudgetMillis: () -> Long,
    private val priceDisplayFormat: () -> PriceDisplayFormat,
) {
    @Synchronized
    fun enqueue(opportunityId: String): TelegramOutboxEntry {
        require(opportunityId.matches(ID_PATTERN))
        val now = currentClock().nowUtc.toString()
        val entry = TelegramOutboxEntry(
            alertId = UUID.randomUUID().toString(),
            opportunityId = opportunityId,
            destinationRef = DEFAULT_DESTINATION_REF,
            createdAtUtc = now,
            state = TelegramOutboxState.PENDING,
            attempts = emptyList(),
        )
        store.replaceAll(store.readAll() + entry)
        return entry
    }

    @Synchronized
    fun deliver(alertId: String, monitoringSessionActive: Boolean): TelegramDeliveryResult {
        if (!monitoringSessionActive) return TelegramDeliveryResult.SessionInactive
        val entries = store.readAll().toMutableList()
        val index = entries.indexOfFirst { it.alertId == alertId }
        if (index < 0) return TelegramDeliveryResult.NotFound
        var entry = entries[index]
        if (entry.destinationRef != DEFAULT_DESTINATION_REF || entry.state !in setOf(TelegramOutboxState.PENDING, TelegramOutboxState.RETRYABLE_FAILURE)) {
            return TelegramDeliveryResult.NotDue
        }
        val now = currentClock()
        val lastAttempt = entry.attempts.lastOrNull()
        if (entry.state == TelegramOutboxState.RETRYABLE_FAILURE) {
            val due = lastAttempt?.nextAttemptAtUtc?.let { runCatching { Instant.parse(it) }.getOrNull() }
            if (due == null || now.nowUtc.isBefore(due)) return TelegramDeliveryResult.NotDue
        }
        if (entry.attempts.size >= MAX_DELIVERY_ATTEMPTS) return TelegramDeliveryResult.AttemptLimitReached
        val configSnapshot = config.readValidated() ?: return TelegramDeliveryResult.ConfigurationUnavailable
        val evidence = try {
            evidenceSource.resolve(entry.opportunityId)
        } catch (_: Exception) {
            return TelegramDeliveryResult.EvidenceUnavailable
        } ?: return expire(entries, index, entry)
        val payload = renderIfFresh(evidence, now) ?: return expire(entries, index, entry)
        val attempt = TelegramDeliveryAttempt(
            number = entry.attempts.size + 1,
            state = TelegramAttemptState.SENDING,
            startedAtUtc = now.nowUtc.toString(),
            renderedPayload = payload,
            authorizedAfterUnknown = entry.manualResendAuthorized,
        )
        entry = entry.copy(state = TelegramOutboxState.SENDING, attempts = entry.attempts + attempt, failureCode = null, manualResendAuthorized = false)
        entries[index] = entry
        store.replaceAll(entries)

        val outcome = runCatching { transport.send(configSnapshot.botToken, configSnapshot.chatId, payload) }
            .getOrElse { TelegramSendOutcome.DeliveryUnknown }
        val resolved = applyOutcome(entry, outcome, currentClock().nowUtc)
        entries[index] = resolved.first
        store.replaceAll(entries)
        return resolved.second
    }

    @Synchronized
    fun recoverUncertainSends(): Int {
        val entries = store.readAll().toMutableList()
        var recovered = 0
        entries.indices.forEach { index ->
            val entry = entries[index]
            if (entry.state == TelegramOutboxState.SENDING) {
                val last = requireNotNull(entry.attempts.lastOrNull())
                entries[index] = entry.copy(
                    state = TelegramOutboxState.DELIVERY_UNKNOWN,
                    attempts = entry.attempts.dropLast(1) + last.copy(state = TelegramAttemptState.DELIVERY_UNKNOWN, outcomeCode = "process_interrupted"),
                    failureCode = "process_interrupted",
                )
                recovered++
            }
        }
        if (recovered > 0) store.replaceAll(entries)
        return recovered
    }

    @Synchronized
    fun cancel(alertId: String): Boolean {
        val entries = store.readAll().toMutableList()
        val index = entries.indexOfFirst { it.alertId == alertId }
        if (index < 0 || entries[index].state !in setOf(TelegramOutboxState.PENDING, TelegramOutboxState.RETRYABLE_FAILURE)) return false
        entries[index] = entries[index].copy(state = TelegramOutboxState.CANCELLED, failureCode = "cancelled")
        store.replaceAll(entries)
        return true
    }

    @Synchronized
    fun authorizeResendAfterUnknown(alertId: String): Boolean {
        val entries = store.readAll().toMutableList()
        val index = entries.indexOfFirst { it.alertId == alertId }
        if (index < 0 || entries[index].state != TelegramOutboxState.DELIVERY_UNKNOWN) return false
        entries[index] = entries[index].copy(state = TelegramOutboxState.PENDING, manualResendAuthorized = true, failureCode = null)
        store.replaceAll(entries)
        return true
    }

    @Synchronized
    fun retryAfterConfigurationUpdate(alertId: String): Boolean {
        val entries = store.readAll().toMutableList()
        val index = entries.indexOfFirst { it.alertId == alertId }
        if (index < 0 || entries[index].state != TelegramOutboxState.RETRYABLE_FAILURE) return false
        val lastAttempt = entries[index].attempts.lastOrNull() ?: return false
        if (lastAttempt.nextAttemptAtUtc != null || lastAttempt.retryAfterSeconds != null) return false
        entries[index] = entries[index].copy(state = TelegramOutboxState.PENDING, failureCode = null)
        store.replaceAll(entries)
        return true
    }

    @Synchronized
    fun all(): List<TelegramOutboxEntry> = store.readAll()

    private fun expire(entries: MutableList<TelegramOutboxEntry>, index: Int, entry: TelegramOutboxEntry): TelegramDeliveryResult {
        entries[index] = entry.copy(state = TelegramOutboxState.EXPIRED, failureCode = "opportunity_not_fresh")
        store.replaceAll(entries)
        return TelegramDeliveryResult.OpportunityExpired
    }

    private fun renderIfFresh(evidence: TelegramOpportunityEvidence, clock: FreshnessClock): String? {
        val observation = evidence.observation
        val manifest = evidence.manifest
        if (observation.decision != OpportunityDecision.MATCH || observation.ruleMatch.status != RuleMatchStatus.MATCH) return null
        if (observation.screenEvidence != ListingScreenEvidence.VERIFIED_RESULTS || observation.refreshEvidence != CaptureRefreshEvidence.FRESH_VERIFIED) return null
        if (observation.captureId != manifest.captureId || observation.captureSource != manifest.source || observation.imageSha256 != manifest.imageSha256) return null
        if (observation.runId != manifest.runId || observation.watchItemId != manifest.watchItemId || observation.viewportId != manifest.viewportId) return null
        if (observation.capturedAtUtc != manifest.capturedAtUtc || observation.capturedElapsedMs != manifest.capturedElapsedMs || observation.bootSessionId != manifest.bootSessionId) return null
        if (CaptureFreshnessEvaluator.evaluate(manifest, observation.refreshEvidence, clock, freshnessBudgetMillis()).status != ObservationFreshness.FRESH) return null
        val weapon = observation.rowEvidence.weaponName?.rawText?.takeIf(::isSafeField) ?: return null
        val variant = observation.rowEvidence.skinVariant?.rawText?.takeIf(::isSafeField) ?: return null
        val rawPrice = observation.rowEvidence.priceText?.rawText ?: return null
        val verifiedFormat = priceDisplayFormat()
        if (observation.priceDisplayFormat != verifiedFormat) return null
        val price = ListingRuleMatcher.parsePrice(rawPrice, verifiedFormat) ?: return null
        val observedAt = runCatching { Instant.parse(manifest.capturedAtUtc) }.getOrNull() ?: return null
        val time = OBSERVED_TIME_FORMAT.format(observedAt)
        return "Ph\u00e1t hi\u1ec7n gi\u00e1 \u0111\u1ea1t quy t\u1eafc theo d\u00f5i\nV\u0169 kh\u00ed: $weapon\nBi\u1ebfn th\u1ec3: $variant\nGi\u00e1: $price\nQuan s\u00e1t l\u00fac: $time"
    }

    private fun isSafeField(value: String) = value.isNotBlank() && value.length <= MAX_FIELD_LENGTH &&
        value.codePoints().toArray().none(Character::isISOControl)

    private fun applyOutcome(entry: TelegramOutboxEntry, outcome: TelegramSendOutcome, now: Instant): Pair<TelegramOutboxEntry, TelegramDeliveryResult> {
        val current = requireNotNull(entry.attempts.lastOrNull())
        val resolved = when (outcome) {
            is TelegramSendOutcome.Confirmed -> entry.copy(
                state = TelegramOutboxState.SENT,
                attempts = entry.attempts.dropLast(1) + current.copy(state = TelegramAttemptState.SENT, outcomeCode = "confirmed", messageId = outcome.messageId),
            ) to TelegramDeliveryResult.Sent(outcome.messageId)
            is TelegramSendOutcome.RateLimited -> {
                val seconds = outcome.retryAfterSeconds?.takeIf { it > 0L } ?: rateLimitBackoffSeconds(current.number)
                val next = runCatching { now.plusSeconds(seconds).toString() }.getOrNull()
                entry.copy(
                    state = TelegramOutboxState.RETRYABLE_FAILURE,
                    failureCode = "rate_limited",
                    attempts = entry.attempts.dropLast(1) + current.copy(
                        state = TelegramAttemptState.RETRYABLE_FAILURE,
                        outcomeCode = "rate_limited",
                        retryAfterSeconds = seconds,
                        nextAttemptAtUtc = next,
                    ),
                ) to TelegramDeliveryResult.RateLimited(next)
            }
            is TelegramSendOutcome.Rejected -> {
                val code = "telegram_http_${outcome.httpStatus}"
                entry.copy(
                    state = TelegramOutboxState.RETRYABLE_FAILURE,
                    failureCode = code,
                    attempts = entry.attempts.dropLast(1) + current.copy(state = TelegramAttemptState.RETRYABLE_FAILURE, outcomeCode = code),
                ) to TelegramDeliveryResult.Rejected(code)
            }
            TelegramSendOutcome.DeliveryUnknown -> entry.copy(
                state = TelegramOutboxState.DELIVERY_UNKNOWN,
                failureCode = "delivery_unknown",
                attempts = entry.attempts.dropLast(1) + current.copy(state = TelegramAttemptState.DELIVERY_UNKNOWN, outcomeCode = "delivery_unknown"),
            ) to TelegramDeliveryResult.DeliveryUnknown
        }
        return resolved
    }

    private fun rateLimitBackoffSeconds(attemptNumber: Int) =
        (INITIAL_RATE_LIMIT_BACKOFF_SECONDS * (1L shl (attemptNumber - 1).coerceIn(0, 7))).coerceAtMost(MAX_RATE_LIMIT_BACKOFF_SECONDS)

    private companion object {
        const val DEFAULT_DESTINATION_REF = "primary"
        const val MAX_DELIVERY_ATTEMPTS = 5
        const val MAX_FIELD_LENGTH = 160
        const val INITIAL_RATE_LIMIT_BACKOFF_SECONDS = 15L
        const val MAX_RATE_LIMIT_BACKOFF_SECONDS = 3_600L
        val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,128}")
        val OBSERVED_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Ho_Chi_Minh"))
    }
}
