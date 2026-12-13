package vn.dfscanskin.app.platform.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundCaptureGateTest {
    private fun gate() = ForegroundCaptureGate("com.garena.game.df", "vn.dfscanskin.app", 1, setOf(2, 3, 4))
    private fun snapshot(pkg: String?, now: Long = 1000, sequence: Long = 1, type: Int = 1, active: Boolean = true, focused: Boolean = true) =
        ForegroundWindowSnapshot(listOf(ForegroundWindowEvidence(pkg, 7, type, active, focused)), now, sequence)

    @Test fun freshTargetSnapshotsAllowDistinctFrameAcquisitionsEvenWhenPixelsMayMatch() {
        val gate = gate()
        assertEquals(ForegroundGateResult.WAITING, gate.observe(snapshot("vn.dfscanskin.app"), 1000))
        assertEquals(ForegroundGateResult.ACCEPTED, gate.observe(snapshot("com.garena.game.df", sequence = 2), 1000))
        assertTrue(gate.markCaptureStarted())
        assertTrue(gate.acceptFrame(snapshot("com.garena.game.df", sequence = 3), 1000))
        assertTrue(gate.acceptFrame(snapshot("com.garena.game.df", sequence = 4), 1000))
    }

    @Test fun staleUnknownOverlayAndNonTargetWindowsStopAndCannotBeRevalidated() {
        listOf(
            snapshot("com.garena.game.df", now = 1),
            snapshot(null),
            snapshot("android", type = 3),
            ForegroundWindowSnapshot(
                listOf(
                    ForegroundWindowEvidence("com.garena.game.df", 7, 1, true, true),
                    ForegroundWindowEvidence("com.android.systemui", 8, 3, true, true),
                ), 1000, 1,
            ),
        ).forEach { evidence ->
            val gate = gate()
            assertEquals(ForegroundGateResult.STOP, gate.observe(evidence, 1000))
            assertEquals(ForegroundGateResult.STOP, gate.observe(snapshot("com.garena.game.df", sequence = 2), 1000))
        }
    }

    @Test fun outOfOrderSnapshotStopsInsteadOfTrustingOldTargetEvidence() {
        val gate = gate()
        assertEquals(ForegroundGateResult.WAITING, gate.observe(snapshot("vn.dfscanskin.app", sequence = 9), 1000))
        assertEquals(ForegroundGateResult.STOP, gate.observe(snapshot("com.garena.game.df", sequence = 8), 1000))
    }

    @Test fun foregroundLossAfterOneRealFrameStopsAndOldTargetEvidenceCannotRestoreSession() {
        val gate = gate()
        assertEquals(ForegroundGateResult.ACCEPTED, gate.observe(snapshot("com.garena.game.df"), 1000))
        assertTrue(gate.markCaptureStarted())
        assertTrue(gate.acceptFrame(snapshot("com.garena.game.df", sequence = 2), 1000))
        assertEquals(ForegroundGateResult.STOP, gate.observe(snapshot("com.android.launcher", sequence = 3), 1000))
        assertEquals(ForegroundGateResult.STOP, gate.observe(snapshot("com.garena.game.df", sequence = 4), 1000))
        assertFalse(gate.acceptFrame(snapshot("com.garena.game.df", sequence = 5), 1000))
    }

    @Test fun inactiveApplicationWindowsDoNotReplaceTheSingleFocusedTargetWindow() {
        val gate = gate()
        val evidence = ForegroundWindowSnapshot(
            listOf(
                ForegroundWindowEvidence("com.garena.game.df", 7, 1, true, true),
                ForegroundWindowEvidence("com.android.launcher", 8, 1, false, false),
            ),
            1000,
            1,
        )
        assertEquals(ForegroundGateResult.ACCEPTED, gate.observe(evidence, 1000))
        assertEquals(7, gate.lastAcceptedWindow?.windowId)
    }

    @Test fun evenAnInactiveSystemOverlayInvalidatesTheForegroundAttestation() {
        val gate = gate()
        val evidence = ForegroundWindowSnapshot(
            listOf(
                ForegroundWindowEvidence("com.garena.game.df", 7, 1, true, true),
                ForegroundWindowEvidence("com.android.systemui", 8, 3, false, false),
            ),
            1000,
            1,
        )
        assertEquals(ForegroundGateResult.STOP, gate.observe(evidence, 1000))
    }

    @Test fun unsafeWindowEventInvalidatesEvenWhenAFreshSnapshotAlreadyShowsTheGameAgain() {
        val gate = gate()
        assertEquals(ForegroundGateResult.ACCEPTED, gate.observe(snapshot("com.garena.game.df"), 1000))
        assertTrue(gate.markCaptureStarted())
        assertEquals(
            ForegroundGateResult.STOP,
            gate.observeWindowChange(snapshot("com.garena.game.df", sequence = 2), "com.android.systemui", 1000),
        )
        assertEquals(ForegroundGateResult.STOP, gate.observe(snapshot("com.garena.game.df", sequence = 3), 1000))
    }

    @Test fun initialPortraitToLandscapeHandoffSettlesBeforeTheOneDisplayIsCreated() {
        val preparation = GameDisplayPreparationGate()
        val portrait = ProjectionDisplayGeometry(1080, 2320, 0)
        val landscape = ProjectionDisplayGeometry(2320, 1080, 1)

        assertEquals(null, preparation.observeFreshSnapshot(false, portrait, 10))
        assertEquals(null, preparation.observeFreshSnapshot(true, landscape, 20))
        assertEquals(null, preparation.observeFreshSnapshot(false, portrait, 30))
        assertEquals(null, preparation.observeFreshSnapshot(true, landscape, 40))
        assertEquals(landscape, preparation.observeFreshSnapshot(true, landscape, 50))
        assertTrue(preparation.markDisplayCreated(landscape))
        assertTrue(preparation.matchesCreatedGeometry(landscape))
        assertFalse(preparation.matchesCreatedGeometry(portrait))
    }

    @Test fun invalidGeometryResetsStabilityAndSameInstantSnapshotDoesNotCountTwice() {
        val preparation = GameDisplayPreparationGate()
        val landscape = ProjectionDisplayGeometry(2320, 1080, 1)
        assertEquals(null, preparation.observeFreshSnapshot(true, landscape, 10))
        assertEquals(null, preparation.observeFreshSnapshot(true, landscape, 10))
        assertEquals(null, preparation.observeFreshSnapshot(true, ProjectionDisplayGeometry(0, 1080, 1), 20))
        assertEquals(null, preparation.observeFreshSnapshot(true, landscape, 30))
        assertEquals(landscape, preparation.observeFreshSnapshot(true, landscape, 40))
    }

    @Test fun transientUnknownHandoffEvidenceResetsAndWaitsForFreshTargetEvidence() {
        val gate = gate()
        assertEquals(ForegroundGateResult.WAITING, gate.observeWindowChange(snapshot("com.android.launcher"), "com.android.launcher", 1000))
        assertEquals(ForegroundGateState.WAITING_FOR_GAME, gate.state)
        assertEquals(ForegroundGateResult.ACCEPTED, gate.observeWindowChange(snapshot("com.garena.game.df", sequence = 2), "com.garena.game.df", 1000))
        assertFalse(gate.captureStarted)
        assertEquals(ForegroundGateResult.WAITING, gate.observeWindowChange(snapshot("com.android.systemui", sequence = 3), "com.android.systemui", 1000))
        assertEquals(ForegroundGateState.WAITING_FOR_GAME, gate.state)
        assertEquals(ForegroundGateResult.ACCEPTED, gate.observeWindowChange(snapshot("com.garena.game.df", sequence = 4), "com.garena.game.df", 1000))
        assertTrue(gate.markCaptureStarted())
        assertEquals(ForegroundGateResult.STOP, gate.observeWindowChange(snapshot("com.android.systemui", sequence = 5), "com.android.systemui", 1000))
    }

    @Test fun unfocusedWindowAndExplicitObserverLossStop() {
        val gate = gate()
        assertEquals(ForegroundGateResult.STOP, gate.observe(snapshot("com.garena.game.df", focused = false), 1000))
        val second = gate()
        assertEquals(ForegroundGateResult.STOP, second.invalidate())
        assertEquals(ForegroundGateResult.STOP, second.observe(snapshot("com.garena.game.df"), 1000))
    }

    @Test fun stoppedGateCannotBeRevivedByHandoffEventsOrSnapshots() {
        val gate = gate()
        assertEquals(ForegroundGateResult.STOP, gate.invalidate("observer_lost"))
        assertEquals(ForegroundGateResult.STOP, gate.observeWindowChange(null, null, 1000))
        assertEquals(ForegroundGateResult.STOP, gate.observeHandoffSnapshot(snapshot("com.garena.game.df"), 1000))
    }
}
