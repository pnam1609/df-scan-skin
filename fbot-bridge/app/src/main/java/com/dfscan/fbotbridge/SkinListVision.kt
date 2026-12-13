package com.dfscan.fbotbridge

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.sqrt

/** Reads list geometry and remembers rendered row text without assigning names by position. */
object SkinListVision {
    const val MATCH_MIN = 0.965
    const val MATCH_GAP = 0.025
    // Motion requires multiple ordered anchors; tolerate raster phase changes only in that context.
    const val OVERLAP_MIN = 0.94
    private const val TEXT_X = 274
    private const val TEXT_RIGHT = 568
    private const val WIDTH = 128
    private const val HEIGHT = 20

    data class Row(
        val y: Int,
        val signature: DoubleArray,
        val focused: Boolean,
        val tapY: Int,
        val clipped: Boolean,
        val focusSignature: DoubleArray = signature
    )

    /** Returns observed text rows. Predicted gap rows without real text are not identities. */
    fun rows(scr: Bitmap, tierIv: Boolean = false): List<Row> {
        if (scr.width < 1600 || scr.height < 1000) return emptyList()
        val out = mutableListOf<Row>()
        for (range in SkinCode.barRanges(scr, tierIv)) {
            val text = textSignature(scr, range[0], tierIv = tierIv) ?: continue
            val y = minOf(range[0], text.first - 4)
            if (out.lastOrNull()?.let { abs(it.y - y) < 40 } == true) continue
            out.add(Row(y, text.second, hasFocus(scr, y), minOf(y + 90, 1040), y < 270 || y + 165 > 1040,
                textSignature(scr, range[0], fixedFocusCrop = true, tierIv = tierIv)?.second ?: text.second))
        }
        return out
    }

    private fun white(c: Int): Boolean {
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        return minOf(r, g, b) >= 180 && maxOf(r, g, b) - minOf(r, g, b) <= 30
    }

    private fun brown(c: Int): Boolean {
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        return r in 50..90 && g in 33..66 && b in 20..52 && r - b >= 12 && r >= g && g >= b
    }

