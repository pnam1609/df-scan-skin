package vn.dfscanskin.app.domain.opportunity

import vn.dfscanskin.app.data.ai.ExtractedListing
import vn.dfscanskin.app.data.ai.SingleImageAnalysisResult
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.domain.rules.ListingRuleMatcher
import vn.dfscanskin.app.domain.rules.ListingRuleRepository
import vn.dfscanskin.app.domain.rules.ListingRuleSet
import vn.dfscanskin.app.domain.rules.PriceDisplayFormat
import vn.dfscanskin.app.domain.rules.RuleMatchResult
import vn.dfscanskin.app.domain.rules.RuleMatchStatus
import java.time.Duration
import java.time.Instant
import java.util.UUID

enum class CaptureRefreshEvidence { FRESH_VERIFIED, CACHED_POSSIBLE, UNKNOWN }
enum class ListingScreenEvidence { VERIFIED_RESULTS, LOADING_OR_UNKNOWN }
enum class ObservationFreshness { FRESH, STALE, UNCERTAIN }
enum class OpportunityDecision { MATCH, NO_MATCH, NEEDS_RECHECK }

data class FreshnessClock(
    val nowUtc: Instant,
    val elapsedRealtimeMillis: Long?,
    val bootSessionId: String?,
    val wallClockTrusted: Boolean,
)

data class FreshnessEvaluation(val status: ObservationFreshness, val reason: String)

object CaptureFreshnessEvaluator {
    fun evaluate(
        manifest: CaptureManifest,
        refreshEvidence: CaptureRefreshEvidence,
        clock: FreshnessClock,
        maxAgeMillis: Long,
    ): FreshnessEvaluation {
        require(maxAgeMillis >= 0L)
        if (manifest.source != VERIFIED_MARKET_CAPTURE_SOURCE || manifest.metadata["timeConfidence"] == "IMPORT_TIME_ONLY") {
            return FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "Capture provenance does not establish a live marketplace observation")
        }
        if (refreshEvidence != CaptureRefreshEvidence.FRESH_VERIFIED) {
            return FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "Market refresh state is not verified")
        }
        if (!manifest.bootSessionId.isNullOrBlank() && manifest.bootSessionId == clock.bootSessionId) {
            val captured = manifest.capturedElapsedMs
            val now = clock.elapsedRealtimeMillis
            if (captured == null || now == null || captured < 0L || now < captured) {
                return FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "Same-boot monotonic timestamps are unavailable or invalid")
            }
            return classifyAge(now - captured, maxAgeMillis)
        }
        if (!clock.wallClockTrusted) return FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "UTC clock integrity is not verified across boot sessions")
        val capturedUtc = runCatching { Instant.parse(manifest.capturedAtUtc) }.getOrNull()
            ?: return FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "Capture UTC timestamp is invalid")
        val ageMillis = runCatching { Duration.between(capturedUtc, clock.nowUtc).toMillis() }.getOrNull()
            ?: return FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "Capture UTC age cannot be calculated")
        if (ageMillis < 0L) return FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "Capture UTC timestamp is in the future")
        return classifyAge(ageMillis, maxAgeMillis)
    }

    private fun classifyAge(ageMillis: Long, maxAgeMillis: Long) = if (ageMillis <= maxAgeMillis) {
        FreshnessEvaluation(ObservationFreshness.FRESH, "Observation is within the configured freshness budget")
    } else {
        FreshnessEvaluation(ObservationFreshness.STALE, "Observation is older than the configured freshness budget")
    }

    private const val VERIFIED_MARKET_CAPTURE_SOURCE = "GAME_MARKET_CAPTURE"
}

data class ListingObservation(
    val observationId: String,
    val runId: String?,
    val watchItemId: String?,
    val captureId: String,
    val captureSource: String,
    val imageSha256: String,
    val viewportId: String?,
    val rowIndex: Int,
    val rowEvidence: ExtractedListing,
    val capturedAtUtc: String,
    val capturedElapsedMs: Long?,
    val bootSessionId: String?,
    val refreshEvidence: CaptureRefreshEvidence,
    val screenEvidence: ListingScreenEvidence,
    val freshness: FreshnessEvaluation,
    val decision: OpportunityDecision,
    val ruleMatch: RuleMatchResult,
    val priceDisplayFormat: PriceDisplayFormat,
)

class InvalidAnalysisEvidence : IllegalArgumentException("Analysis result does not match its capture manifest")

