package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.json.JSONObject
import java.io.File

/**
 * Reads the grade badge in the bottom-left of a listing cell: "Elite | S",
 * "Elite | A", … The letter is classified against templates learned from real
 * frames (no OCR) — the same technique as the skin names.
 */
object SkinGrade {

    private const val DIR = "skin_grade"
    private const val CW = 24
    private const val CH = 32
    private const val PREFS = "fbot_accounts"

    private fun dir(ctx: Context) = File(ctx.filesDir, DIR).apply { mkdirs() }

    fun templates(ctx: Context): Map<String, File> {
        val out = mutableMapOf<String, File>()
        dir(ctx).listFiles()?.forEach { if (it.name.endsWith(".png")) out[it.nameWithoutExtension] = it }
        return out
    }

    fun names(ctx: Context): Map<String, String> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("grade_names", "{}") ?: "{}"
        val out = mutableMapOf<String, String>()
        try {
            val o = JSONObject(raw)
            for (k in o.keys()) out[k] = o.optString(k, k)
        } catch (e: Exception) {
        }
        return out
    }

    fun setName(ctx: Context, key: String, name: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val o = try { JSONObject(p.getString("grade_names", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        o.put(key, name)
        p.edit().putString("grade_names", o.toString()).commit()
    }

    /** Letter box inside a listing cell: the "Elite | X" line at its bottom-left. */
    fun gradeBox(cx0: Int, cx1: Int, cy1: Int): IntArray {
        // validated on listings1.png 2026-11-05: the letter sits ~60..140 px from
        // the cell's left edge and ~14..60 px above its bottom
        return intArrayOf(cx0 + 60, cy1 - 60, cx0 + 140, cy1 - 14)
    }

    private fun canonical(bmp: Bitmap): DoubleArray? {
        if (bmp.width < 6 || bmp.height < 8) return null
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

    /** Returns the letter ("S", "A", …) or a template key while unlabelled. */
    fun read(ctx: Context, cell: Bitmap): String {
        val cv = canonical(cell) ?: return "?"
        var bestKey = ""
        var best = -1.0
        for ((key, f) in templates(ctx).entries.sortedBy { it.key }) {
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: continue
            val tv = canonical(bmp) ?: continue
            var s = 0.0
            for (i in cv.indices) s += cv[i] * tv[i]
            if (s > best) { best = s; bestKey = key }
        }
        if (bestKey.isNotEmpty() && best >= 0.90) {
            return names(ctx)[bestKey] ?: bestKey
        }
        val next = ((templates(ctx).keys.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
        try {
            File(dir(ctx), "$next.png").outputStream().use {
                cell.compress(Bitmap.CompressFormat.PNG, 92, it)
            }
            android.util.Log.i("FBOT", "grade template moi: #$next (best=$best)")
        } catch (e: Exception) {
        }
        return "#$next"
    }
}
