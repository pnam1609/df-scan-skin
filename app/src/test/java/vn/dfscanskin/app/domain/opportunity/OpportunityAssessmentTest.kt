package vn.dfscanskin.app.domain.opportunity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.dfscanskin.app.data.ai.ExtractedListing
import vn.dfscanskin.app.data.ai.NormalizedBounds
import vn.dfscanskin.app.data.ai.ObservedText
import vn.dfscanskin.app.data.ai.SingleImageAnalysisResult
import vn.dfscanskin.app.data.ai.SingleImageExtraction
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.domain.rules.ListingRuleRepository
import vn.dfscanskin.app.domain.rules.PriceDisplayFormat
import java.time.Instant

class OpportunityAssessmentTest {
    @Test
    fun rowFieldsStayBoundToTheirOwnCaptureAndIndex() {
        val manifest = manifest()
        val assessment = assessment().evaluateRow(
            manifest, analysis(manifest, listing("M7", "Superior | C", "2400"), listing("M4", "Superior | S", "900")),
            0, rules(), CaptureRefreshEvidence.FRESH_VERIFIED, ListingScreenEvidence.VERIFIED_RESULTS,
            clock(elapsed = 1_500), 1_000, PriceDisplayFormat.UNFORMATTED_INTEGER,
        )

        assertEquals(OpportunityDecision.MATCH, assessment.decision)
        assertEquals("capture-1", assessment.captureId)
        assertEquals("M7", assessment.rowEvidence.weaponName?.rawText)
        assertEquals("Superior | C", assessment.rowEvidence.skinVariant?.rawText)
        assertEquals("2400", assessment.rowEvidence.priceText?.rawText)
        assertEquals(NormalizedBounds(0.1, 0.2, 0.7, 0.2), assessment.rowEvidence.bounds)
    }

    @Test
    fun aDifferentRowsPriceCannotCompleteTheWatchedRow() {
        val manifest = manifest()
        val observation = assessment().evaluateRow(
            manifest, analysis(manifest, listing("M7", "Superior | C", "3000"), listing("M4", "Superior | S", "2000")),
            0, rules(), CaptureRefreshEvidence.FRESH_VERIFIED, ListingScreenEvidence.VERIFIED_RESULTS,
            clock(elapsed = 1_500), 1_000, PriceDisplayFormat.UNFORMATTED_INTEGER,
        )

        assertEquals(OpportunityDecision.NO_MATCH, observation.decision)
        assertEquals("3000", observation.rowEvidence.priceText?.rawText)
    }

    @Test
    fun noUserRulesNeverActivatesAnIllustrativeThreshold() {
        val manifest = manifest()
        val observation = assessment().evaluateRow(
            manifest, analysis(manifest, listing("M7", "Superior | C", "100")),
            0, null, CaptureRefreshEvidence.FRESH_VERIFIED, ListingScreenEvidence.VERIFIED_RESULTS,
            clock(elapsed = 1_500), 1_000, PriceDisplayFormat.UNFORMATTED_INTEGER,
        )

        assertEquals(OpportunityDecision.NEEDS_RECHECK, observation.decision)
        assertEquals("No user price rules are configured", observation.ruleMatch.reason)
    }

    @Test
    fun importTimeCannotBeTreatedAsMarketObservationTime() {
        val manifest = manifest().copy(source = "IMPORTED_IMAGE", metadata = mapOf("timeConfidence" to "IMPORT_TIME_ONLY"))
        val observation = assessment().evaluateRow(
            manifest, analysis(manifest, listing("M7", "Superior | C", "2400")),
            0, rules(), CaptureRefreshEvidence.FRESH_VERIFIED, ListingScreenEvidence.VERIFIED_RESULTS,
            clock(elapsed = 1_500), 1_000, PriceDisplayFormat.UNFORMATTED_INTEGER,
        )

        assertEquals(ObservationFreshness.UNCERTAIN, observation.freshness.status)
        assertEquals(OpportunityDecision.NEEDS_RECHECK, observation.decision)
    }

