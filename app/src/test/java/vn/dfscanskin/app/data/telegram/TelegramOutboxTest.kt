package vn.dfscanskin.app.data.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import vn.dfscanskin.app.data.ai.ExtractedListing
import vn.dfscanskin.app.data.ai.NormalizedBounds
import vn.dfscanskin.app.data.ai.ObservedText
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.domain.opportunity.CaptureRefreshEvidence
import vn.dfscanskin.app.domain.opportunity.FreshnessClock
import vn.dfscanskin.app.domain.opportunity.FreshnessEvaluation
import vn.dfscanskin.app.domain.opportunity.ListingObservation
import vn.dfscanskin.app.domain.opportunity.ListingScreenEvidence
import vn.dfscanskin.app.domain.opportunity.ObservationFreshness
import vn.dfscanskin.app.domain.opportunity.OpportunityDecision
import vn.dfscanskin.app.domain.rules.RuleMatchResult
import vn.dfscanskin.app.domain.rules.RuleMatchStatus
import java.time.Instant

class TelegramOutboxTest {
    @Test
    fun queuedIntentIsPersistedBeforeTransportAndConfirmedSendStoresPayloadAndMessageId() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        lateinit var repository: TelegramOutboxRepository
        var observedSending = false
        val transport = TelegramTextTransport { _, _, text ->
            val sending = store.readAll().single()
            observedSending = sending.state == TelegramOutboxState.SENDING && sending.attempts.single().renderedPayload == text
            TelegramSendOutcome.Confirmed(77)
        }
        repository = repository(store, clock, transport)
        val intent = repository.enqueue("opportunity-1")

        val result = repository.deliver(intent.alertId, monitoringSessionActive = true)

