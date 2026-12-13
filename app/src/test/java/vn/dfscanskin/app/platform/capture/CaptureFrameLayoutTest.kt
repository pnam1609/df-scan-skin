package vn.dfscanskin.app.platform.capture

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CaptureFrameLayoutTest {
    @Test
    fun copiesPixelsAcrossPaddedRowsAndAcceptsLastRowWithoutTrailingPadding() {
        val source = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 90, 91, 92, 93, 90, 91, 92, 93, 9, 10, 11, 12))
        val layout = CaptureFrameLayout.from(width = 1, height = 2, rowStride = 12, pixelStride = 4)

        assertEquals(16L, layout.requiredPlaneBytes)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 9, 10, 11, 12), copyTightlyPackedPixels(source, layout))
        assertEquals(0, source.position())
    }

    @Test
    fun respectsAnExistingBufferPosition() {
        val source = ByteBuffer.wrap(byteArrayOf(99, 99, 1, 2, 3, 4, 5, 6, 7, 8)).apply { position(2) }
        val layout = CaptureFrameLayout.from(width = 2, height = 1, rowStride = 8, pixelStride = 4)

        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), copyTightlyPackedPixels(source, layout))
        assertEquals(2, source.position())
    }

    @Test
    fun rejectsUnsupportedPixelStrideAndTruncatedPlane() {
        assertThrows(IllegalArgumentException::class.java) { CaptureFrameLayout.from(2, 1, 8, 3) }
        val layout = CaptureFrameLayout.from(1, 2, 12, 4)
        assertThrows(IllegalArgumentException::class.java) { copyTightlyPackedPixels(ByteBuffer.allocate(15), layout) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFramesBeyondTheAllocationBound() {
        CaptureFrameLayout.from(width = 5_000, height = 5_000, rowStride = 20_000, pixelStride = 4)
    }
}
