package vn.dfscanskin.app.platform.capture

/** Enforces one projection and one virtual display, with callback registration before display creation. */
internal class ProjectionSessionLifecycle {
    private var state = State.NEEDS_CONSENT
    private enum class State { NEEDS_CONSENT, PROJECTION_CREATED, CALLBACK_REGISTERED, DISPLAY_CREATED, STOPPED }

    fun projectionCreated() {
        check(state == State.NEEDS_CONSENT)
        state = State.PROJECTION_CREATED
    }

    fun callbackRegistered() {
        check(state == State.PROJECTION_CREATED)
        state = State.CALLBACK_REGISTERED
    }

    fun displayCreated() {
        check(state == State.CALLBACK_REGISTERED)
        state = State.DISPLAY_CREATED
    }

    fun stop() { state = State.STOPPED }
}
