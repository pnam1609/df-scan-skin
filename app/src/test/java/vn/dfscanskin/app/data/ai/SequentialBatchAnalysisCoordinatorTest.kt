package vn.dfscanskin.app.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.data.storage.CaptureRepository
import vn.dfscanskin.app.data.storage.RecoveryReport
import vn.dfscanskin.app.data.storage.RedactedCaptureManifest

class SequentialBatchAnalysisCoordinatorTest {
    @Test
    fun completedAndFailedItemsKeepTheirCaptureAssociationAndContinue() {
        val calls = mutableListOf<String>()
        val coordinator = coordinator(listOf("a", "b", "c")) { _, captureId ->
            calls += captureId
            if (captureId == "b") throw AnalysisInvalidOutput()
            result(captureId)
        }

        val summary = coordinator.analyze("profile", listOf("a", "b", "c"))

        assertEquals(listOf("a", "b", "c"), calls)
        assertEquals(listOf("a", "b", "c"), summary.items.map { it.captureId })
        assertEquals(listOf(BatchItemState.COMPLETED, BatchItemState.FAILED, BatchItemState.COMPLETED), summary.items.map { it.state })
        assertEquals("a", summary.items[0].result?.captureId)
        assertEquals("invalid_output", summary.items[1].failureCode)
        assertEquals(BatchCoverage.PARTIAL, summary.coverage)
        assertEquals(3, summary.requestCount)
    }

    @Test
    fun usageLimitPausesTheBatchAndDoesNotSubmitRemainingCaptures() {
        val calls = mutableListOf<String>()
        val coordinator = coordinator(listOf("a", "b", "c")) { _, captureId ->
            calls += captureId
            if (captureId == "b") throw AnalysisHttpFailure(429, "subscription_sharing_usage_limit_exceeded")
            result(captureId)
        }

        val summary = coordinator.analyze("profile", listOf("a", "b", "c"))

        assertEquals(listOf("a", "b"), calls)
        assertEquals(BatchStopReason.USAGE_LIMIT, summary.stopReason)
        assertEquals(BatchCoverage.QUOTA_PAUSED, summary.coverage)
        assertEquals(BatchItemState.NOT_SUBMITTED, summary.items[2].state)
        assertEquals("usage_limit", summary.items[2].failureCode)
        assertEquals(2, summary.requestCount)
    }

    @Test
    fun requestCountBudgetIncludesTheOneAllowedDefiniteHttpRetry() {
        val calls = mutableListOf<String>()
        val coordinator = coordinator(
            listOf("a", "b"),
            limits = BatchAnalysisLimits(maxRequests = 2, maxTotalImageBytes = 500, maxHttpRetries = 1),
        ) { _, captureId ->
            calls += captureId
            if (captureId == "a") throw AnalysisHttpFailure(503, null)
            result(captureId)
        }

        val summary = coordinator.analyze("profile", listOf("a", "b"))

        assertEquals(listOf("a", "a"), calls)
        assertEquals(2, summary.requestCount)
        assertEquals(200L, summary.requestedImageBytes)
        assertEquals(2, summary.items[0].requestAttempts)
        assertEquals(BatchItemState.FAILED, summary.items[0].state)
        assertEquals("http_503", summary.items[0].failureCode)
        assertEquals(BatchStopReason.REQUEST_BUDGET, summary.stopReason)
        assertEquals(BatchItemState.NOT_SUBMITTED, summary.items[1].state)
    }

    @Test
    fun explicitRetryableServerFailureCanSucceedOnOneRetry() {
        var calls = 0
        var waits = 0
        val clock = TestClock()
        val coordinator = coordinator(listOf("a"), clock = clock, retryWaiter = BatchRetryWaiter { waits++ }) { _, captureId ->
            calls++
            if (calls == 1) throw AnalysisHttpFailure(503, null)
            result(captureId)
        }

        val summary = coordinator.analyze("profile", listOf("a"))

        assertEquals(2, calls)
        assertEquals(1, waits)
        assertEquals(2, summary.items.single().requestAttempts)
        assertEquals(BatchItemState.COMPLETED, summary.items.single().state)
        assertNull(summary.items.single().failureCode)
    }

