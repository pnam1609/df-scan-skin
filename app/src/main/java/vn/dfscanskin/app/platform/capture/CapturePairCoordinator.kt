package vn.dfscanskin.app.platform.capture

/** Separates frames that arrived from a pair that is durably committed. */
internal class CapturePairCoordinator(private val expectedFrames: Int = 2) {
    private val acquired = mutableSetOf<Int>()
    private val committed = mutableSetOf<Int>()
    private var terminal: PairTerminal? = null

    init { require(expectedFrames > 0) }

    @Synchronized
    fun acquireNext(): Int? {
        if (terminal != null) return null
        val next = (0 until expectedFrames).firstOrNull { it !in acquired } ?: return null
        acquired += next
        return next
    }

    @Synchronized
    fun commit(index: Int): FrameCommitResult {
        if (terminal != null || index !in acquired || index in committed) return FrameCommitResult.DISCARD
        committed += index
        if (committed.size == expectedFrames) {
            terminal = PairTerminal.COMPLETE
            return FrameCommitResult.PAIR_COMPLETE
        }
        return FrameCommitResult.SAVED
    }

    @Synchronized
    fun terminate(reason: PairTerminal): Boolean {
        if (terminal != null) return false
        terminal = reason
        return true
    }

    @Synchronized
    fun terminalStatus(): PairTerminal? = terminal
}

internal enum class PairTerminal { COMPLETE, FAILED, STOPPED, REVOKED, NEEDS_CONSENT, CONSENT_CANCELLED }
internal enum class FrameCommitResult { SAVED, PAIR_COMPLETE, DISCARD }
