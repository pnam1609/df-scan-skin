package vn.dfscanskin.app.platform.capture

import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectionSessionLifecycleTest {
    @Test
    fun callbackMustBeRegisteredBeforeTheOnlyDisplayIsCreated() {
        val lifecycle = ProjectionSessionLifecycle()
        lifecycle.projectionCreated()
        assertThrows(IllegalStateException::class.java) { lifecycle.displayCreated() }
        lifecycle.callbackRegistered()
        lifecycle.displayCreated()
        lifecycle.stop()
        assertThrows(IllegalStateException::class.java) { lifecycle.displayCreated() }
        assertThrows(IllegalStateException::class.java) { lifecycle.projectionCreated() }
    }
}
