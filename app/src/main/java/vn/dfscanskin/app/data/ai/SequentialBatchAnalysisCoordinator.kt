package vn.dfscanskin.app.data.ai

import vn.dfscanskin.app.data.storage.CaptureRepository

fun interface CaptureImageAnalyzer {
    fun analyze(profileId: String, captureId: String): SingleImageAnalysisResult
}

data class BatchAnalysisLimits(
    val maxRequests: Int = 4,
    val maxTotalImageBytes: Long = 60L * 1024L * 1024L,
    val maxStartWindowMillis: Long = 10L * 60L * 1000L,
    val maxHttpRetries: Int = 1,
    val retryDelayMillis: Long = 500L,
) {
    init {
        require(maxRequests in 1..25)
        require(maxTotalImageBytes in 1..(15L * 1024L * 1024L * 25L))
        require(maxStartWindowMillis in 1..(60L * 60L * 1000L))
        require(maxHttpRetries in 0..1)
        require(retryDelayMillis in 0..5_000)
    }
}

enum class BatchItemState { COMPLETED, FAILED, NOT_SUBMITTED }
enum class BatchStopReason { NONE, REQUEST_BUDGET, BYTE_BUDGET, TIME_BUDGET, USAGE_LIMIT, INTERRUPTED }
enum class BatchCoverage { COMPLETE, PARTIAL, QUOTA_PAUSED }

data class BatchItemAnalysis(
    val captureId: String,
    val state: BatchItemState,
    val imageSizeBytes: Long?,
    val requestAttempts: Int,
    val latencyMillis: Long,
    val result: SingleImageAnalysisResult? = null,
    val failureCode: String? = null,
)

data class BatchAnalysisSummary(
    val items: List<BatchItemAnalysis>,
    val coverage: BatchCoverage,
    val stopReason: BatchStopReason,
    val requestCount: Int,
    val requestedImageBytes: Long,
    val elapsedMillis: Long,
) {
    val completedCount: Int get() = items.count { it.state == BatchItemState.COMPLETED }
    val failedCount: Int get() = items.count { it.state == BatchItemState.FAILED }
}

fun interface BatchMonotonicClock {
    fun nowNanos(): Long
}

fun interface BatchRetryWaiter {
    @Throws(InterruptedException::class)
    fun waitMillis(duration: Long)
}

