package com.dfscan.fbotbridge

import android.graphics.Bitmap
import kotlin.math.abs

/** Compare stash motion without including the SORT button or stash sidebar. */
object StashVision {
    private const val LEFT = 1200
    private const val TOP = 156
    private const val RIGHT = 2194
    private const val BOTTOM = 954

    /** Sample 7x7 mean-luma patches inside the observed 2400x1080 stash grid. */
    fun signature(screen: Bitmap): IntArray {
        if (screen.width < RIGHT || screen.height < BOTTOM) return IntArray(0)
        val width = RIGHT - LEFT
        val pixels = IntArray(width * (BOTTOM - TOP))
        screen.getPixels(pixels, 0, width, LEFT, TOP, width, BOTTOM - TOP)
        val values = IntArray(42 * 33)
        var index = 0
        for (y in 160 until 950 step 24) {
            for (x in 1204 until 2190 step 24) {
                var sum = 0
                for (yy in y - 3..y + 3) for (xx in x - 3..x + 3) {
                    val color = pixels[(yy - TOP) * width + xx - LEFT]
                    sum += (((color ushr 16) and 255) * 3 + ((color ushr 8) and 255) * 6 + (color and 255)) / 10
                }
                values[index++] = sum / 49
            }
        }
        return values
    }

    /** Allow tiny render noise; real measured scrolls change many patches by much more. */
    fun sameWindow(a: IntArray, b: IntArray): Boolean {
        if (a.isEmpty() || a.size != b.size) return false
        var total = 0L
        var changed = 0
        for (index in a.indices) {
            val delta = abs(a[index] - b[index])
            total += delta
            if (delta > 6) changed++
        }
        return total <= a.size.toLong() && changed * 100 <= a.size
    }
}
