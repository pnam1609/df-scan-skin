package vn.dfscanskin.app.platform.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapturePairCoordinatorTest {
    @Test
    fun ownerExitAfterFirstSaveRejectsTheOtherCommitAndPreservesStoppedState() {
        val coordinator = CapturePairCoordinator()
        val first = requireNotNull(coordinator.acquireNext())
        val second = requireNotNull(coordinator.acquireNext())
        assertEquals(FrameCommitResult.SAVED, coordinator.commit(first))
        assertTrue(coordinator.terminate(PairTerminal.STOPPED))
        assertEquals(FrameCommitResult.DISCARD, coordinator.commit(second))
        assertFalse(coordinator.terminate(PairTerminal.REVOKED))
        assertEquals(PairTerminal.STOPPED, coordinator.terminalStatus())
    }

    @Test
    fun timeoutWhileBothFramesAreAcquiredButCommitsAreSlowRejectsLateCommit() {
        val coordinator = CapturePairCoordinator()
        val first = coordinator.acquireNext()
        val second = coordinator.acquireNext()

        assertEquals(0, first)
        assertEquals(1, second)
        assertTrue(coordinator.terminate(PairTerminal.FAILED))
        assertEquals(FrameCommitResult.DISCARD, coordinator.commit(requireNotNull(first)))
        assertEquals(FrameCommitResult.DISCARD, coordinator.commit(requireNotNull(second)))
        assertEquals(PairTerminal.FAILED, coordinator.terminalStatus())
    }

    @Test
    fun extraImageWhileBothRealAcquisitionsAreCommittingIsDiscardedWithoutStoppingPair() {
        val coordinator = CapturePairCoordinator()
        val first = requireNotNull(coordinator.acquireNext())
        val second = requireNotNull(coordinator.acquireNext())

        assertNull(coordinator.acquireNext())
        assertNull(coordinator.terminalStatus())
        assertEquals(FrameCommitResult.SAVED, coordinator.commit(first))
        assertEquals(FrameCommitResult.PAIR_COMPLETE, coordinator.commit(second))
    }

    @Test
    fun onlyTheSecondSuccessfulCommitCompletesThePair() {
        val coordinator = CapturePairCoordinator()
        val first = requireNotNull(coordinator.acquireNext())
        val second = requireNotNull(coordinator.acquireNext())

        assertEquals(FrameCommitResult.SAVED, coordinator.commit(first))
        assertEquals(FrameCommitResult.PAIR_COMPLETE, coordinator.commit(second))
        assertFalse(coordinator.terminate(PairTerminal.REVOKED))
        assertEquals(PairTerminal.COMPLETE, coordinator.terminalStatus())
        assertNull(coordinator.acquireNext())
    }
}