    @Test
    fun unknownCaptureSourceCannotBeAssumedToRepresentLiveMarketTime() {
        val manifest = manifest().copy(source = "UNKNOWN_CAPTURE_SOURCE")

        val result = CaptureFreshnessEvaluator.evaluate(
            manifest, CaptureRefreshEvidence.FRESH_VERIFIED, clock(elapsed = 1_500), 1_000,
        )

        assertEquals(ObservationFreshness.UNCERTAIN, result.status)
    }

    @Test
    fun sameBootMonotonicAgeIncludesTheFreshnessBoundary() {
        val result = CaptureFreshnessEvaluator.evaluate(
            manifest().copy(capturedElapsedMs = 500), CaptureRefreshEvidence.FRESH_VERIFIED,
            clock(elapsed = 1_500), 1_000,
        )

        assertEquals(ObservationFreshness.FRESH, result.status)
    }

    @Test
    fun staleSameBootCaptureNeedsRecheck() {
        val result = CaptureFreshnessEvaluator.evaluate(
            manifest().copy(capturedElapsedMs = 500), CaptureRefreshEvidence.FRESH_VERIFIED,
            clock(elapsed = 1_501), 1_000,
        )

        assertEquals(ObservationFreshness.STALE, result.status)
    }

    @Test
    fun incompleteOrInvalidSameBootMonotonicTimesAreUncertain() {
        assertEquals(
            ObservationFreshness.UNCERTAIN,
            CaptureFreshnessEvaluator.evaluate(manifest().copy(capturedElapsedMs = null), CaptureRefreshEvidence.FRESH_VERIFIED, clock(elapsed = 1_500), 1_000).status,
        )
        assertEquals(
            ObservationFreshness.UNCERTAIN,
            CaptureFreshnessEvaluator.evaluate(manifest().copy(capturedElapsedMs = 2_000), CaptureRefreshEvidence.FRESH_VERIFIED, clock(elapsed = 1_500), 1_000).status,
        )
    }

    @Test
    fun trustedUtcCanCheckAgeAcrossBootsButUntrustedUtcCannot() {
        val previousBoot = manifest().copy(bootSessionId = "old-boot", capturedAtUtc = "2026-10-28T00:00:00Z")
        val trusted = CaptureFreshnessEvaluator.evaluate(
            previousBoot, CaptureRefreshEvidence.FRESH_VERIFIED,
            clock(now = Instant.parse("2026-10-28T00:00:01Z"), boot = "new-boot", trusted = true), 1_000,
        )
        val untrusted = CaptureFreshnessEvaluator.evaluate(
            previousBoot, CaptureRefreshEvidence.FRESH_VERIFIED,
            clock(now = Instant.parse("2026-10-28T00:00:01Z"), boot = "new-boot", trusted = false), 1_000,
        )

        assertEquals(ObservationFreshness.FRESH, trusted.status)
        assertEquals(ObservationFreshness.UNCERTAIN, untrusted.status)
    }

    @Test
    fun unverifiedRefreshAndLoadingScreenSuppressMatches() {
        val manifest = manifest()
        val image = analysis(manifest, listing("M7", "Superior | C", "2400"))
        val cached = assessment().evaluateRow(
            manifest, image, 0, rules(), CaptureRefreshEvidence.CACHED_POSSIBLE, ListingScreenEvidence.VERIFIED_RESULTS,
            clock(elapsed = 1_500), 1_000, PriceDisplayFormat.UNFORMATTED_INTEGER,
        )
        val loading = assessment().evaluateRow(
            manifest, image, 0, rules(), CaptureRefreshEvidence.FRESH_VERIFIED, ListingScreenEvidence.LOADING_OR_UNKNOWN,
            clock(elapsed = 1_500), 1_000, PriceDisplayFormat.UNFORMATTED_INTEGER,
        )

        assertEquals(OpportunityDecision.NEEDS_RECHECK, cached.decision)
        assertEquals(OpportunityDecision.NEEDS_RECHECK, loading.decision)
    }

