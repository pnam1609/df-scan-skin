package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color

/** Reads the final grade letter using labelled crops reviewed from real marketplace frames. */
object MarketGradeOCR {
    private var templates: List<Pair<String, DoubleArray>>? = null

    private fun gray(pixel: Int): Int = (Color.red(pixel) * 3 + Color.green(pixel) * 6 + Color.blue(pixel)) / 10

    private fun load(ctx: Context): List<Pair<String, DoubleArray>> {
        templates?.let { return it }
        val out = mutableListOf<Pair<String, DoubleArray>>()
        for (grade in listOf("S", "A", "B", "C")) {
            val bitmap = ctx.assets.open("market_grades/$grade.png").use { BitmapFactory.decodeStream(it) } ?: continue
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            MarketPriceOCR.glyphVector(IntArray(pixels.size) { gray(pixels[it]) }, bitmap.width, bitmap.height)?.let { out.add(grade to it) }
            bitmap.recycle()
        }
        templates = out
        return out
    }

    /** Ignore the "Elite" suffix, separator and selected-card border; classify only the last letter. */
    fun read(ctx: Context, cell: Bitmap): String {
        val width = cell.width; val height = cell.height
        val pixels = IntArray(width * height)
        cell.getPixels(pixels, 0, width, 0, 0, width, height)
        val values = IntArray(pixels.size) { gray(pixels[it]) }
        val threshold = maxOf(100, (values.maxOrNull() ?: 0) * 55 / 100)
        val mask = BooleanArray(pixels.size) { i ->
            val c = pixels[i]
            values[i] > threshold && maxOf(Color.red(c), Color.green(c), Color.blue(c)) - minOf(Color.red(c), Color.green(c), Color.blue(c)) < 45
        }
        val rows = (0 until height).filter { y -> (0 until width).count { mask[y * width + it] }.let { it >= 2 && it < width * 0.7 } }
        if (rows.size < 8) return "?"
        val top = rows.first(); val bottom = rows.last()
        var right = width - 1
        while (right >= 0 && (top..bottom).none { mask[it * width + right] }) right--
        if (right < 0) return "?"
        var left = right
        while (left > 0 && (top..bottom).any { mask[it * width + left - 1] }) left--
        if (right - left < 4) return "?"
        val glyph = IntArray((right - left + 1) * (bottom - top + 1)) { i ->
            values[(top + i / (right - left + 1)) * width + left + i % (right - left + 1)]
        }
        val v = MarketPriceOCR.glyphVector(glyph, right - left + 1, bottom - top + 1) ?: return "?"
        val scores = load(ctx).map { (grade, template) -> grade to v.indices.sumOf { v[it] * template[it] } }.sortedByDescending { it.second }
        val best = scores.firstOrNull() ?: return "?"
        return if (best.second >= 0.85 && best.second - (scores.getOrNull(1)?.second ?: 0.0) >= 0.04) best.first else "?"
    }
}