/** Runs a small sequential set of already-persisted captures. One active request may finish after the start-window budget. */
class SequentialBatchAnalysisCoordinator(
    private val captures: CaptureRepository,
    private val analyzer: CaptureImageAnalyzer,
    private val limits: BatchAnalysisLimits = BatchAnalysisLimits(),
    private val clock: BatchMonotonicClock = BatchMonotonicClock(System::nanoTime),
    private val retryWaiter: BatchRetryWaiter = BatchRetryWaiter(Thread::sleep),
) {
    fun analyze(profileId: String, captureIds: List<String>): BatchAnalysisSummary {
        require(profileId.isNotBlank())
        require(captureIds.size <= MAX_INPUT_CAPTURES)
        require(captureIds.distinct().size == captureIds.size)
        val startedAt = clock.nowNanos()
        val items = mutableListOf<BatchItemAnalysis>()
        var requestCount = 0
        var requestedImageBytes = 0L
        var stopReason = BatchStopReason.NONE

        for ((index, captureId) in captureIds.withIndex()) {
            if (Thread.currentThread().isInterrupted) {
                stopReason = BatchStopReason.INTERRUPTED
                addNotSubmitted(items, captureIds, index, "interrupted")
                break
            }
            val manifest = runCatching { captures.get(captureId) }.getOrNull()
            if (manifest == null || manifest.imageSizeBytes <= 0L || manifest.imageSizeBytes > MAX_IMAGE_BYTES) {
                items += BatchItemAnalysis(captureId, BatchItemState.FAILED, manifest?.imageSizeBytes, 0, 0, failureCode = "invalid_capture")
                continue
            }
            if (requestCount >= limits.maxRequests) {
                stopReason = BatchStopReason.REQUEST_BUDGET
                addNotSubmitted(items, captureIds, index, "request_budget")
                break
            }
            if (requestedImageBytes > limits.maxTotalImageBytes - manifest.imageSizeBytes) {
                stopReason = BatchStopReason.BYTE_BUDGET
                addNotSubmitted(items, captureIds, index, "byte_budget")
                break
            }
            if (hasStartWindowExpired(startedAt)) {
                stopReason = BatchStopReason.TIME_BUDGET
                addNotSubmitted(items, captureIds, index, "time_budget")
                break
            }

            val itemStartedAt = clock.nowNanos()
            var attempts = 0
            var result: SingleImageAnalysisResult? = null
            var failureCode: String? = null
            while (result == null && failureCode == null) {
                if (Thread.currentThread().isInterrupted) {
                    failureCode = "interrupted"
                    stopReason = BatchStopReason.INTERRUPTED
                    break
                }
                if (requestCount >= limits.maxRequests) {
                    failureCode = "request_budget"
                    stopReason = BatchStopReason.REQUEST_BUDGET
                    break
                }
                if (requestedImageBytes > limits.maxTotalImageBytes - manifest.imageSizeBytes) {
                    failureCode = "byte_budget"
                    stopReason = BatchStopReason.BYTE_BUDGET
                    break
                }
                if (hasStartWindowExpired(startedAt)) {
                    failureCode = "time_budget"
                    stopReason = BatchStopReason.TIME_BUDGET
                    break
                }
                attempts++
                requestCount++
                requestedImageBytes += manifest.imageSizeBytes
                try {
                    result = analyzer.analyze(profileId, captureId).also {
                        if (it.captureId != captureId || !it.imageSha256.equals(manifest.imageSha256, ignoreCase = true)) throw AnalysisInvalidOutput()
                    }
                } catch (error: Exception) {
                    if (Thread.currentThread().isInterrupted || error is InterruptedException) {
                        Thread.currentThread().interrupt()
                        failureCode = "interrupted"
                        stopReason = BatchStopReason.INTERRUPTED
                    } else {
                        failureCode = safeFailureCode(error)
                        if (error is AnalysisHttpFailure && error.status == 429) {
                            stopReason = BatchStopReason.USAGE_LIMIT
                        } else if (error is AnalysisHttpFailure && error.status in RETRYABLE_HTTP_STATUSES && attempts <= limits.maxHttpRetries) {
                            try {
                                retryWaiter.waitMillis(limits.retryDelayMillis)
                                failureCode = null
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                failureCode = "interrupted"
                                stopReason = BatchStopReason.INTERRUPTED
                            }
                        }
                    }
                }
            }

            val latencyMillis = elapsedMillis(itemStartedAt, clock.nowNanos())
            items += if (result != null) {
                BatchItemAnalysis(captureId, BatchItemState.COMPLETED, manifest.imageSizeBytes, attempts, latencyMillis, result = result)
            } else {
                BatchItemAnalysis(captureId, BatchItemState.FAILED, manifest.imageSizeBytes, attempts, latencyMillis, failureCode = failureCode ?: "analysis_failed")
            }
            if (Thread.currentThread().isInterrupted && stopReason == BatchStopReason.NONE) stopReason = BatchStopReason.INTERRUPTED
            if (stopReason != BatchStopReason.NONE) {
                if (index + 1 < captureIds.size) addNotSubmitted(items, captureIds, index + 1, stopReasonCode(stopReason))
                break
            }
        }

        val coverage = when {
            stopReason == BatchStopReason.USAGE_LIMIT -> BatchCoverage.QUOTA_PAUSED
            items.size == captureIds.size && items.all { it.state == BatchItemState.COMPLETED } -> BatchCoverage.COMPLETE
            else -> BatchCoverage.PARTIAL
        }
        return BatchAnalysisSummary(items, coverage, stopReason, requestCount, requestedImageBytes, elapsedMillis(startedAt, clock.nowNanos()))
    }

    private fun hasStartWindowExpired(startedAt: Long) = elapsedMillis(startedAt, clock.nowNanos()) >= limits.maxStartWindowMillis

    private fun elapsedMillis(startedAt: Long, finishedAt: Long) = ((finishedAt - startedAt).coerceAtLeast(0L) / NANOS_PER_MILLI).coerceAtLeast(0L)

    private fun safeFailureCode(error: Exception): String = when (error) {
        is InvalidCapture -> "invalid_capture"
        is FixedModelUnavailable -> "fixed_model_unavailable"
        is AnalysisNetworkFailure -> "network_failure"
        is AnalysisHttpFailure -> if (error.status == 429) "usage_limit" else "http_${error.status}"
        is AnalysisIncomplete -> "incomplete_response"
        is AnalysisInvalidOutput -> "invalid_output"
        else -> "analysis_failed"
    }

    private fun stopReasonCode(reason: BatchStopReason) = when (reason) {
        BatchStopReason.NONE -> "not_submitted"
        BatchStopReason.REQUEST_BUDGET -> "request_budget"
        BatchStopReason.BYTE_BUDGET -> "byte_budget"
        BatchStopReason.TIME_BUDGET -> "time_budget"
        BatchStopReason.USAGE_LIMIT -> "usage_limit"
        BatchStopReason.INTERRUPTED -> "interrupted"
    }

    private fun addNotSubmitted(items: MutableList<BatchItemAnalysis>, captureIds: List<String>, start: Int, code: String) {
        captureIds.drop(start).forEach { items += BatchItemAnalysis(it, BatchItemState.NOT_SUBMITTED, null, 0, 0, failureCode = code) }
    }

    private companion object {
        const val MAX_INPUT_CAPTURES = 200
        const val MAX_IMAGE_BYTES = 15L * 1024L * 1024L
        const val NANOS_PER_MILLI = 1_000_000L
        val RETRYABLE_HTTP_STATUSES = setOf(503)
    }
}