    @Test
    fun retryCannotExceedAggregateImageByteBudget() {
        val calls = mutableListOf<String>()
        val coordinator = coordinator(
            listOf("a", "b"),
            limits = BatchAnalysisLimits(maxTotalImageBytes = 150, maxHttpRetries = 1),
        ) { _, captureId ->
            calls += captureId
            throw AnalysisHttpFailure(503, null)
        }

        val summary = coordinator.analyze("profile", listOf("a", "b"))

        assertEquals(listOf("a"), calls)
        assertEquals(1, summary.requestCount)
        assertEquals(100L, summary.requestedImageBytes)
        assertEquals(BatchStopReason.BYTE_BUDGET, summary.stopReason)
        assertEquals("byte_budget", summary.items[0].failureCode)
        assertEquals(BatchItemState.NOT_SUBMITTED, summary.items[1].state)
    }

    @Test
    fun ambiguousNetworkFailureIsNotRetried() {
        var calls = 0
        val coordinator = coordinator(listOf("a")) { _, _ ->
            calls++
            throw AnalysisNetworkFailure()
        }

        val summary = coordinator.analyze("profile", listOf("a"))

        assertEquals(1, calls)
        assertEquals(1, summary.requestCount)
        assertEquals("network_failure", summary.items.single().failureCode)
        assertEquals(BatchCoverage.PARTIAL, summary.coverage)
    }

    @Test
    fun imageByteBudgetPreventsSendingTheNextCapture() {
        val calls = mutableListOf<String>()
        val coordinator = coordinator(listOf("a", "b"), limits = BatchAnalysisLimits(maxTotalImageBytes = 150)) { _, captureId ->
            calls += captureId
            result(captureId)
        }

        val summary = coordinator.analyze("profile", listOf("a", "b"))

        assertEquals(listOf("a"), calls)
        assertEquals(100L, summary.requestedImageBytes)
        assertEquals(BatchStopReason.BYTE_BUDGET, summary.stopReason)
        assertEquals("byte_budget", summary.items[1].failureCode)
        assertEquals(BatchItemState.NOT_SUBMITTED, summary.items[1].state)
        assertFalse(summary.coverage == BatchCoverage.COMPLETE)
    }

    @Test
    fun startWindowStopsBeforeOpeningAnotherRequest() {
        val clock = TestClock()
        val calls = mutableListOf<String>()
        val coordinator = coordinator(
            listOf("a", "b"),
            limits = BatchAnalysisLimits(maxStartWindowMillis = 15),
            clock = clock,
        ) { _, captureId ->
            calls += captureId
            clock.advanceMillis(20)
            result(captureId)
        }

        val summary = coordinator.analyze("profile", listOf("a", "b"))

        assertEquals(listOf("a"), calls)
        assertEquals(BatchStopReason.TIME_BUDGET, summary.stopReason)
        assertEquals(BatchItemState.NOT_SUBMITTED, summary.items[1].state)
        assertEquals("time_budget", summary.items[1].failureCode)
    }

    @Test
    fun mismatchedAnalyzerResultCannotBeAcceptedForAnotherCapture() {
        val coordinator = coordinator(listOf("a")) { _, _ -> result("different") }

        val summary = coordinator.analyze("profile", listOf("a"))

        assertEquals(BatchItemState.FAILED, summary.items.single().state)
        assertEquals("invalid_output", summary.items.single().failureCode)
        assertNull(summary.items.single().result)
    }

    @Test
    fun analyzerResultWithAnotherImageHashCannotBeAccepted() {
        val coordinator = coordinator(listOf("a")) { _, _ -> result("a").copy(imageSha256 = "b".repeat(64)) }

        val summary = coordinator.analyze("profile", listOf("a"))

        assertEquals(BatchItemState.FAILED, summary.items.single().state)
        assertEquals("invalid_output", summary.items.single().failureCode)
        assertNull(summary.items.single().result)
    }