    /** Text masks ignore selection borders and the changing weapon preview behind the list. */
    private fun textSignature(scr: Bitmap, barY: Int, fixedFocusCrop: Boolean = false, tierIv: Boolean = false): Pair<Int, DoubleArray>? {
        val top = maxOf(150, barY - 14)
        val bottom = minOf(1040, scr.height, barY + 33)
        val width = TEXT_RIGHT - TEXT_X
        if (bottom - top < 8) return null
        val pixels = IntArray(width * (bottom - top))
        scr.getPixels(pixels, 0, width, TEXT_X, top, width, bottom - top)
        if (pixels.count { if (tierIv) SkinCode.isTierIvBar(it) else brown(it) } < pixels.size * 0.12) return null
        val counts = IntArray(bottom - top)
        for (y in counts.indices) for (x in 0 until width) {
            if (white(pixels[y * width + x])) counts[y]++
        }
        var start = -1
        var bestStart = -1
        var bestLength = 0
        // Sparse descenders belong to the glyph; dropping them changes crop height after focus.
        for (y in 0..counts.size) {
            val on = y < counts.size && counts[y] >= 2 && counts[y] < width * 0.75
            if (on && start < 0) start = y
            if (!on && start >= 0) {
                if (y - start > bestLength) {
                    bestStart = start
                    bestLength = y - start
                }
                start = -1
            }
        }
        if (bestLength < 8) return null
        // Preserve antialias coverage: a fractional scroll changes edge brightness,
        // so thresholding the glyph to black/white makes the same text look different.
        // The fixed bar-relative crop preserves glyph alignment across focus redraws and fractional motion.
        val signatureStart = if (fixedFocusCrop) (barY + 4 - top).coerceAtLeast(0) else bestStart
        val signatureHeight = if (fixedFocusCrop) minOf(24, bottom - top - signatureStart) else bestLength
        val mask = IntArray(width * signatureHeight) { i ->
            val c = pixels[signatureStart * width + i]
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val lo = minOf(r, g, b)
            val value = if (maxOf(r, g, b) - lo <= 40) ((lo - 80) * 255 / 160).coerceIn(0, 255) else 0
            Color.rgb(value, value, value)
        }
        val bmp = Bitmap.createBitmap(mask, width, signatureHeight, Bitmap.Config.ARGB_8888)
        val small = Bitmap.createScaledBitmap(bmp, WIDTH, HEIGHT, true)
        val scaled = IntArray(WIDTH * HEIGHT)
        small.getPixels(scaled, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        if (small !== bmp) small.recycle()
        bmp.recycle()
        val signature = DoubleArray(scaled.size) { Color.red(scaled[it]) / 255.0 }
        val norm = sqrt(signature.sumOf { it * it })
        if (norm < 1e-6) return null
        for (i in signature.indices) signature[i] /= norm
        return top + bestStart to signature
    }

    /** Both long side edges and a horizontal edge must agree with this row. */
    private fun hasFocus(scr: Bitmap, y: Int): Boolean {
        val top = y + 22
        val bottom = minOf(y + 145, 1038, scr.height - 1)
        if (bottom - top < 20) return false
        fun side(xs: IntRange): Double {
            var best = 0.0
            for (x in xs) {
                var hits = 0
                for (yy in top until bottom) if (white(scr.getPixel(x, yy))) hits++
                best = maxOf(best, hits.toDouble() / (bottom - top))
            }
            return best
        }
        if (side(261..266) < 0.72 || side(612..617) < 0.72) return false
        for (yy in maxOf(150, y - 12)..minOf(y + 2, scr.height - 1)) {
            var hits = 0
            for (x in 268 until 612) if (white(scr.getPixel(x, yy))) hits++
            if (hits >= 344 * 0.8) return true
        }
        return false
    }

    fun similarity(a: DoubleArray, b: DoubleArray): Double {
        if (a.size != b.size) return -1.0
        var score = 0.0
        for (i in a.indices) score += a[i] * b[i]
        return score
    }

    /** Compare a focused card without letting glyph edge rasterization change its crop height. */
    fun focusSimilarity(before: Row, after: Row): Double = maxOf(
        similarity(before.signature, after.signature), similarity(before.focusSignature, after.focusSignature)
    )

    /** Stable means the same observed text occupies the same positions, not just the same row count. */
    fun sameWindow(before: List<Row>, after: List<Row>): Boolean =
        before.size >= 2 && before.size == after.size && before.zip(after).all { (a, b) ->
            abs(a.y - b.y) <= 2 && similarity(a.signature, b.signature) >= MATCH_MIN
        }

    /** Focus redraws may alter glyph edges; two unchanged neighbours still anchor the window. */
    fun sameWindowWithAnchors(before: List<Row>, after: List<Row>): Boolean {
        if (sameWindow(before, after)) return true
        if (before.size < 3 || before.size != after.size) return false
        val pairs = before.zip(after)
        if (pairs.any { (a, b) -> abs(a.y - b.y) > 2 }) return false
        if (pairs.count { (a, b) -> a.focused == b.focused && similarity(a.signature, b.signature) >= MATCH_MIN } < 2) return false
        return pairs.all { (a, b) -> similarity(a.signature, b.signature) >= OVERLAP_MIN ||
            (a.focused != b.focused && focusSimilarity(a, b) >= OVERLAP_MIN) }
    }

    /** Returns measured vertical motion only when two unambiguous row matches agree. */
    fun overlapShift(before: List<Row>, after: List<Row>): Int? =
        overlapShift(before, after, Row::signature) ?: overlapShift(before, after, Row::focusSignature)

    private fun overlapShift(before: List<Row>, after: List<Row>, signatureOf: (Row) -> DoubleArray): Int? {
        val matches = mutableListOf<Pair<Int, Int>>()
        for ((i, row) in before.withIndex()) {
            val signature = signatureOf(row)
            val scores = after.mapIndexed { j, candidate -> j to similarity(signature, signatureOf(candidate)) }
                .sortedByDescending { it.second }
            val best = scores.firstOrNull() ?: continue
            if (best.second < OVERLAP_MIN || best.second - (scores.getOrNull(1)?.second ?: 0.0) < MATCH_GAP) continue
            val target = signatureOf(after[best.first])
            val reverse = before.mapIndexed { j, candidate -> j to similarity(signatureOf(candidate), target) }
                .sortedByDescending { it.second }
            if (reverse[0].first != i || reverse[0].second - (reverse.getOrNull(1)?.second ?: 0.0) < MATCH_GAP) continue
            matches.add(i to best.first)
        }
        if (matches.size < 2 || matches.zipWithNext().any { (a, b) -> a.second >= b.second }) return null
        val shifts = matches.map { after[it.second].y - before[it.first].y }.sorted()
        val median = shifts[shifts.size / 2]
        return if (shifts.all { abs(it - median) <= 4 }) median else null
    }
}
