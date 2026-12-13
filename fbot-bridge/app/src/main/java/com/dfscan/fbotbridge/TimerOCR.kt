package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color

/**
 * Reads "HH:MM:SS" timers drawn by the game (UE4 surface, invisible to accessibility)
 * via glyph template matching against the digit templates in assets.
 *
 * Every glyph and every template is resampled to a fixed CANON_W x CANON_H grid
 * before the normalized correlation. That makes the score independent of the
 * glyph's on-screen size and — more importantly — independent of the platform
 * resampler: the old code scaled templates with Bitmap.createScaledBitmap, which
 * scored a clear "8" as "6" on some frames (08:30:45 read as 06:30:44), so the
 * bot stored a finish time two hours early.
 */
object TimerOCR {

    /** Canonical glyph grid (width x height) used for every comparison. */
    private const val CANON_W = 16
    private const val CANON_H = 24

    /** One template: char + zero-mean/unit-norm vector on the canonical grid. */
    private class Tpl(val ch: Char, val vec: DoubleArray)

    private var templates: List<Tpl>? = null

    private fun load(ctx: Context): List<Tpl> {
        templates?.let { return it }
        val out = mutableListOf<Tpl>()
        try {
            val files = ctx.assets.list("digits") ?: emptyArray()
            for (f in files) {
                if (!f.endsWith(".png")) continue
                val ch = if (f.startsWith("colon")) ':' else f[0]
                val bmp = ctx.assets.open("digits/$f").use { BitmapFactory.decodeStream(it) }
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                val gray = IntArray(w * h) { i ->
                    val c = px[i]
                    (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
                }
                out.add(Tpl(ch, canonical(gray, w, h)))
                bmp.recycle()
            }
        } catch (e: Exception) {
            android.util.Log.e("FBOT", "ocr templates", e)
        }
        templates = out
        return out
    }

    /** Bilinear resample to CANON_W x CANON_H, then zero-mean + unit-norm. */
    private fun canonical(gray: IntArray, w: Int, h: Int): DoubleArray {
        val out = DoubleArray(CANON_W * CANON_H)
        if (w <= 0 || h <= 0) return out
        for (y in 0 until CANON_H) {
            val sy = (y + 0.5) * h / CANON_H - 0.5
            val y0 = Math.floor(sy).toInt().coerceIn(0, h - 1)
            val y1 = (y0 + 1).coerceAtMost(h - 1)
            val fy = sy - y0
            for (x in 0 until CANON_W) {
                val sx = (x + 0.5) * w / CANON_W - 0.5
                val x0 = Math.floor(sx).toInt().coerceIn(0, w - 1)
                val x1 = (x0 + 1).coerceAtMost(w - 1)
                val fx = sx - x0
                val a = gray[y0 * w + x0] * (1 - fx) + gray[y0 * w + x1] * fx
                val b = gray[y1 * w + x0] * (1 - fx) + gray[y1 * w + x1] * fx
                out[y * CANON_W + x] = a * (1 - fy) + b * fy
            }
        }
        var mean = 0.0
        for (v in out) mean += v
        mean /= out.size
        var norm = 0.0
        for (i in out.indices) {
            out[i] -= mean
            norm += out[i] * out[i]
        }
        norm = Math.sqrt(norm)
        if (norm > 1e-6) for (i in out.indices) out[i] /= norm
        return out
    }

    /** Best char + score for one glyph bitmap. */
    private fun classify(glyph: Bitmap, tmpl: List<Tpl>): Pair<Char?, Double> {
        val gw = glyph.width
        val gh = glyph.height
        if (gw <= 0 || gh <= 0) return Pair(null, 0.0)
        val px = IntArray(gw * gh)
        glyph.getPixels(px, 0, gw, 0, 0, gw, gh)
        val gray = IntArray(gw * gh) { i ->
            val c = px[i]
            (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
        }
        val g = canonical(gray, gw, gh)
        var best: Char? = null
        var bestScore = -2.0
        for (t in tmpl) {
            var s = 0.0
            val v = t.vec
            for (i in g.indices) s += g[i] * v[i]
            if (s > bestScore) { bestScore = s; best = t.ch }
        }
        return Pair(if (bestScore > 0.55) best else null, bestScore)
    }

    /**
     * Read the first integer in a region (prices like "3,450" / "17,000").
     * Separators (`,` `.` narrow runs) are skipped, digits are joined.
     * Returns null when fewer than 2 digits could be classified.
     */
    fun readNumber(ctx: Context, screen: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Int? {
        val tmpl = load(ctx)
        if (tmpl.isEmpty()) return null
        // clamp to the bitmap: a stale/portrait frame during a transition used to
        // throw "x + width must be <= bitmap.width()" and kill the scan thread
        // (and the whole process with it) — see 2026-11-05 18:59 crash
        if (x0 < 0 || y0 < 0 || x1 > screen.width || y1 > screen.height) return null
        val w = x1 - x0
        val h = y1 - y0
        if (w <= 0 || h <= 0) return null
        val region = Bitmap.createBitmap(screen, x0, y0, w, h)
        val gray = IntArray(w * h)
        val px = IntArray(w * h)
        region.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            gray[i] = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
        }
        var maxL = 0
        for (v in gray) if (v > maxL) maxL = v
        val thr = if (maxL > 140) maxL * 55 / 100 else 100
        fun whiteish(i: Int): Boolean {
            val c = px[i]
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            return gray[i] > thr && Math.abs(r - g) < 45 && Math.abs(g - b) < 45
        }
        // text band = rows with enough bright pixels (skip the coin icon area by
        // taking the widest band that contains digit-shaped runs)
        val rowSum = IntArray(h)
        for (y in 0 until h) {
            var c = 0
            for (x in 0 until w) if (whiteish(y * w + x)) c++
            rowSum[y] = c
        }
        var bestBand: IntArray? = null
        var y = 0
        while (y < h) {
            if (rowSum[y] < 2) { y++; continue }
            var e = y
            while (e < h && rowSum[e] >= 2) e++
            if (bestBand == null || (e - y) > (bestBand[1] - bestBand[0])) bestBand = intArrayOf(y, e - 1)
            y = e
        }
        val band = bestBand ?: return null
        val yStart = band[0]
        val yEnd = band[1]
        val bandH = yEnd - yStart + 1
        if (bandH < 8 || bandH > 60) return null
        val col = IntArray(w)
        for (yy in yStart..yEnd) for (x in 0 until w) if (whiteish(yy * w + x)) col[x]++
        val runs = mutableListOf<Pair<Int, Int>>()
        var inRun = false
        var start = 0
        for (x in 0 until w) {
            if (col[x] > 0 && !inRun) { start = x; inRun = true }
            else if (col[x] == 0 && inRun) { runs.add(Pair(start, x)); inRun = false }
        }
        if (inRun) runs.add(Pair(start, w))
        val sb = StringBuilder()
        var scores = 0.0
        var digits = 0
        for ((a, b) in runs) {
            val gw = b - a
            if (gw < 4) continue // comma / dot separator
            val glyph = Bitmap.createBitmap(region, a, yStart, gw, bandH)
            val (ch, sc) = classify(glyph, tmpl)
            glyph.recycle()
            if (ch == null || !ch.isDigit()) continue
            sb.append(ch)
            scores += sc
            digits++
        }
        if (digits < 2) return null
        return sb.toString().toIntOrNull()
    }

    /**
     * Read "HH:MM:SS" from a region of the screen. Returns total seconds, or null.
     * The region may contain the item image hanging in from the top and the
     * wrench icon on the left — the text band is located dynamically as the
     * contiguous block of non-empty rows touching the bottom of the region.
     */
    fun readSeconds(ctx: Context, screen: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Long? {
        val tmpl = load(ctx)
        if (tmpl.isEmpty()) return null
        // stale/rotated frames must not throw out of a cropping call
        if (x0 < 0 || y0 < 0 || x1 > screen.width || y1 > screen.height) return null
        val w = x1 - x0
        val h = y1 - y0
        if (w <= 0 || h <= 0) return null
        val region = Bitmap.createBitmap(screen, x0, y0, w, h)
        val gray = IntArray(w * h)
        val px = IntArray(w * h)
        region.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            gray[i] = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
        }
        // adaptive threshold: the timer renders dim (body ~120-140 luminance even
        // when the brightest core reaches ~200) — a fixed 150 fragments the glyphs.
        // The wrench icon's YELLOW progress arc shares the text row — count only
        // colour-neutral (white/grey) pixels so the arc never enters the band.
        var maxL = 0
        for (v in gray) if (v > maxL) maxL = v
        val thr = if (maxL > 140) maxL * 60 / 100 else 110
        fun whiteish(i: Int): Boolean {
            val c = px[i]
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            return gray[i] > thr && Math.abs(r - g) < 40 && Math.abs(g - b) < 40
        }
        // locate the text band vertically (an item image above the timer is
        // separated from it by blank rows)
        val rowSum = IntArray(h)
        for (y in 0 until h) {
            var c = 0
            for (x in 0 until w) if (whiteish(y * w + x)) c++
            rowSum[y] = c
        }
        var yEnd = h - 1
        while (yEnd >= 0 && rowSum[yEnd] < 2) yEnd--
        if (yEnd < 0) return null
        var yStart = yEnd
        // a single noisy pixel row must not stretch the band into the item image
        while (yStart > 0 && rowSum[yStart - 1] >= 2 && yEnd - yStart < 38) yStart--
        val bandH = yEnd - yStart + 1
        if (bandH < 10 || bandH > 40) return null

        // column projection inside the text band
        val col = IntArray(w)
        for (y in yStart..yEnd) for (x in 0 until w) if (whiteish(y * w + x)) col[x]++
        val runs = mutableListOf<Pair<Int, Int>>()
        var inRun = false
        var start = 0
        for (x in 0 until w) {
            if (col[x] > 0 && !inRun) { start = x; inRun = true }
            else if (col[x] == 0 && inRun) { runs.add(Pair(start, x)); inRun = false }
        }
        if (inRun) runs.add(Pair(start, w))
        if (runs.size < 8) return null

        // The band can hold more than the timer: the wrench icon sits on the same
        // row and the craft screen prefixes "Time Left:". Scan every window of 8
        // runs and keep the one shaped like DD:DD:DD (colon = narrow run) with the
        // best glyph scores.
        var bestText: String? = null
        var bestAvg = -1.0
        for (i in 0..(runs.size - 8)) {
            val win = runs.subList(i, i + 8)
            val ws = win.map { it.second - it.first }
            var shapeOk = true
            for (k in 0 until 8) {
                val v = ws[k]
                if (k == 2 || k == 5) { if (v > 6) shapeOk = false }
                else if (v < 7 || v > 26) shapeOk = false
            }
            if (!shapeOk) continue
            val chars = StringBuilder(8)
            var sum = 0.0
            var ok = true
            for ((a, b) in win) {
                val gw = b - a
                if (gw <= 0) { ok = false; break }
                val glyph = Bitmap.createBitmap(region, a, yStart, gw, bandH)
                val (ch, sc) = classify(glyph, tmpl)
                glyph.recycle()
                if (ch == null) { ok = false; break }
                chars.append(ch)
                sum += sc
            }
            if (!ok) continue
            val s = chars.toString()
            if (!Regex("\\d{2}:\\d{2}:\\d{2}").matches(s)) continue
            val avg = sum / 8
            if (avg > bestAvg) { bestAvg = avg; bestText = s }
        }
        val s = bestText ?: return null
        val m = Regex("(\\d{2}):(\\d{2}):(\\d{2})").find(s) ?: return null
        val hh = m.groupValues[1].toLong()
        val mm = m.groupValues[2].toLong()
        val ss = m.groupValues[3].toLong()
        return hh * 3600 + mm * 60 + ss
    }
}