    @Test
    fun preInterruptedThreadDoesNotStartAnyRequest() {
        val calls = mutableListOf<String>()
        val coordinator = coordinator(listOf("a", "b")) { _, captureId ->
            calls += captureId
            result(captureId)
        }

        try {
            Thread.currentThread().interrupt()
            val summary = coordinator.analyze("profile", listOf("a", "b"))

            assertTrue(calls.isEmpty())
            assertEquals(BatchStopReason.INTERRUPTED, summary.stopReason)
            assertEquals(listOf(BatchItemState.NOT_SUBMITTED, BatchItemState.NOT_SUBMITTED), summary.items.map { it.state })
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun duplicateCaptureIdsAreRejectedBeforeAnyRequest() {
        var calls = 0
        val coordinator = coordinator(listOf("a")) { _, captureId ->
            calls++
            result(captureId)
        }

        assertThrows(IllegalArgumentException::class.java) { coordinator.analyze("profile", listOf("a", "a")) }
        assertEquals(0, calls)
    }

    @Test
    fun unknownCaptureIsAnExplicitFailureAndDoesNotBlockKnownSibling() {
        val calls = mutableListOf<String>()
        val coordinator = coordinator(listOf("known")) { _, captureId ->
            calls += captureId
            result(captureId)
        }

        val summary = coordinator.analyze("profile", listOf("missing", "known"))

        assertEquals(listOf("known"), calls)
        assertEquals(listOf(BatchItemState.FAILED, BatchItemState.COMPLETED), summary.items.map { it.state })
        assertEquals("invalid_capture", summary.items[0].failureCode)
        assertEquals(BatchCoverage.PARTIAL, summary.coverage)
        assertTrue(summary.items[1].result != null)
    }

    private fun coordinator(
        captureIds: List<String>,
        limits: BatchAnalysisLimits = BatchAnalysisLimits(),
        clock: TestClock = TestClock(),
        retryWaiter: BatchRetryWaiter = BatchRetryWaiter { },
        analyze: (String, String) -> SingleImageAnalysisResult,
    ) = SequentialBatchAnalysisCoordinator(
        Captures(captureIds.associateWith { manifest(it) }),
        CaptureImageAnalyzer(analyze),
        limits,
        clock,
        retryWaiter,
    )

    private fun result(captureId: String) = SingleImageAnalysisResult(
        captureId,
        "a".repeat(64),
        "gpt-5.6-sol",
        null,
        SingleImageExtraction(emptyList()),
    )

    private fun manifest(captureId: String) = CaptureManifest(
        captureId = captureId,
        runId = "run",
        watchItemId = "watch",
        source = "TEST",
        imageFileName = "$captureId.image",
        imageSha256 = "a".repeat(64),
        imageSizeBytes = 100,
        capturedAtUtc = "2026-10-28T00:00:00Z",
        capturedElapsedMs = 1,
        bootSessionId = "boot",
        width = 1,
        height = 1,
        orientationDegrees = 0,
        pageId = "page",
        viewportId = "viewport",
        sequence = 1,
        pairedCaptureId = null,
        sourceUriForDisplay = null,
    )

    private class TestClock : BatchMonotonicClock {
        private var nanos = 0L
        override fun nowNanos() = nanos
        fun advanceMillis(millis: Long) { nanos += millis * 1_000_000 }
    }

    private class Captures(private val manifests: Map<String, CaptureManifest>) : CaptureRepository {
        override fun save(image: ByteArray, manifest: CaptureManifest) = manifest
        override fun get(captureId: String) = manifests[captureId]
        override fun readImage(captureId: String): ByteArray? = null
        override fun delete(captureId: String) = Unit
        override fun recover() = RecoveryReport(emptyList(), emptyList())
        override fun enforceRetention(maxOwnedImages: Int, activeEvidenceIds: Set<String>) = emptyList<String>()
        override fun exportManifest(captureId: String): RedactedCaptureManifest? = null
    }
}