        assertTrue(observedSending)
        assertEquals(TelegramDeliveryResult.Sent(77), result)
        val delivered = repository.all().single()
        assertEquals(TelegramOutboxState.SENT, delivered.state)
        assertEquals(77L, delivered.attempts.single().messageId)
        assertTrue(delivered.attempts.single().renderedPayload.contains("Vũ khí: M7"))
        assertTrue(delivered.attempts.single().renderedPayload.contains("Biến thể: Superior | C"))
        assertTrue(delivered.attempts.single().renderedPayload.contains("Giá: 2400"))
        assertTrue(delivered.attempts.single().renderedPayload.contains("Quan sát lúc: 2026-10-28 07:00:00"))
        assertFalse(delivered.attempts.single().renderedPayload.contains("auction"))
        assertFalse(delivered.attempts.single().renderedPayload.contains("timer"))
    }

    @Test
    fun inactiveSessionNeverSendsAndMissingConfigurationLeavesIntentPending() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val noConfig = TelegramDeliveryConfigRepository(MemoryConfigStore(null))
        val repository = TelegramOutboxRepository(store, noConfig, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Confirmed(1) }, Evidence(), clock::read, { 120_000 }, { vn.dfscanskin.app.domain.rules.PriceDisplayFormat.UNFORMATTED_INTEGER })
        val intent = repository.enqueue("opportunity-1")

        assertEquals(TelegramDeliveryResult.SessionInactive, repository.deliver(intent.alertId, monitoringSessionActive = false))
        assertEquals(TelegramDeliveryResult.ConfigurationUnavailable, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(0, sends)
        assertEquals(TelegramOutboxState.PENDING, repository.all().single().state)
    }

    @Test
    fun rateLimitHonorsRetryAfterAndDoesNotSendBeforeDueTime() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ ->
            sends++
            if (sends == 1) {
                clock.advanceSeconds(15)
                TelegramSendOutcome.RateLimited(60)
            } else TelegramSendOutcome.Confirmed(78)
        })
        val intent = repository.enqueue("opportunity-1")

        val first = repository.deliver(intent.alertId, monitoringSessionActive = true)
        assertTrue(first is TelegramDeliveryResult.RateLimited)
        val retryAt = (first as TelegramDeliveryResult.RateLimited).nextAttemptAtUtc
        assertEquals(clock.read().nowUtc.plusSeconds(60).toString(), retryAt)
        assertEquals(60L, repository.all().single().attempts.single().retryAfterSeconds)
        assertEquals(TelegramDeliveryResult.NotDue, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertFalse(repository.retryAfterConfigurationUpdate(intent.alertId))
        clock.advanceSeconds(59)
        assertEquals(TelegramDeliveryResult.NotDue, repository.deliver(intent.alertId, monitoringSessionActive = true))
        clock.advanceSeconds(1)
        assertEquals(TelegramDeliveryResult.Sent(78), repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(retryAt, repository.all().single().attempts.first().nextAttemptAtUtc)
        assertEquals(2, sends)
    }

    @Test
    fun retryAfterOutsideInstantRangeRemainsNotDueAndCannotBeOverriddenByConfigurationUpdate() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ ->
            sends++
            TelegramSendOutcome.RateLimited(Long.MAX_VALUE)
        })
        val intent = repository.enqueue("opportunity-1")

        val first = repository.deliver(intent.alertId, monitoringSessionActive = true)

        assertEquals(TelegramDeliveryResult.RateLimited(null), first)
        assertEquals(Long.MAX_VALUE, repository.all().single().attempts.single().retryAfterSeconds)
        assertEquals(TelegramDeliveryResult.NotDue, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertFalse(repository.retryAfterConfigurationUpdate(intent.alertId))
        assertEquals(1, sends)
    }

    @Test
    fun staleOrUnverifiedOpportunityExpiresWithoutNetworkSend() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val staleSource = Evidence()
        clock.advanceSeconds(180)
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Confirmed(1) }, staleSource)
        val intent = repository.enqueue("opportunity-1")

        assertEquals(TelegramDeliveryResult.OpportunityExpired, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(TelegramOutboxState.EXPIRED, repository.all().single().state)
        assertEquals(0, sends)
    }

    @Test
    fun unavailableEvidenceDoesNotExpireOrSendTheIntent() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = TelegramOutboxRepository(
            store, config(), TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Confirmed(1) },
            TelegramOpportunityEvidenceSource { throw IllegalStateException("private evidence store error") }, clock::read, { 120_000 },
            { vn.dfscanskin.app.domain.rules.PriceDisplayFormat.UNFORMATTED_INTEGER },
        )
        val intent = repository.enqueue("opportunity-1")

        assertEquals(TelegramDeliveryResult.EvidenceUnavailable, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(TelegramOutboxState.PENDING, repository.all().single().state)
        assertEquals(0, sends)
    }

    @Test
    fun ambiguousDeliveryIsNeverRetriedWithoutExplicitUserChoice() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.DeliveryUnknown })
        val intent = repository.enqueue("opportunity-1")

        assertEquals(TelegramDeliveryResult.DeliveryUnknown, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(TelegramOutboxState.DELIVERY_UNKNOWN, repository.all().single().state)
        assertEquals(TelegramDeliveryResult.NotDue, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(1, sends)
        assertTrue(repository.authorizeResendAfterUnknown(intent.alertId))
        assertEquals(TelegramDeliveryResult.DeliveryUnknown, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(2, sends)
        assertTrue(repository.all().single().attempts.last().authorizedAfterUnknown)
    }

    @Test
    fun startupRecoveryChangesSendingToUnknownWithoutAutomaticResend() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> throw AssertionError("must not send") })
        val intent = repository.enqueue("opportunity-1")
        store.replaceAll(
            listOf(intent.copy(
                state = TelegramOutboxState.SENDING,
                attempts = listOf(TelegramDeliveryAttempt(1, TelegramAttemptState.SENDING, clock.read().nowUtc.toString(), "persisted text")),
            )),
        )

        assertEquals(1, repository.recoverUncertainSends())
        assertEquals(TelegramOutboxState.DELIVERY_UNKNOWN, repository.all().single().state)
        assertEquals("process_interrupted", repository.all().single().attempts.single().outcomeCode)
        assertEquals(TelegramDeliveryResult.NotDue, repository.deliver(intent.alertId, monitoringSessionActive = true))
    }

    @Test
    fun failedPersistBeforeNetworkPreventsSend() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Confirmed(1) })
        val intent = repository.enqueue("opportunity-1")
        store.failOnState = TelegramOutboxState.SENDING

        assertThrows(IllegalStateException::class.java) { repository.deliver(intent.alertId, monitoringSessionActive = true) }
        assertEquals(0, sends)
        assertEquals(TelegramOutboxState.PENDING, store.readAll().single().state)
    }

    @Test
    fun failedPersistAfterRemoteSendLeavesRecoverableUnknownInsteadOfPending() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Confirmed(1) })
        val intent = repository.enqueue("opportunity-1")
        store.failOnState = TelegramOutboxState.SENT

        assertThrows(IllegalStateException::class.java) { repository.deliver(intent.alertId, monitoringSessionActive = true) }
        assertEquals(1, sends)
        assertEquals(TelegramOutboxState.SENDING, store.readAll().single().state)
        assertEquals(1, repository.recoverUncertainSends())
        assertEquals(TelegramOutboxState.DELIVERY_UNKNOWN, repository.all().single().state)
    }

    @Test
    fun queuedCancellationStopsFutureSendButCannotCancelSendingState() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Confirmed(1) })
        val queued = repository.enqueue("opportunity-1")

        assertTrue(repository.cancel(queued.alertId))
        assertEquals(TelegramDeliveryResult.NotDue, repository.deliver(queued.alertId, monitoringSessionActive = true))
        assertEquals(0, sends)

        val sending = repository.enqueue("opportunity-2")
        store.replaceAll(store.readAll() + sending.copy(
            alertId = "sending-alert",
            state = TelegramOutboxState.SENDING,
            attempts = listOf(TelegramDeliveryAttempt(1, TelegramAttemptState.SENDING, clock.read().nowUtc.toString(), "payload")),
        ))
        assertFalse(repository.cancel("sending-alert"))
    }

    @Test
    fun invalidPriceOrMismatchedCaptureEvidenceCannotBeSent() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val source = Evidence().apply { invalidPrice = true }
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Confirmed(1) }, source)
        val intent = repository.enqueue("opportunity-1")

        assertEquals(TelegramDeliveryResult.OpportunityExpired, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(0, sends)
        assertEquals(TelegramOutboxState.EXPIRED, repository.all().single().state)
    }

    @Test
    fun definiteRejectionRequiresConfigurationUpdateBeforeRetry() {
        val store = MemoryOutboxStore()
        val clock = TestClock()
        var sends = 0
        val repository = repository(store, clock, TelegramTextTransport { _, _, _ -> sends++; TelegramSendOutcome.Rejected(401, 401) })
        val intent = repository.enqueue("opportunity-1")

        assertEquals(TelegramDeliveryResult.Rejected("telegram_http_401"), repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(TelegramDeliveryResult.NotDue, repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertTrue(repository.retryAfterConfigurationUpdate(intent.alertId))
        assertEquals(TelegramDeliveryResult.Rejected("telegram_http_401"), repository.deliver(intent.alertId, monitoringSessionActive = true))
        assertEquals(2, sends)
    }

    private fun repository(
        store: MemoryOutboxStore,
        clock: TestClock,
        transport: TelegramTextTransport,
        evidence: Evidence = Evidence(),
    ) = TelegramOutboxRepository(store, config(), transport, evidence, clock::read, { 120_000 }, { vn.dfscanskin.app.domain.rules.PriceDisplayFormat.UNFORMATTED_INTEGER })

    private fun config() = TelegramDeliveryConfigRepository(MemoryConfigStore(TelegramDeliveryConfig("123456789:abcdefghijklmnopqrstuvwxyz_ABC-123", "123456")))

    private class MemoryConfigStore(private var value: TelegramDeliveryConfig?) : TelegramDeliveryConfigStore {
        override fun replace(botToken: String, chatId: String) { value = TelegramDeliveryConfig(botToken, chatId) }
        override fun read() = value
        override fun delete() { value = null }
    }

    private class MemoryOutboxStore : TelegramOutboxStore {
        private var entries = emptyList<TelegramOutboxEntry>()
        var failOnState: TelegramOutboxState? = null
        override fun readAll() = entries.toList()
        override fun replaceAll(entries: List<TelegramOutboxEntry>) {
            if (entries.any { it.state == failOnState }) throw IllegalStateException("simulated outbox persistence failure")
            this.entries = entries.toList()
        }
    }

    private class TestClock : () -> FreshnessClock {
        private var utc = Instant.parse("2026-10-28T00:00:30Z")
        private var elapsed = 30_500L
        fun read() = FreshnessClock(utc, elapsed, "boot", wallClockTrusted = true)
        override fun invoke() = read()
        fun advanceSeconds(seconds: Long) {
            utc = utc.plusSeconds(seconds)
            elapsed += seconds * 1_000
        }
    }

    private class Evidence : TelegramOpportunityEvidenceSource {
        var invalidPrice = false
        private val manifest = manifest()
        private val observation = observation(manifest)

        override fun resolve(opportunityId: String): TelegramOpportunityEvidence? = if (opportunityId == "opportunity-1" || opportunityId == "opportunity-2") {
            TelegramOpportunityEvidence(if (invalidPrice) observation.copy(rowEvidence = listing("2.4k")) else observation, manifest)
        } else null

        private fun manifest() = CaptureManifest(
            captureId = "capture-1", runId = "run-1", watchItemId = "watch-1", source = "GAME_MARKET_CAPTURE",
            imageFileName = "capture-1.image", imageSha256 = "a".repeat(64), imageSizeBytes = 100,
            capturedAtUtc = "2026-10-28T00:00:00Z", capturedElapsedMs = 500, bootSessionId = "boot",
            width = 1280, height = 720, orientationDegrees = 0, pageId = "page", viewportId = "viewport",
            sequence = 1, pairedCaptureId = null, sourceUriForDisplay = null,
        )

        private fun observation(manifest: CaptureManifest) = ListingObservation(
            observationId = "observation-1", runId = manifest.runId, watchItemId = manifest.watchItemId,
            captureId = manifest.captureId, captureSource = manifest.source, imageSha256 = manifest.imageSha256,
            viewportId = manifest.viewportId, rowIndex = 0, rowEvidence = listing("2400"),
            capturedAtUtc = manifest.capturedAtUtc, capturedElapsedMs = manifest.capturedElapsedMs,
            bootSessionId = manifest.bootSessionId, refreshEvidence = CaptureRefreshEvidence.FRESH_VERIFIED,
            screenEvidence = ListingScreenEvidence.VERIFIED_RESULTS,
            freshness = FreshnessEvaluation(ObservationFreshness.FRESH, "fresh"),
            decision = OpportunityDecision.MATCH,
            ruleMatch = RuleMatchResult(RuleMatchStatus.MATCH, "m7-c", "matched"),
            priceDisplayFormat = vn.dfscanskin.app.domain.rules.PriceDisplayFormat.UNFORMATTED_INTEGER,
        )

        private fun listing(price: String) = ExtractedListing(
            bounds = NormalizedBounds(0.1, 0.2, 0.7, 0.2),
            weaponName = ObservedText("M7", null),
            skinVariant = ObservedText("Superior | C", null),
            tierLabel = null,
            priceText = ObservedText(price, null),
        )
    }
}
