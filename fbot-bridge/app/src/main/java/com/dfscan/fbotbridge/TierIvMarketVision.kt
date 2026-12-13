package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.roundToInt

/** Reads the purple Tier IV title bars and the listing geometry on the market screen. */
object TierIvMarketVision {
    private const val GRID_TOP = 188
    private const val GRID_BOTTOM = 925
    private const val ROW_PITCH = 266
    data class Skin(val id: String, val displayName: String, val anchor: String, val confirmationAnchor: String)

    val targetSkins = listOf(
        Skin("aug_mandate_of_heaven", "AUG · Mandate of Heaven", "tier_iv_name_aug_mandate", "tier_iv_title_mandate"),
        Skin("p90_mandate_of_heaven", "P90 · Mandate of Heaven", "tier_iv_name_p90_mandate", "tier_iv_title_mandate"),
        Skin("sr25_mandate_of_heaven", "SR-25 · Mandate of Heaven", "tier_iv_name_sr25_mandate", "tier_iv_title_mandate")
    )

    data class Slot(val column: Int, val titleY: Int) {
        val left = if (column == 0) 263 else 966
        val right = if (column == 0) 951 else 1654
        val footerVisible: Boolean get() = titleY + 239 <= GRID_BOTTOM

        fun image(frame: Bitmap): Bitmap? = try {
            val bottom = minOf(frame.height, titleY + 240)
            Bitmap.createBitmap(frame, left + 4, titleY, right - left - 8, bottom - titleY)
        } catch (e: Exception) { null }

        fun price(ctx: Context, frame: Bitmap): Int? {
            // The gold coin can leave gray highlights next to the price. Locate its color before OCR.
            val coin = (right - 150 until right - 4).filter { x ->
                (titleY + 204 until titleY + 235).count { y ->
                    val pixel = frame.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    r >= 90 && r >= g && r - b >= 25 && g - b >= 14
                } >= 3
            }
            if (coin.size !in 20..33 || coin.last() - coin.first() > 34) return null
            return MarketPriceOCR.read(ctx, frame, coin.last() + 2, titleY + 198,
                right - 4, titleY + 239, digitsOnly = true)
        }

        fun grade(ctx: Context, frame: Bitmap): String {
            val crop = Bitmap.createBitmap(frame, left + 137, titleY + 200, 34, 39)
            return try { MarketGradeOCR.read(ctx, crop) } finally { crop.recycle() }
        }
    }

    fun collectionSkin(ctx: Context, frame: Bitmap, rowY: Int): Skin? =
        targetSkins.singleOrNull { skin ->
            matches(ctx, frame, skin.anchor, 272, rowY - 5, 573, rowY + 31, 0.91)
        }

    /** Confirm clipped weapon titles from the selected preview before opening its listing. */
    fun selectionMatches(ctx: Context, frame: Bitmap, skin: Skin): Boolean =
        matches(ctx, frame, skin.confirmationAnchor, 650, 187, 1375, 247, 0.86, refineBeforeThreshold = true)

    fun listingOpen(ctx: Context, frame: Bitmap): Boolean =
        matches(ctx, frame, "purchase_title", 65, 10, 550, 105, 0.82)

    fun displayedOnly(ctx: Context, frame: Bitmap): Boolean =
        matches(ctx, frame, "tier_iv_displayed_only", 744, 118, 858, 164, 0.89)

    fun filtersApplied(ctx: Context, frame: Bitmap): Boolean = displayedOnly(ctx, frame) &&
        matches(ctx, frame, "tier_iv_price_up", 1080, 115, 1209, 167, 0.89)

    fun emptyMarket(ctx: Context, frame: Bitmap): Boolean {
        val (soldX0, soldX1) = DisplayScaler.searchRangeX(1904, 2088, frame.width)
        return matches(ctx, frame, "tier_iv_no_listings", 792, 667, 1132, 711, 0.90) &&
            matches(ctx, frame, "tier_iv_sold_out", soldX0, 936, soldX1, 986, 0.90) && slots(frame).isEmpty()
    }

    fun sortMenuOpen(ctx: Context, frame: Bitmap): Boolean =
        matches(ctx, frame, "tier_iv_sort_menu", 1084, 255, 1224, 383, 0.90)

    private fun matches(ctx: Context, frame: Bitmap, anchor: String, x0: Int, y0: Int,
        x1: Int, y1: Int, threshold: Double, refineBeforeThreshold: Boolean = false): Boolean {
        if (x0 < 0 || y0 < 0 || x1 > frame.width || y1 > frame.height) return false
        val template = Vision.loadAnchor(ctx, anchor) ?: return false
        // Moving preview text can fail the coarse raster phase while its full-resolution match is strong.
        val match = Vision.findIn(frame, template, x0, y0, x1, y1,
            if (refineBeforeThreshold) 0.0 else threshold, 0) ?: return false
        return match.score >= threshold
    }

    fun slots(frame: Bitmap): List<Slot> {
        if (frame.height != DisplayScaler.REF_H || frame.width < 1680) return emptyList()
        val slots = mutableListOf<Slot>()
        for ((column, x) in listOf(273, 975).withIndex()) {
            var start = -1
            var last = -1
            for (y in GRID_TOP until GRID_BOTTOM) {
                val hits = (x + 8 until x + 310 step 8).count { SkinCode.isTierIvBar(frame.getPixel(it, y)) }
                if (hits < 14) continue
                if (last >= 0 && y - last > 5) {
                    if (start > GRID_TOP && last - start >= 16) slots.add(Slot(column, start))
                    start = -1
                }
                if (start < 0) start = y
                last = y
            }
            if (start > GRID_TOP && last - start >= 16) slots.add(Slot(column, start))
        }
        return slots.sortedWith(compareBy({ it.titleY }, { it.column }))
    }

    fun scrollbar(frame: Bitmap): IntRange? {
        val rows = (GRID_TOP until GRID_BOTTOM).filter { y ->
            val p = frame.getPixel(1675, y)
            minOf(Color.red(p), Color.green(p), Color.blue(p)) >= 105
        }
        if (rows.size < 20 || rows.last() - rows.first() + 1 > rows.size + 3) return null
        return rows.first()..rows.last()
    }

    fun atGridBottom(thumb: IntRange?): Boolean = thumb == null || thumb.last >= GRID_BOTTOM - 5

    /** Recover the row index across a scroll from its pitch and measured scrollbar motion. */
    fun rowsAdvanced(beforeY: Int, afterY: Int, before: IntRange, after: IntRange): Int? {
        val thumbHeight = before.count()
        if (abs(thumbHeight - after.count()) > 5 || after.first < before.first) return null
        val motion = (after.first - before.first) * (GRID_BOTTOM - GRID_TOP).toDouble() / thumbHeight
        val shift = motion + afterY - beforeY
        val rows = (shift / ROW_PITCH).roundToInt()
        return rows.takeIf { it in 0..2 && abs(shift - it * ROW_PITCH) <= 70 }
    }

    fun rowOffset(firstY: Int, slotY: Int): Int? {
        val offset = slotY - firstY
        val row = (offset.toDouble() / ROW_PITCH).roundToInt()
        return row.takeIf { row >= 0 && abs(offset - row * ROW_PITCH) <= 5 }
    }

    fun pageLabel(frame: Bitmap): List<Boolean> = (978..1005).flatMap { y ->
        (981..1040).map { x -> Color.red(frame.getPixel(x, y)) >= 130 }
    }
}
