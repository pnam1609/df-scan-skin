package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File

/**
 * Identifies WHICH tier-V skin a listing grid belongs to, without OCR.
 *
 * The name strip (top-left of the grid's first cell) is cropped at scan time and
 * compared to templates learned earlier. A new strip that matches nothing is saved
 * as a new template ("Skin #N") and can be named later from the Telegram dump.
 */
object SkinIdentity {

    private const val DIR = "skin_tpl"
    private const val CW = 128   // canonical width
    private const val CH = 32    // canonical height

    private fun dir(ctx: Context) = File(ctx.filesDir, DIR).apply { mkdirs() }

    fun templates(ctx: Context): Map<String, File> {
        val out = mutableMapOf<String, File>()
        dir(ctx).listFiles()?.forEach { f ->
            if (f.name.endsWith(".png")) out[f.nameWithoutExtension] = f
        }
        return out
    }

    private fun canonical(bmp: Bitmap): DoubleArray? {
        if (bmp.width < 8 || bmp.height < 6) return null
        val scaled = Bitmap.createScaledBitmap(bmp, CW, CH, true)
        val px = IntArray(CW * CH)
        scaled.getPixels(px, 0, CW, 0, 0, CW, CH)
        scaled.recycle()
        val v = DoubleArray(px.size) { i ->
            val c = px[i]
            ((Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10).toDouble()
        }
        var mean = 0.0
        for (x in v) mean += x
        mean /= v.size
        var norm = 0.0
        for (i in v.indices) {
            v[i] -= mean
            norm += v[i] * v[i]
        }
        norm = Math.sqrt(norm)
        if (norm < 1e-6) return null
        for (i in v.indices) v[i] /= norm
        return v
    }

    /**
     * Returns the template key for this name strip. Saves a new template and
     * returns its key when nothing matches (<= 0.90). A BLANK strip (grid with no
     * listings / transition frame) returns "0" and is never stored — blank strips
     * all look alike and would otherwise become a bogus "skin".
     */
    fun identify(ctx: Context, strip: Bitmap): String {
        // blank check: a name strip has strong contrast between glyphs and bar
        val px = IntArray(strip.width * strip.height)
        strip.getPixels(px, 0, strip.width, 0, 0, strip.width, strip.height)
        var lo = 255; var hi = 0
        for (c in px) {
            val l = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
            if (l < lo) lo = l
            if (l > hi) hi = l
        }
        if (hi - lo < 45) return "0"        // flat bar = no text
        val cv = canonical(trim(strip)) ?: return "0"
        var bestKey = ""
        var bestScore = -1.0
        // numeric key order + strict '>' => ties resolve to the LOWEST key, so a
        // duplicated template can never alternate between keys across scans
        val sorted = templates(ctx).entries.sortedBy { it.key.toIntOrNull() ?: 999 }
        for ((key, f) in sorted) {
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: continue
            val tv = canonical(trim(bmp)) ?: continue
            var s = 0.0
            for (i in cv.indices) s += cv[i] * tv[i]
            if (s > bestScore) { bestScore = s; bestKey = key }
        }
        if (bestKey.isNotEmpty() && bestScore >= 0.90) return bestKey
        val next = ((templates(ctx).keys.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
        try {
            File(dir(ctx), "$next.png").outputStream().use {
                strip.compress(Bitmap.CompressFormat.PNG, 92, it)
            }
            android.util.Log.i("FBOT", "skin template moi: #$next (best=$bestScore)")
        } catch (e: Exception) {
        }
        return next
    }

    /**
     * Tight crop around the rendered text. The crate title is CENTERED, so a fixed
     * box shifts/cuts the glyphs depending on title length and capture timing —
     * that produced duplicate templates for one skin (#7≈#9, #8≈#10, #11≈#12).
     */
    private fun trim(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        if (w < 8 || h < 8) return bmp
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        var maxL = 0
        for (c in px) {
            val l = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
            if (l > maxL) maxL = l
        }
        val thr = (maxL * 70) / 100
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = px[y * w + x]
                val l = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
                if (l > thr) {
                    if (x < x0) x0 = x
                    if (x > x1) x1 = x
                    if (y < y0) y0 = y
                    if (y > y1) y1 = y
                }
            }
        }
        if (x1 <= x0 || y1 <= y0) return bmp
        return try {
            Bitmap.createBitmap(bmp, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
        } catch (e: Exception) {
            bmp
        }
    }


    /**
     * Coarse signature of the crate screen's big title, used to check that tapping
     * a list row really SELECTED A DIFFERENT skin. The list fling sometimes does not
     * move (or bounces back), and the old code then opened the same skin again
     * (2026-11-07: Vector scanned twice, M4A1 never reached).
     */
    fun titleVector(scr: Bitmap): DoubleArray? {
        val t = cropTitle(scr) ?: return null
        val trimmed = trim(t)
        return canonical(trimmed)
    }




    /**
     * Background-invariant signature of a name strip: crop the text band, resize,
     * then BINARISE the glyphs (white text) so the item image behind the bar cannot
     * change the signature. (Two MK4 renders differing only in background scored
     * below the match threshold and the skin was skipped — 2026-11-08.)
     */
    fun textSignature(strip: Bitmap): DoubleArray? {
        val x0 = 0
        val y0 = (strip.height * 12) / 100
        val x1 = (strip.width * 92) / 100
        // The weapon artwork starts below the name; including it made different variants disagree.
        val y1 = minOf((strip.height * 88) / 100, y0 + 23)
        if (x1 - x0 < 40 || y1 - y0 < 8) return null
        val crop = try { Bitmap.createBitmap(strip, x0, y0, x1 - x0, y1 - y0) } catch (e: Exception) { return null }
        val w = 128
        val h = 16
        val sc = Bitmap.createScaledBitmap(crop, w, h, true)
        val px = IntArray(w * h)
        sc.getPixels(px, 0, w, 0, 0, w, h)
        val v = DoubleArray(px.size)
        for (i in px.indices) {
            val c = px[i]
            val l = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
            v[i] = if (l > 185) 1.0 else 0.0
        }
        var sum = 0.0
        for (x in v) sum += x
        if (sum < 5.0) return null          // no white text at all
        return v
    }

    /** Bit overlap of two binarised signatures (1.0 = identical glyphs). */
    fun textScore(a: DoubleArray?, b: DoubleArray?): Double {
        if (a == null || b == null || a.size != b.size) return -1.0
        var inter = 0.0
        var union = 0.0
        for (i in a.indices) {
            if (a[i] > 0 && b[i] > 0) inter += 1.0
            if (a[i] > 0 || b[i] > 0) union += 1.0
        }
        return if (union < 1.0) -1.0 else inter / union
    }

    /**
     * Identifies the skin CODE from a listing name strip using the templates in
     * /sdcard/Android/data/<pkg>/files/skin_strip/<CODE>.png, with bundled fallback. This is the label
     * source that cannot disagree with the photo: it is read from the same screen.
     */
    private var stripCache: List<Pair<String, DoubleArray>>? = null

    private fun loadStrips(ctx: android.content.Context): List<Pair<String, DoubleArray>> {
        stripCache?.let { return it }
        val out = mutableListOf<Pair<String, DoubleArray>>()
        File(ctx.getExternalFilesDir(null), "skin_strip").listFiles()?.forEach { f ->
            if (!f.name.endsWith(".png")) return@forEach
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return@forEach
            textSignature(bmp)?.let { out.add(f.nameWithoutExtension to it) }
        }
        // Bundled templates cover newly supported codes; local calibration keeps priority.
        for (name in ctx.assets.list("skin_strip").orEmpty()) {
            if (!name.endsWith(".png") || out.any { it.first == name.removeSuffix(".png") }) continue
            val bmp = ctx.assets.open("skin_strip/$name").use { BitmapFactory.decodeStream(it) } ?: continue
            try { textSignature(bmp)?.let { out.add(name.removeSuffix(".png") to it) } }
            finally { bmp.recycle() }
        }
        stripCache = out
        return out
    }

    fun identifyCode(ctx: android.content.Context, strip: Bitmap): String {
        val cv = textSignature(strip) ?: return "?"
        var best = -1.0
        var code = "?"
        for ((name, tv) in loadStrips(ctx)) {
            val sc = textScore(cv, tv)
            if (sc > best) { best = sc; code = name }
        }
        if (best < 0.80) android.util.Log.i("FBOT", "strip match best=%.3f code=%s".format(best, code))
        return if (best >= 0.62) code else "?"
    }

    /** Signature of a listing name strip, comparable with [similarity]. */
    fun stripSignature(strip: Bitmap): DoubleArray? = canonical(trim(strip))

    /** Cosine similarity of two signatures (1.0 = identical). */

    fun similarity(a: DoubleArray?, b: DoubleArray?): Double {
        if (a == null || b == null || a.size != b.size) return -1.0
        var s = 0.0
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /**
     * Name strip of the listing grid's first cell (same text on every cell).
     * Kept for fallback; the primary identity is now the big crate-screen title.
     */
    fun stripBox(): IntArray = intArrayOf(272, 192, 945, 240)

    /**
     * Big title on the DELUXE CRATE screen ("MK4 SUBMACHINE GUN - VELOCITY"),
     * measured 2026-11-05. Unlike the listing-grid strip it exists even when the
     * skin has no listings at all, so one pass can learn every tier-V skin.
     */
    fun titleBox(): IntArray = intArrayOf(520, 166, 1660, 258)

    fun cropTitle(scr: Bitmap): Bitmap? = try {
        Bitmap.createBitmap(scr, titleBox()[0], titleBox()[1],
            titleBox()[2] - titleBox()[0], titleBox()[3] - titleBox()[1])
    } catch (e: Exception) {
        null
    }

    fun cropStrip(scr: Bitmap): Bitmap? = try {
        Bitmap.createBitmap(scr, stripBox()[0], stripBox()[1],
            stripBox()[2] - stripBox()[0], stripBox()[3] - stripBox()[1])
    } catch (e: Exception) {
        null
    }
}
