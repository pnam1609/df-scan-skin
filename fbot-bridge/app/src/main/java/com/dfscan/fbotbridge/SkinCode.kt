package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File

/**
 * Reads the WEAPON CODE from the orange title bar of each row in the DELUXE CRATE
 * list ("MK4 Submachine Gun - …" -> "MK4"). The code is matched by image, so no
 * character OCR is needed; templates live in
 * /sdcard/Android/data/<pkg>/files/skin_code/<CODE>.png.
 *
 * This is the identity the user asked for (2026-11-07): read the row first, then
 * tap it — instead of guessing a position in the list.
 */
object SkinCode {

    private const val BAR_X = 266   // bar starts at 270       // left edge of the title bar
    private const val BAR_RIGHT = 570   // bar ends at ~570 (NOT 700)
    private const val CW = 96
    private const val CH = 16

    fun dir(ctx: Context): File = File(ctx.getExternalFilesDir(null), "skin_code").apply { mkdirs() }

    private fun isBar(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return r in 50..90 && g in 33..66 && b in 20..52 && (r - b) >= 12 && r >= g && g >= b
    }

    internal fun isTierIvBar(pixel: Int): Boolean {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return r in 41..110 && g in 29..98 && b in 54..138 && r - g >= 3 && b - r >= 6 && b - g >= 15
    }

    /**
     * Y ranges of the visible title bars, top to bottom. The bar spans x 270..570
     * and white text covers ~30% of it, so a row counts as a bar when >=30% of the
     * sampled pixels are brown (an item image can cover the bar's right end).
     */
    fun barRanges(scr: Bitmap, tierIv: Boolean = false): List<IntArray> {
        val out = mutableListOf<IntArray>()
        val xs = (272 until 566 step 8).filter { it < scr.width }
        var run = -1
        for (y in 150 until scr.height - 3) {
            var hits = 0
            for (x in xs) {
                val pixel = scr.getPixel(x, y)
                if (if (tierIv) isTierIvBar(pixel) else isBar(pixel)) hits++
            }
            val on = hits >= (xs.size * 30) / 100
            if (on && run < 0) run = y
            else if (!on && run >= 0) {
                out.add(intArrayOf(run, y))
                run = -1
            }
        }
        if (run >= 0) out.add(intArrayOf(run, scr.height))
        // Merge glyph-split brown runs before checking height, so lowercase text cannot erase a bar.
        val segments = mutableListOf<IntArray>()
        for (r in out) {
            val last = segments.lastOrNull()
            if (last != null && r[0] - last[1] <= 6) last[1] = r[1] else segments.add(r)
        }
        val merged = segments.filter { it[1] - it[0] >= 14 }
        // FILL GAPS: a row's bar can be hidden by the item image (Vector, 2026-11-07),
        // so when two bars sit ~2 rows apart, add the missing one at the midpoint.
        if (merged.size >= 2) {
            val gaps = merged.zipWithNext { a, b -> b[0] - a[0] }.filter { it in 120..260 }
            val pitch = if (gaps.isNotEmpty()) gaps.sorted()[gaps.size / 2] else 180
            val filled = mutableListOf<IntArray>()
            filled.add(merged[0])
            for (i in 1 until merged.size) {
                var prev = filled.last()
                var cur = merged[i]
                while (cur[0] - prev[0] > (pitch * 3) / 2) {
                    val h = (prev[1] - prev[0]).coerceAtLeast(20)
                    val y0 = prev[0] + pitch
                    if (y0 + h > scr.height - 4) break
                    val synth = intArrayOf(y0, y0 + h)
                    filled.add(synth)
                    prev = synth
                }
                filled.add(cur)
            }
            return filled.filter { it[1] - it[0] >= 12 }
        }
        return merged
    }

    private fun canonical(bmp: Bitmap): DoubleArray? {
        if (bmp.width < 8 || bmp.height < 6) return null
        val g = Bitmap.createScaledBitmap(bmp, CW, CH, true)
        val px = IntArray(CW * CH)
        g.getPixels(px, 0, CW, 0, 0, CW, CH)
        g.recycle()
        val v = DoubleArray(px.size) { i ->
            val c = px[i]
            ((Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10).toDouble()
        }
        var m = 0.0
        for (x in v) m += x
        m /= v.size
        var n = 0.0
        for (i in v.indices) { v[i] -= m; n += v[i] * v[i] }
        n = Math.sqrt(n)
        if (n < 1e-6) return null
        for (i in v.indices) v[i] /= n
        return v
    }

    /** Crops the bar exactly like the stored templates were cropped (270..570). */
    private fun cropBar(scr: Bitmap, range: IntArray): Bitmap? = try {
        val y0 = range[0].coerceAtLeast(0)
        val y1 = (range[1] + 2).coerceAtMost(scr.height)
        Bitmap.createBitmap(scr, BAR_X + 4, y0, BAR_RIGHT - BAR_X - 4, y1 - y0)
    } catch (e: Exception) {
        null
    }

    // decoding 14 PNGs on every call made a scan step take ~30 s; cache them
    private var tplCache: List<Pair<String, DoubleArray>>? = null

    private fun loadTemplates(ctx: Context): List<Pair<String, DoubleArray>> {
        tplCache?.let { return it }
        val out = mutableListOf<Pair<String, DoubleArray>>()
        dir(ctx).listFiles()?.forEach { f ->
            if (!f.name.endsWith(".png")) return@forEach
            val b = BitmapFactory.decodeFile(f.absolutePath) ?: return@forEach
            canonical(b)?.let { out.add(f.nameWithoutExtension to it) }
        }
        tplCache = out
        return out
    }

    /** All visible rows as (y of the bar, code or "?"). */
    fun visibleRows(ctx: Context, scr: Bitmap): List<Pair<Int, String>> {
        val tpls = loadTemplates(ctx)
        val out = mutableListOf<Pair<Int, String>>()
        for (r in barRanges(scr)) {
            var best = -1.0
            var code = "?"
            // a bar at the screen edge can be cut by 1-3 px, which spoils the match —
            // retry with small vertical offsets before giving up (2026-11-08)
            for (dy in intArrayOf(0, 2, -2, 4, -4)) {
                val rr = intArrayOf(r[0] + dy, r[1] + dy)
                val crop = cropBar(scr, rr) ?: continue
                val cv = canonical(crop) ?: continue
                for ((k, t) in tpls) {
                    if (t.size != cv.size) continue
                    var sc = 0.0
                    for (i in cv.indices) sc += cv[i] * t[i]
                    if (sc > best) { best = sc; code = k }
                }
                if (best >= 0.90) break
            }
            out.add(r[0] to (if (best >= 0.88) code else "?"))
        }
        return out
    }
}