/** Evaluates one completed image row without combining fields from adjacent rows or other captures. */
class OpportunityAssessment(
    private val newObservationId: () -> String = { UUID.randomUUID().toString() },
) {
    fun evaluateRow(
        manifest: CaptureManifest,
        analysis: SingleImageAnalysisResult,
        rowIndex: Int,
        rules: ListingRuleSet?,
        refreshEvidence: CaptureRefreshEvidence,
        screenEvidence: ListingScreenEvidence,
        clock: FreshnessClock,
        maxAgeMillis: Long,
        priceDisplayFormat: PriceDisplayFormat,
    ): ListingObservation {
        if (analysis.captureId != manifest.captureId || !analysis.imageSha256.equals(manifest.imageSha256, ignoreCase = true)) {
            throw InvalidAnalysisEvidence()
        }
        val row = analysis.extraction.rows.getOrNull(rowIndex) ?: throw IndexOutOfBoundsException("Extraction row is unavailable")
        val freshness = CaptureFreshnessEvaluator.evaluate(manifest, refreshEvidence, clock, maxAgeMillis)
        val ruleMatch = when {
            rules == null || rules.rules.isEmpty() -> RuleMatchResult(RuleMatchStatus.NEEDS_RECHECK, reason = "No user price rules are configured")
            screenEvidence != ListingScreenEvidence.VERIFIED_RESULTS -> RuleMatchResult(RuleMatchStatus.NEEDS_RECHECK, reason = "Marketplace results screen is not verified")
            freshness.status != ObservationFreshness.FRESH -> RuleMatchResult(RuleMatchStatus.NEEDS_RECHECK, reason = freshness.reason)
            else -> ListingRuleMatcher.evaluate(rules, row, priceDisplayFormat)
        }
        return ListingObservation(
            observationId = newObservationId(),
            runId = manifest.runId,
            watchItemId = manifest.watchItemId,
            captureId = manifest.captureId,
            captureSource = manifest.source,
            imageSha256 = analysis.imageSha256,
            viewportId = manifest.viewportId,
            rowIndex = rowIndex,
            rowEvidence = row,
            capturedAtUtc = manifest.capturedAtUtc,
            capturedElapsedMs = manifest.capturedElapsedMs,
            bootSessionId = manifest.bootSessionId,
            refreshEvidence = refreshEvidence,
            screenEvidence = screenEvidence,
            freshness = freshness,
            decision = ruleMatch.toDecision(),
            ruleMatch = ruleMatch,
            priceDisplayFormat = priceDisplayFormat,
        )
    }

    private fun RuleMatchResult.toDecision() = when (status) {
        RuleMatchStatus.MATCH -> OpportunityDecision.MATCH
        RuleMatchStatus.NO_MATCH -> OpportunityDecision.NO_MATCH
        RuleMatchStatus.NEEDS_RECHECK -> OpportunityDecision.NEEDS_RECHECK
    }
}

data class ApproximateOpportunityKey(val weapon: String, val exactVariant: String, val price: Long)

/** A possible duplicate grouping keeps every observation and never claims stable listing identity. */
data class ApproximateOpportunityGroup(
    val key: ApproximateOpportunityKey,
    val observations: List<ListingObservation>,
    val repeatedRowsInOneCapture: Boolean,
)

object ApproximateOpportunityGrouper {
    fun group(
        observations: List<ListingObservation>,
        priceDisplayFormat: PriceDisplayFormat,
    ): List<ApproximateOpportunityGroup> = observations
        .filter {
            it.decision == OpportunityDecision.MATCH &&
                it.priceDisplayFormat == priceDisplayFormat &&
                it.freshness.status == ObservationFreshness.FRESH &&
                it.refreshEvidence == CaptureRefreshEvidence.FRESH_VERIFIED &&
                it.screenEvidence == ListingScreenEvidence.VERIFIED_RESULTS
        }
        .mapNotNull { observation ->
            val weapon = observation.rowEvidence.weaponName?.rawText?.let(ListingRuleRepository::normalizedIdentity)
            val variant = observation.rowEvidence.skinVariant?.rawText?.let(ListingRuleRepository::normalizedIdentity)
            val rawPrice = observation.rowEvidence.priceText?.rawText
            val price = rawPrice?.let { ListingRuleMatcher.parsePrice(it, priceDisplayFormat) }
            if (weapon.isNullOrBlank() || variant.isNullOrBlank() || price == null) null
            else ApproximateOpportunityKey(weapon, variant, price) to observation
        }
        .groupBy({ it.first }, { it.second })
        .map { (key, grouped) ->
            ApproximateOpportunityGroup(
                key = key,
                observations = grouped,
                repeatedRowsInOneCapture = grouped.groupBy(ListingObservation::captureId).values.any { it.size > 1 },
            )
        }
}
