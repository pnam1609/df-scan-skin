package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color

/**
 * Pure-Kotlin template matching: grayscale, downscale 4x for a coarse scan,
 * then refine at full resolution around the best coarse hit.
 * Fast enough for 2400x1080 screens without OpenCV.
 */
object Vision {

    private val anchorCache = mutableMapOf<String, Bitmap?>()

    fun loadAnchor(ctx: Context, name: String): Bitmap? {
        if (anchorCache.containsKey(name)) return anchorCache[name]
        val bmp = try {
            ctx.assets.open("anchors/$name.png").use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
        anchorCache[name] = bmp
        return bmp
    }

    data class Match(val score: Double, val cx: Int, val cy: Int)

    private fun toGray(bmp: Bitmap, div: Int): IntArray {
        val w = bmp.width / div
        val h = bmp.height / div
        val out = IntArray(w * h)
        val px = IntArray(w * div * h * div)
        bmp.getPixels(px, 0, w * div, 0, 0, w * div, h * div)
        for (gy in 0 until h) {
            for (gx in 0 until w) {
                // average the div x div block
                var sum = 0
                var cnt = 0
                for (yy in 0 until div) {
                    val row = (gy * div + yy) * (w * div)
                    for (xx in 0 until div) {
                        val c = px[row + gx * div + xx]
                        sum += (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
                        cnt++
                    }
                }
                out[gy * w + gx] = sum / cnt
            }
        }
        return out
    }

    private fun grayAt(bmp: Bitmap, x: Int, y: Int): Int {
        val c = bmp.getPixel(x, y)
        return (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
    }

    /** Returns best match (score 0..1, center in screen coords) or null if below threshold. */
    fun find(screen: Bitmap, tpl: Bitmap, threshold: Double = 0.80): Match? = findIn(
        screen, tpl, 0, 0, screen.width, screen.height, threshold
    )

    /**
     * Region-limited match; returned center is in FULL-SCREEN coordinates.
     *
     * [pad] widens the search box around the region by that many pixels. The
     * default (half the template) lets a template that straddles the region
     * border still match, but it also reaches into a neighbouring card — card
     * scanners pass pad = 0 so a state can never leak across cards.
     */
    fun findIn(
        screen: Bitmap, tpl: Bitmap,
        rx0: Int, ry0: Int, rx1: Int, ry1: Int,
        threshold: Double = 0.80,
        pad: Int = -1
    ): Match? {
        val padPx = if (pad >= 0) pad else tpl.width.coerceAtLeast(tpl.height) / 2
        val cx0 = maxOf(0, rx0 - padPx)
        val cy0 = maxOf(0, ry0 - padPx)
        val cx1 = minOf(screen.width, rx1 + padPx)
        val cy1 = minOf(screen.height, ry1 + padPx)
        if (cx1 - cx0 < tpl.width || cy1 - cy0 < tpl.height) return null
        val region = Bitmap.createBitmap(screen, cx0, cy0, cx1 - cx0, cy1 - cy0)
        val m = matchScaled(region, tpl, threshold) ?: return null
        return Match(m.score, m.cx + cx0, m.cy + cy0)
    }

    private fun matchScaled(screen: Bitmap, tpl: Bitmap, threshold: Double): Match? {
        val div = 4
        val sW = screen.width / div
        val sH = screen.height / div
        val tW = tpl.width / div
        val tH = tpl.height / div
        if (sW < tW || sH < tH) return null
        val s = toGray(screen, div)
        val t = toGray(tpl, div)
        var bestScore = -1.0
        var bestX = 0
        var bestY = 0
        // template stats for normalized correlation (TRUE NCC, score 0..1)
        var tMean = 0.0
        for (v in t) tMean += v
        tMean /= t.size
        var sumB2 = 0.0
        for (v in t) sumB2 += (v - tMean) * (v - tMean)
        if (sumB2 < 1.0) return null

        for (cy in 0..(sH - tH)) {
            for (cx in 0..(sW - tW)) {
                var sMean = 0.0
                var idx = 0
                for (yy in 0 until tH) {
                    val row = (cy + yy) * sW + cx
                    for (xx in 0 until tW) {
                        sMean += s[row + xx]
                        idx++
                    }
                }
                sMean /= t.size
                var num = 0.0
                var den = 0.0
                for (yy in 0 until tH) {
                    val row = (cy + yy) * sW + cx
                    for (xx in 0 until tW) {
                        val a = s[row + xx] - sMean
                        val b = t[yy * tW + xx] - tMean
                        num += a * b
                        den += a * a
                    }
                }
                val score = if (den < 1.0) 0.0 else num / Math.sqrt(den * sumB2)
                if (score > bestScore) {
                    bestScore = score
                    bestX = cx
                    bestY = cy
                }
            }
        }
        if (bestScore < threshold * 0.9) return null

        // refine at full resolution around the best coarse hit
        val fx = bestX * div
        val fy = bestY * div
        val refW = tpl.width
        val refH = tpl.height
        val searchR = div * 2
        // precompute the subsampled template (every 2nd pixel)
        val tSubW = (refW + 1) / 2
        val tSubH = (refH + 1) / 2
        val tSub = IntArray(tSubW * tSubH)
        for (ty in 0 until tSubH) {
            for (tx in 0 until tSubW) tSub[ty * tSubW + tx] = grayAt(tpl, tx * 2, ty * 2)
        }
        var tSubMean = 0.0
        for (v in tSub) tSubMean += v
        tSubMean /= tSub.size
        var tSubB2 = 0.0
        for (v in tSub) tSubB2 += (v - tSubMean) * (v - tSubMean)
        if (tSubB2 < 1.0) return null

        var bestRef = -1.0
        var bx = fx
        var by = fy
        for (yy in maxOf(0, fy - searchR)..minOf(screen.height - refH - 1, fy + searchR)) {
            for (xx in maxOf(0, fx - searchR)..minOf(screen.width - refW - 1, fx + searchR)) {
                var num = 0.0
                var den = 0.0
                var sMean = 0.0
                for (ty in 0 until tSubH) {
                    for (tx in 0 until tSubW) {
                        sMean += grayAt(screen, xx + tx * 2, yy + ty * 2)
                    }
                }
                sMean /= tSub.size
                for (ty in 0 until tSubH) {
                    for (tx in 0 until tSubW) {
                        val a = grayAt(screen, xx + tx * 2, yy + ty * 2) - sMean
                        val b = tSub[ty * tSubW + tx] - tSubMean
                        num += a * b
                        den += a * a
                    }
                }
                val score = if (den < 1.0) 0.0 else num / Math.sqrt(den * tSubB2)
                if (score > bestRef) {
                    bestRef = score
                    bx = xx
                    by = yy
                }
            }
        }
        val finalScore = if (bestRef > 0) bestRef else bestScore
        if (finalScore < threshold) return null
        return Match(finalScore, bx + refW / 2, by + refH / 2)
    }

    /**
     * Multi-scale region search — for icons rendered at a different size than the
     * template (ledger icon captured from the OBTAINED popup vs the auction grid).
     * Tries a few template scales and returns the best-scoring match.
     * [scales] can be narrowed by callers that know the target's cell size: each
     * scale costs a full coarse pass, and the sell flow runs on a live phone.
     */
    fun findMultiScale(
        screen: Bitmap, tpl: Bitmap, threshold: Double,
        rx0: Int, ry0: Int, rx1: Int, ry1: Int,
        scales: FloatArray = DEFAULT_SCALES
    ): Match? {
        val pad = 40
        val cx0 = maxOf(0, rx0 - pad)
        val cy0 = maxOf(0, ry0 - pad)
        val cx1 = minOf(screen.width, rx1 + pad)
        val cy1 = minOf(screen.height, ry1 + pad)
        if (cx1 - cx0 < tpl.width / 2 || cy1 - cy0 < tpl.height / 2) return null
        val region = Bitmap.createBitmap(screen, cx0, cy0, cx1 - cx0, cy1 - cy0)
        var best: Match? = null
        var bestScore = -1.0
        for (s in scales) {
            val w = (tpl.width * s).toInt().coerceAtLeast(24)
            val h = (tpl.height * s).toInt().coerceAtLeast(24)
            if (w > region.width || h > region.height) continue
            val scaled = Bitmap.createScaledBitmap(tpl, w, h, true)
            val m = matchScaled(region, scaled, threshold) ?: continue
            if (m.score > bestScore) {
                bestScore = m.score
                best = Match(m.score, m.cx + cx0, m.cy + cy0)
            }
        }
        return best
    }

    /** Default scale set (broad, used by diagnostics/probes). */
    val DEFAULT_SCALES = floatArrayOf(1.0f, 0.85f, 0.7f, 0.55f, 1.15f, 1.3f, 1.5f, 1.75f, 2.0f)

    /** Armor in the sell grid renders between ~160px and ~380px from a 190px crop. */
    val ARMOR_SCALES = floatArrayOf(0.85f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    /** Yellow "!" badge detection: returns centers of bright-yellow blobs in a region. */
    fun findYellowBadges(screen: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        val visited = BooleanArray((x1 - x0) * (y1 - y0))
        val pts = mutableListOf<IntArray>()
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val c = screen.getPixel(x, y)
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                if (r > 180 && g > 140 && b < 110 && r > b + 90 && g > b + 40) {
                    pts.add(intArrayOf(x, y))
                }
            }
        }
        // cluster points (simple grid clustering)
        val clusters = mutableListOf<MutableList<IntArray>>()
        for (p in pts) {
            var placed = false
            for (cl in clusters) {
                val head = cl[0]
                if (Math.abs(head[0] - p[0]) < 60 && Math.abs(head[1] - p[1]) < 60) {
                    cl.add(p); placed = true; break
                }
            }
            if (!placed) clusters.add(mutableListOf(p))
        }
        for (cl in clusters) {
            if (cl.size < 120) continue
            var sx = 0; var sy = 0
            for (p in cl) { sx += p[0]; sy += p[1] }
            out.add(Pair(sx / cl.size, sy / cl.size))
        }
        return out
    }
}
