package vn.dfscanskin.app.platform.capture

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class CaptureProjectionServiceAndroidTest {
    @Test
    fun serviceCanBeCreatedAndDestroyedBeforeCaptureConsent() {
        Robolectric.buildService(CaptureProjectionService::class.java)
            .create()
            .destroy()
    }
}
