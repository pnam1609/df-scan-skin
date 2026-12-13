package vn.dfscanskin.app.platform.capture

import java.nio.ByteBuffer

/** Validates ImageReader plane geometry and copies visible RGBA pixels without row padding. */
internal data class CaptureFrameLayout(
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val pixelStride: Int,
    val rowBytes: Int,
    val tightlyPackedBytes: Int,
    val requiredPlaneBytes: Long,
) {
    companion object {
        private const val MAX_FRAME_BYTES = 64L * 1024 * 1024

        fun from(width: Int, height: Int, rowStride: Int, pixelStride: Int): CaptureFrameLayout {
            require(width > 0 && height > 0 && rowStride > 0 && pixelStride == 4)
            val rowBytes = Math.multiplyExact(width.toLong(), pixelStride.toLong())
            require(rowStride.toLong() >= rowBytes)
            val packedBytes = Math.multiplyExact(rowBytes, height.toLong())
            require(packedBytes <= MAX_FRAME_BYTES) { "Frame exceeds the memory bound" }
            val requiredPlaneBytes = Math.addExact(
                Math.multiplyExact(height - 1L, rowStride.toLong()),
                rowBytes,
            )
            require(requiredPlaneBytes <= MAX_FRAME_BYTES)
            return CaptureFrameLayout(
                width,
                height,
                rowStride,
                pixelStride,
                rowBytes.toInt(),
                packedBytes.toInt(),
                requiredPlaneBytes,
            )
        }
    }
}

internal fun copyTightlyPackedPixels(source: ByteBuffer, layout: CaptureFrameLayout): ByteArray {
    val input = source.duplicate()
    val start = input.position().toLong()
    val end = Math.addExact(start, layout.requiredPlaneBytes)
    require(end <= input.limit().toLong()) { "Image plane is truncated" }
    val output = ByteArray(layout.tightlyPackedBytes)
    for (row in 0 until layout.height) {
        val sourceOffset = Math.addExact(start, Math.multiplyExact(row.toLong(), layout.rowStride.toLong()))
        input.position(sourceOffset.toInt())
        input.get(output, row * layout.rowBytes, layout.rowBytes)
    }
    return output
}
