package vn.dfscanskin.app.platform.capture

/** Window identity captured from the active accessibility windows without reading their contents. */
internal data class ForegroundWindowEvidence(
    val packageName: String?,
    val windowId: Int,
    val type: Int,
    val active: Boolean,
    val focused: Boolean,
)

internal data class ForegroundWindowSnapshot(
    val windows: List<ForegroundWindowEvidence>,
    val observedElapsedMs: Long,
    val sequence: Long,
)

internal data class ProjectionDisplayGeometry(val widthPx: Int, val heightPx: Int, val rotation: Int)

/** Waits for target geometry to settle before the session's one display is created. */
internal class GameDisplayPreparationGate(private val requiredStableSnapshots: Int = 2) {
    private var candidateGeometry: ProjectionDisplayGeometry? = null
    private var consecutiveSnapshots = 0
    private var lastObservedElapsedMs = -1L
    var createdGeometry: ProjectionDisplayGeometry? = null
        private set

    init { require(requiredStableSnapshots >= 2) }

    fun observeFreshSnapshot(
        targetIsForeground: Boolean,
        geometry: ProjectionDisplayGeometry,
        observedElapsedMs: Long,
    ): ProjectionDisplayGeometry? {
        if (createdGeometry != null || observedElapsedMs <= lastObservedElapsedMs) return null
        lastObservedElapsedMs = observedElapsedMs
        if (geometry.widthPx <= 0 || geometry.heightPx <= 0) {
            reset()
            return null
        }
        if (!targetIsForeground) {
            candidateGeometry = null
            consecutiveSnapshots = 0
            return null
        }
        if (candidateGeometry == geometry) consecutiveSnapshots += 1
        else {
            candidateGeometry = geometry
            consecutiveSnapshots = 1
        }
        return geometry.takeIf { consecutiveSnapshots >= requiredStableSnapshots }
    }

    fun markDisplayCreated(geometry: ProjectionDisplayGeometry): Boolean {
        if (createdGeometry != null || candidateGeometry != geometry || consecutiveSnapshots < requiredStableSnapshots) return false
        createdGeometry = geometry
        return true
    }

    fun matchesCreatedGeometry(geometry: ProjectionDisplayGeometry): Boolean = createdGeometry == geometry

    fun reset() {
        if (createdGeometry == null) {
            candidateGeometry = null
            consecutiveSnapshots = 0
        }
    }
}

internal enum class ForegroundGateState { WAITING_FOR_GAME, GAME_FOREGROUND, STOPPED }
internal enum class ForegroundGateResult { WAITING, ACCEPTED, STOP }