    @Test
    fun imageManifestMismatchIsRejectedBeforeAListingCanBeCreated() {
        val manifest = manifest()

        assertThrows(InvalidAnalysisEvidence::class.java) {
            assessment().evaluateRow(
                manifest, analysis(manifest, listing("M7", "Superior | C", "2400")).copy(imageSha256 = "b".repeat(64)),
                0, rules(), CaptureRefreshEvidence.FRESH_VERIFIED, ListingScreenEvidence.VERIFIED_RESULTS,
                clock(elapsed = 1_500), 1_000, PriceDisplayFormat.UNFORMATTED_INTEGER,
            )
        }
    }

    @Test
    fun exactVariantGroupingKeepsEveryObservationAndMarksRepeatedRowsAmbiguous() {
        val m7cOne = observation("o1", "capture-a", 0, "M7", "Superior | C", "2400", "2026-10-28T00:00:00Z")
        val m7cTwo = observation("o2", "capture-a", 1, "M7", "Superior | C", "2400", "2026-10-28T00:00:00Z")
        val m7cLater = observation("o3", "capture-b", 0, "M7", "Superior | C", "2400", "2026-10-28T00:30:00Z")
        val m7s = observation("o4", "capture-c", 0, "M7", "Superior | S", "2400", "2026-10-28T00:30:00Z")

        val groups = ApproximateOpportunityGrouper.group(listOf(m7cOne, m7cTwo, m7cLater, m7s), PriceDisplayFormat.UNFORMATTED_INTEGER)

        assertEquals(2, groups.size)
        val cGroup = groups.single { it.key.exactVariant == "Superior | C" }
        assertEquals(listOf("o1", "o2", "o3"), cGroup.observations.map { it.observationId })
        assertEquals(listOf("2026-10-28T00:00:00Z", "2026-10-28T00:00:00Z", "2026-10-28T00:30:00Z"), cGroup.observations.map { it.capturedAtUtc })
        assertTrue(cGroup.repeatedRowsInOneCapture)
        assertFalse(groups.single { it.key.exactVariant == "Superior | S" }.repeatedRowsInOneCapture)
    }

    @Test
    fun groupingUsesOnlyObservedItemsAndDoesNotCreateRemovalClaims() {
        val present = observation("present", "capture-a", 0, "M7", "Superior | C", "2400", "2026-10-28T00:00:00Z")

        val groups = ApproximateOpportunityGrouper.group(listOf(present), PriceDisplayFormat.UNFORMATTED_INTEGER)

        assertEquals(1, groups.size)
        assertEquals(listOf("present"), groups.single().observations.map { it.observationId })
        assertFalse(groups.single().observations.any { it.decision == OpportunityDecision.NO_MATCH })
    }

    @Test
    fun malformedPriceDoesNotEnterApproximateDedupeGrouping() {
        val malformed = observation("o1", "capture-a", 0, "M7", "Superior | C", "2.4k", "2026-10-28T00:00:00Z")

        assertTrue(ApproximateOpportunityGrouper.group(listOf(malformed), PriceDisplayFormat.UNFORMATTED_INTEGER).isEmpty())
        assertTrue(ApproximateOpportunityGrouper.group(listOf(malformed), PriceDisplayFormat.VERIFIED_GROUPED_COMMA).isEmpty())
    }

