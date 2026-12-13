package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color

/** Reads marketplace prices without changing the timer OCR's font segmentation. */
object MarketPriceOCR {
    private var templates: List<Pair<Char, DoubleArray>>? = null

    internal fun glyphVector(gray: IntArray, width: Int, height: Int): DoubleArray? {
        val threshold = maxOf(100, (gray.maxOrNull() ?: 0) * 55 / 100)
        var left = width; var top = height; var right = -1; var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            if (gray[y * width + x] > threshold) {
                left = minOf(left, x); right = maxOf(right, x)
                top = minOf(top, y); bottom = maxOf(bottom, y)
            }
        }
        if (right < left || bottom < top) return null
        val out = DoubleArray(16 * 24)
        for (y in 0 until 24) {
            val sy = (y + 0.5) * (bottom - top + 1) / 24 - 0.5
            val y0 = Math.floor(sy).toInt().coerceIn(0, bottom - top)
            val y1 = minOf(y0 + 1, bottom - top)
            val fy = sy - y0
            for (x in 0 until 16) {
                val sx = (x + 0.5) * (right - left + 1) / 16 - 0.5
                val x0 = Math.floor(sx).toInt().coerceIn(0, right - left)
                val x1 = minOf(x0 + 1, right - left)
                val fx = sx - x0
                val a = gray[(top + y0) * width + left + x0] * (1 - fx) + gray[(top + y0) * width + left + x1] * fx
                val b = gray[(top + y1) * width + left + x0] * (1 - fx) + gray[(top + y1) * width + left + x1] * fx
                out[y * 16 + x] = a * (1 - fy) + b * fy
            }
        }
        val mean = out.average()
        var norm = 0.0
        for (i in out.indices) { out[i] -= mean; norm += out[i] * out[i] }
        norm = Math.sqrt(norm)
        if (norm < 1e-6) return null
        for (i in out.indices) out[i] /= norm
        return out
    }

    private fun load(ctx: Context): List<Pair<Char, DoubleArray>> {
        templates?.let { return it }
        val out = mutableListOf<Pair<Char, DoubleArray>>()
        for (name in ctx.assets.list("digits") ?: emptyArray()) {
            if (!name.endsWith(".png") || !name.first().isDigit()) continue
            val bitmap = ctx.assets.open("digits/$name").use { BitmapFactory.decodeStream(it) } ?: continue
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val gray = IntArray(pixels.size) { i -> (Color.red(pixels[i]) * 3 + Color.green(pixels[i]) * 6 + Color.blue(pixels[i])) / 10 }
            glyphVector(gray, bitmap.width, bitmap.height)?.let { out.add(name.first() to it) }
            bitmap.recycle()
        }
        templates = out
        return out
    }

    private fun runs(values: IntArray): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var start = -1
        for (i in 0..values.size) {
            val on = i < values.size && values[i] > 0
            if (on && start < 0) start = i
            if (!on && start >= 0) { out.add(start until i); start = -1 }
        }
        return out
    }

    /** Read every digit of one footer; unknown glyphs reject the price instead of shortening it. */
    fun read(ctx: Context, screen: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int, digitsOnly: Boolean = false): Int? {
        if (x0 < 0 || y0 < 0 || x1 > screen.width || y1 > screen.height || x1 <= x0 || y1 <= y0) return null
        val width = x1 - x0; val height = y1 - y0
        val pixels = IntArray(width * height)
        screen.getPixels(pixels, 0, width, x0, y0, width, height)
        val gray = IntArray(pixels.size) { i -> (Color.red(pixels[i]) * 3 + Color.green(pixels[i]) * 6 + Color.blue(pixels[i])) / 10 }
        val threshold = maxOf(100, (gray.maxOrNull() ?: 0) * 55 / 100)
        val mask = BooleanArray(pixels.size) { i ->
            val c = pixels[i]
            gray[i] > threshold && maxOf(Color.red(c), Color.green(c), Color.blue(c)) - minOf(Color.red(c), Color.green(c), Color.blue(c)) < 45
        }
        val rowCounts = IntArray(height) { y -> (0 until width).count { mask[y * width + it] }.let { if (it >= 2) it else 0 } }
        val band = runs(rowCounts).filter { it.count() in 8..32 }.maxByOrNull { it.count() } ?: return null
        val columns = runs(IntArray(width) { x -> band.count { mask[it * width + x] } })
        var first = 0
        // Neutral coin highlights are separated from the price by a full word-space.
        if (!digitsOnly) {
            for (i in 1 until columns.size) if (columns[i].first - columns[i - 1].last - 1 >= 10) first = i
        }
        val digits = StringBuilder()
        val known = load(ctx)
        for (column in columns.drop(first)) {
            val occupied = band.filter { y -> column.any { x -> mask[y * width + x] } }
            if (column.count() <= 4 && occupied.isNotEmpty() && occupied.last() - occupied.first() + 1 < band.count() * 0.55) continue
            if (column.first == 0 || column.last == width - 1) return null
            val glyph = IntArray(column.count() * band.count()) { i -> gray[(band.first + i / column.count()) * width + column.first + i % column.count()] }
            val v = glyphVector(glyph, column.count(), band.count()) ?: return null
            val scores = known.groupBy { it.first }.map { (digit, samples) ->
                digit to samples.maxOf { (_, template) -> v.indices.sumOf { v[it] * template[it] } }
            }.sortedByDescending { it.second }
            val best = scores.firstOrNull() ?: return null
            if (best.second < 0.85 || best.second - (scores.getOrNull(1)?.second ?: 0.0) < 0.03) return null
            digits.append(best.first)
        }
        return if (digits.length in (if (digitsOnly) 1 else 2)..8) digits.toString().toIntOrNull() else null
    }
}