/** Allows a short diagnostic only after a fresh, focused target window is observed. */
internal class ForegroundCaptureGate(
    private val targetPackage: String,
    private val ownerPackage: String,
    private val applicationWindowType: Int,
    private val blockingWindowTypes: Set<Int>,
    private val maxSnapshotAgeMs: Long = 750,
) {
    var state: ForegroundGateState = ForegroundGateState.WAITING_FOR_GAME
        private set
    private var lastSnapshotSequence = -1L
    var lastAcceptedWindow: ForegroundWindowEvidence? = null
        private set
    var stopReasonCode: String? = null
        private set
    var captureStarted: Boolean = false
        private set

    fun markCaptureStarted(): Boolean {
        if (state != ForegroundGateState.GAME_FOREGROUND || captureStarted) return false
        captureStarted = true
        return true
    }

    fun observe(snapshot: ForegroundWindowSnapshot?, nowElapsedMs: Long): ForegroundGateResult {
        if (state == ForegroundGateState.STOPPED) return ForegroundGateResult.STOP
        if (snapshot == null || snapshot.observedElapsedMs > nowElapsedMs ||
            nowElapsedMs - snapshot.observedElapsedMs > maxSnapshotAgeMs ||
            snapshot.sequence <= lastSnapshotSequence
        ) return stop("snapshot_stale_or_out_of_order")
        lastSnapshotSequence = snapshot.sequence
        snapshot.windows.firstOrNull { it.type in blockingWindowTypes }?.let { return stop("window_type_${it.type}") }

        val relevant = snapshot.windows.filter { it.active || it.focused }
        if (relevant.isEmpty() || relevant.any {
                it.packageName == null || it.type != applicationWindowType ||
                    it.packageName != targetPackage && it.packageName != ownerPackage
            }
        ) return stop("unknown_or_non_target_window")

        val focusedTarget = relevant.filter { it.packageName == targetPackage && it.active && it.focused }
        val focusedOwner = relevant.filter { it.packageName == ownerPackage && it.active && it.focused }
        if (focusedTarget.size + focusedOwner.size != 1 ||
            relevant.any { it.packageName == targetPackage && !(it.active && it.focused) } ||
            relevant.any { it.packageName == ownerPackage && !(it.active && it.focused) }
        ) return stop("ambiguous_window_focus")
        val foreground = (focusedTarget + focusedOwner).single()
        if (!foreground.active || !foreground.focused) return stop("window_not_active_and_focused")
        if (foreground.packageName == targetPackage) {
            state = ForegroundGateState.GAME_FOREGROUND
            lastAcceptedWindow = foreground
            return ForegroundGateResult.ACCEPTED
        }
        if (state == ForegroundGateState.GAME_FOREGROUND) return stop("left_target_window")
        lastAcceptedWindow = null
        return ForegroundGateResult.WAITING
    }

    /** Uses window events only to invalidate unsafe transitions, then verifies current windows. */
    fun observeWindowChange(
        snapshot: ForegroundWindowSnapshot?,
        eventPackage: String?,
        nowElapsedMs: Long,
    ): ForegroundGateResult {
        if (state == ForegroundGateState.STOPPED) return ForegroundGateResult.STOP
        if (!captureStarted) {
            if (eventPackage == null || eventPackage != ownerPackage && eventPackage != targetPackage) {
                resetHandoff(snapshot?.sequence)
                return ForegroundGateResult.WAITING
            }
            return observeHandoffSnapshot(snapshot, nowElapsedMs)
        }
        if (eventPackage == null || eventPackage != ownerPackage && eventPackage != targetPackage ||
            state == ForegroundGateState.GAME_FOREGROUND && eventPackage != targetPackage
        ) return stop("unsafe_window_event")
        return observe(snapshot, nowElapsedMs)
    }

    /** Unknown windows during the one launch handoff reset evidence without persisting any frame. */
    fun observeHandoffSnapshot(snapshot: ForegroundWindowSnapshot?, nowElapsedMs: Long): ForegroundGateResult {
        if (state == ForegroundGateState.STOPPED) return ForegroundGateResult.STOP
        if (snapshot == null || snapshot.observedElapsedMs > nowElapsedMs ||
            nowElapsedMs - snapshot.observedElapsedMs > maxSnapshotAgeMs ||
            snapshot.sequence <= lastSnapshotSequence
        ) {
            resetHandoff(snapshot?.sequence)
            return ForegroundGateResult.WAITING
        }
        lastSnapshotSequence = snapshot.sequence
        if (snapshot.windows.any { it.type in blockingWindowTypes }) {
            resetHandoff()
            return ForegroundGateResult.WAITING
        }
        val relevant = snapshot.windows.filter { it.active || it.focused }
        if (relevant.size == 1) {
            val window = relevant.single()
            if (window.type == applicationWindowType && window.active && window.focused &&
                (window.packageName == targetPackage || window.packageName == ownerPackage)
            ) {
                if (window.packageName == targetPackage) {
                    state = ForegroundGateState.GAME_FOREGROUND
                    lastAcceptedWindow = window
                    return ForegroundGateResult.ACCEPTED
                }
                resetTarget()
                return ForegroundGateResult.WAITING
            }
        }
        resetHandoff()
        return ForegroundGateResult.WAITING
    }

    /** Validates an acquired frame; the pair coordinator owns the exact two-frame budget. */
    fun acceptFrame(snapshot: ForegroundWindowSnapshot?, nowElapsedMs: Long): Boolean {
        return captureStarted && state == ForegroundGateState.GAME_FOREGROUND &&
            observe(snapshot, nowElapsedMs) == ForegroundGateResult.ACCEPTED
    }

    fun invalidate(reasonCode: String = "observer_lost"): ForegroundGateResult = stop(reasonCode)

    private fun resetHandoff(snapshotSequence: Long? = null) {
        snapshotSequence?.let { lastSnapshotSequence = maxOf(lastSnapshotSequence, it) }
        resetTarget()
    }

    private fun resetTarget() {
        state = ForegroundGateState.WAITING_FOR_GAME
        lastAcceptedWindow = null
        stopReasonCode = null
    }

    private fun stop(reasonCode: String): ForegroundGateResult {
        state = ForegroundGateState.STOPPED
        lastAcceptedWindow = null
        stopReasonCode = reasonCode
        return ForegroundGateResult.STOP
    }
}
