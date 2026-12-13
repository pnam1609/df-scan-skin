package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color

/** Reads the marketplace lock countdown and distinguishes it from an active listing. */
object MarketAvailabilityOCR {
    private data class Glyph(val start: Int, val end: Int, val value: Char)

    private var templates: List<Pair<Char, DoubleArray>>? = null

    private fun load(ctx: Context): List<Pair<Char, DoubleArray>> {
        templates?.let { return it }
        val out = mutableListOf<Pair<Char, DoubleArray>>()
        for (name in ctx.assets.list("digits") ?: emptyArray()) {
            if (!name.endsWith(".png") || !name.first().isDigit()) continue
            val bitmap = ctx.assets.open("digits/$name").use { BitmapFactory.decodeStream(it) } ?: continue
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val gray = IntArray(pixels.size) { i ->
                (Color.red(pixels[i]) * 3 + Color.green(pixels[i]) * 6 + Color.blue(pixels[i])) / 10
            }
            MarketPriceOCR.glyphVector(gray, bitmap.width, bitmap.height)?.let { out.add(name.first() to it) }
            bitmap.recycle()
        }
        templates = out
        return out
    }

    /** Returns the number of seconds in the locked listing's "Available in" label. */
    fun readRemainingSeconds(ctx: Context, screen: Bitmap): Long? {
        val templates = load(ctx)
        if (templates.isEmpty() || screen.width < 1600 || screen.height < 700) return null
        val x0 = DisplayScaler.rightX(2000, screen.width)
        val y0 = screen.height * 870 / 1080
        val x1 = DisplayScaler.rightX(2205, screen.width)
        val y1 = screen.height * 908 / 1080
        if (x0 < 0 || y0 < 0 || x1 > screen.width || y1 > screen.height || x1 <= x0 || y1 <= y0) return null

        val width = x1 - x0
        val height = y1 - y0
        val pixels = IntArray(width * height)
        screen.getPixels(pixels, 0, width, x0, y0, width, height)
        val gray = IntArray(pixels.size) { i ->
            (Color.red(pixels[i]) * 3 + Color.green(pixels[i]) * 6 + Color.blue(pixels[i])) / 10
        }
        val threshold = maxOf(100, (gray.maxOrNull() ?: 0) * 55 / 100)
        val mask = BooleanArray(pixels.size) { i ->
            val color = pixels[i]
            val red = Color.red(color); val green = Color.green(color); val blue = Color.blue(color)
            gray[i] > threshold && maxOf(red, green, blue) - minOf(red, green, blue) < 45
        }
        val rowCounts = IntArray(height) { y ->
            (0 until width).count { mask[y * width + it] }.let { if (it >= 2) it else 0 }
        }
        val bands = mutableListOf<IntRange>()
        var bandStart = -1
        for (y in 0..height) {
            val active = y < height && rowCounts[y] > 0
            if (active && bandStart < 0) bandStart = y
            if (!active && bandStart >= 0) {
                bands.add(bandStart until y)
                bandStart = -1
            }
        }
        val band = bands.maxByOrNull { it.count() } ?: return null
        if (band.count() !in 8..36) return null
        val columnCounts = IntArray(width) { x -> band.count { mask[it * width + x] } }
        val runs = mutableListOf<IntRange>()
        var runStart = -1
        for (x in 0..width) {
            val active = x < width && columnCounts[x] > 0
            if (active && runStart < 0) runStart = x
            if (!active && runStart >= 0) {
                runs.add(runStart until x)
                runStart = -1
            }
        }

        val digits = mutableListOf<Glyph>()
        val groupedTemplates = templates.groupBy { it.first }
        for (run in runs) {
            if (run.count() !in 5..36) continue
            // Lowercase label/unit letters can resemble digits after normalization;
            // the timer's digits span the full line while "in", "m", and "s" do not.
            val occupied = band.filter { y -> run.any { x -> mask[y * width + x] } }
            if (occupied.isEmpty() || occupied.last() - occupied.first() + 1 < band.count() * 0.85) continue
            val glyph = IntArray(run.count() * band.count()) { i ->
                gray[(band.first + i / run.count()) * width + run.first + i % run.count()]
            }
            // A rejected digit must invalidate the timer, never shorten its numeric group.
            val vector = MarketPriceOCR.glyphVector(glyph, run.count(), band.count()) ?: return null
            val scores = groupedTemplates.map { (digit, samples) ->
                digit to samples.maxOf { (_, template) -> vector.indices.sumOf { vector[it] * template[it] } }
            }.sortedByDescending { it.second }
            val best = scores.firstOrNull() ?: return null
            if (best.second < 0.72 || best.second - (scores.getOrNull(1)?.second ?: 0.0) < 0.04) return null
            digits.add(Glyph(run.first, run.last + 1, best.first))
        }
        if (digits.isEmpty()) return null

        val groups = mutableListOf<MutableList<Glyph>>()
        for (digit in digits) {
            val current = groups.lastOrNull()
            if (current == null || digit.start - current.last().end > 10) groups.add(mutableListOf(digit))
            else current.add(digit)
        }
        if (groups.size != 2) return null
        val minutesText = groups[0].joinToString("") { it.value.toString() }
        val secondsText = groups[1].joinToString("") { it.value.toString() }
        if (minutesText.length !in 1..2 || secondsText.length !in 1..2) return null
        val minutes = minutesText.toLongOrNull() ?: return null
        val seconds = secondsText.toLongOrNull() ?: return null
        if (minutes !in 0..30 || seconds !in 0..59) return null
        return minutes * 60 + seconds
    }

    /** True when the selected item's lower-right button is active rather than disabled. */
    fun isAvailableNow(screen: Bitmap): Boolean {
        if (screen.width < 1600 || screen.height < 700) return false
        val x0 = DisplayScaler.rightX(1770, screen.width)
        val y0 = screen.height * 925 / 1080
        val x1 = DisplayScaler.rightX(2220, screen.width)
        val y1 = screen.height * 1010 / 1080
        var colored = 0
        for (y in y0 until minOf(y1, screen.height) step 2) for (x in x0 until minOf(x1, screen.width) step 2) {
            val color = screen.getPixel(x, y)
            val high = maxOf(Color.red(color), Color.green(color), Color.blue(color))
            val low = minOf(Color.red(color), Color.green(color), Color.blue(color))
            if (high - low > 70 && high > 100) colored++
        }
        return colored >= 120
    }
}