    @Test
    fun groupingRejectsStaleUncertainAndUnverifiedObservations() {
        val matching = observation("fresh", "capture-a", 0, "M7", "Superior | C", "2400", "2026-10-28T00:00:00Z")
        val stale = matching.copy(observationId = "stale", freshness = FreshnessEvaluation(ObservationFreshness.STALE, "stale"))
        val uncertain = matching.copy(observationId = "uncertain", freshness = FreshnessEvaluation(ObservationFreshness.UNCERTAIN, "uncertain"))
        val unverifiedRefresh = matching.copy(observationId = "cached", refreshEvidence = CaptureRefreshEvidence.CACHED_POSSIBLE)
        val unverifiedScreen = matching.copy(observationId = "loading", screenEvidence = ListingScreenEvidence.LOADING_OR_UNKNOWN)

        val groups = ApproximateOpportunityGrouper.group(listOf(matching, stale, uncertain, unverifiedRefresh, unverifiedScreen), PriceDisplayFormat.UNFORMATTED_INTEGER)

        assertEquals(listOf("fresh"), groups.single().observations.map { it.observationId })
    }

    private fun assessment() = OpportunityAssessment { "observation-id" }

    private fun clock(
        now: Instant = Instant.parse("2026-10-28T00:00:01Z"),
        elapsed: Long? = 1_500,
        boot: String? = "boot",
        trusted: Boolean = true,
    ) = FreshnessClock(now, elapsed, boot, trusted)

    private fun manifest() = CaptureManifest(
        captureId = "capture-1",
        runId = "run-1",
        watchItemId = "watch-1",
        source = "GAME_MARKET_CAPTURE",
        imageFileName = "capture-1.image",
        imageSha256 = "a".repeat(64),
        imageSizeBytes = 100,
        capturedAtUtc = "2026-10-28T00:00:00Z",
        capturedElapsedMs = 500,
        bootSessionId = "boot",
        width = 1280,
        height = 720,
        orientationDegrees = 0,
        pageId = "market-page",
        viewportId = "market-viewport",
        sequence = 1,
        pairedCaptureId = null,
        sourceUriForDisplay = null,
    )

    private fun analysis(manifest: CaptureManifest, vararg rows: ExtractedListing) = SingleImageAnalysisResult(
        captureId = manifest.captureId,
        imageSha256 = manifest.imageSha256,
        modelSlug = "gpt-5.6-sol",
        requestId = null,
        extraction = SingleImageExtraction(rows.toList()),
    )

    private fun listing(weapon: String, variant: String, price: String) = ExtractedListing(
        bounds = NormalizedBounds(0.1, 0.2, 0.7, 0.2),
        weaponName = ObservedText(weapon, null),
        skinVariant = ObservedText(variant, null),
        tierLabel = null,
        priceText = ObservedText(price, null),
    )

    private fun rules() = ListingRuleRepository.parseRules(
        """
        {"version":1,"rules":[
          {"id":"m7-c","weapon":"M7","variant":"Superior | C","price":{"op":"LT","value":2500}},
          {"id":"m7-s","weapon":"M7","variant":"Superior | S","price":{"op":"LTE","value":10000}}
        ]}
        """.trimIndent(),
    )

    private fun observation(
        observationId: String,
        captureId: String,
        rowIndex: Int,
        weapon: String,
        variant: String,
        price: String,
        capturedAtUtc: String,
    ) = ListingObservation(
        observationId = observationId,
        runId = "run",
        watchItemId = "watch",
        captureId = captureId,
        captureSource = "GAME_MARKET_CAPTURE",
        imageSha256 = "a".repeat(64),
        viewportId = "viewport",
        rowIndex = rowIndex,
        rowEvidence = listing(weapon, variant, price),
        capturedAtUtc = capturedAtUtc,
        capturedElapsedMs = rowIndex.toLong(),
        bootSessionId = "boot",
        refreshEvidence = CaptureRefreshEvidence.FRESH_VERIFIED,
        screenEvidence = ListingScreenEvidence.VERIFIED_RESULTS,
        freshness = FreshnessEvaluation(ObservationFreshness.FRESH, "fresh"),
        decision = OpportunityDecision.MATCH,
        ruleMatch = vn.dfscanskin.app.domain.rules.RuleMatchResult(vn.dfscanskin.app.domain.rules.RuleMatchStatus.MATCH, "rule", "matched"),
        priceDisplayFormat = PriceDisplayFormat.UNFORMATTED_INTEGER,
    )
}
