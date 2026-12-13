package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Normalizes device screenshots into a uniform 1080-short-side virtual space and
 * maps virtual touch coordinates back to physical screen pixels.
 *
 * Keeping the short side fixed at 1080 preserves exact 1:1 aspect ratios for every
 * template and OCR glyph in assets (calibrated on 2400x1080), avoiding horizontal
 * stretch distortion on non-20:9 displays such as 2340x1080 (19.5:9) or 3120x1440.
 * On native 2400x1080 / 1080x2400 devices, normalization and gesture mapping are
 * exact zero-copy no-ops.
 */
object DisplayScaler {

    const val REF_W = 2400
    const val REF_H = 1080

    data class Space(
        val rawW: Int,
        val rawH: Int,
        val normW: Int,
        val normH: Int
    ) {
        val isLandscape: Boolean get() = rawW >= rawH
        val isNative: Boolean get() = rawW == normW && rawH == normH
        val deltaW: Int get() = if (isLandscape) normW - REF_W else 0
    }

    fun spaceFor(rawW: Int, rawH: Int): Space {
        if (rawW <= 0 || rawH <= 0) return Space(REF_W, REF_H, REF_W, REF_H)
        return if (rawW >= rawH) {
            if (rawW == REF_W && rawH == REF_H) {
                Space(REF_W, REF_H, REF_W, REF_H)
            } else {
                val normW = ((rawW.toDouble() * REF_H) / rawH.toDouble())
                    .roundToInt()
                    .coerceAtLeast(REF_H)
                Space(rawW, rawH, normW, REF_H)
            }
        } else {
            if (rawW == REF_H && rawH == REF_W) {
                Space(REF_H, REF_W, REF_H, REF_W)
            } else {
                val normH = ((rawH.toDouble() * REF_H) / rawW.toDouble())
                    .roundToInt()
                    .coerceAtLeast(REF_H)
                Space(rawW, rawH, REF_H, normH)
            }
        }
    }

    /**
     * Returns a bitmap in uniform 1080-short-side virtual coordinates together with its
     * mapping metadata. Recycles [raw] only when a scaled copy is created.
     */
    fun normalize(raw: Bitmap): Pair<Bitmap, Space> {
        val sp = spaceFor(raw.width, raw.height)
        if (raw.width == sp.normW && raw.height == sp.normH) {
            return raw to sp
        }
        val scaled = Bitmap.createScaledBitmap(raw, sp.normW, sp.normH, true)
        if (scaled !== raw) raw.recycle()
        return scaled to sp
    }

    /** Maps a virtual coordinate in [space] back to physical screen pixels for gesture dispatch. */
    fun toPhysical(vx: Int, vy: Int, space: Space): Pair<Float, Float> {
        if (space.rawW <= 0 || space.rawH <= 0 || space.normW <= 0 || space.normH <= 0) {
            return vx.toFloat() to vy.toFloat()
        }
        if (space.rawW == space.normW && space.rawH == space.normH) {
            return vx.toFloat().coerceIn(0f, (space.rawW - 1).toFloat()) to
                vy.toFloat().coerceIn(0f, (space.rawH - 1).toFloat())
        }
        val px = (vx.toDouble() * space.rawW / space.normW).toFloat()
            .coerceIn(0f, (space.rawW - 1).toFloat())
        val py = (vy.toDouble() * space.rawH / space.normH).toFloat()
            .coerceIn(0f, (space.rawH - 1).toFloat())
        return px to py
    }

    /** Left-anchored reference X on a height-1080 frame of [width]. */
    fun leftX(x2400: Int, width: Int): Int = x2400.coerceIn(0, width)

    /** Center-anchored reference X (modals, popups, centered controls) on a height-1080 frame. */
    fun centerX(x2400: Int, width: Int): Int =
        (x2400 + (width - REF_W) / 2).coerceIn(0, width)

    /** Right-anchored reference X (right panels, action buttons, stash grid) on a height-1080 frame. */
    fun rightX(x2400: Int, width: Int): Int =
        (x2400 + (width - REF_W)).coerceIn(0, width)

    /**
     * Horizontal search bounds covering left, center, and right anchor shifts simultaneously.
     * Equals exact [x0, x1] when width == 2400.
     */
    fun searchRangeX(x0: Int, x1: Int, width: Int): Pair<Int, Int> {
        val dW = width - REF_W
        val lo = (x0 + minOf(0, dW)).coerceIn(0, width)
        val hi = (x1 + maxOf(0, dW)).coerceIn(lo, width)
        return lo to hi
    }

    /** Current physical screen size in the active display orientation (matches takeScreenshot). */
    fun currentPhysicalSize(ctx: Context): Pair<Int, Int> {
        return try {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                b.width() to b.height()
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(dm)
                dm.widthPixels to dm.heightPixels
            }
        } catch (_: Exception) {
            REF_W to REF_H
        }
    }

    /** Human-readable landscape scaling summary for status UI and diagnostics. */
    fun describe(ctx: Context): String {
        val (w, h) = currentPhysicalSize(ctx)
        val longSide = maxOf(w, h)
        val shortSide = minOf(w, h)
        val sp = spaceFor(longSide, shortSide)
        return if (sp.isNative && sp.normW == REF_W) {
            "${longSide}x${shortSide} (gốc)"
        } else {
            val factor = REF_H.toDouble() / shortSide.toDouble()
            String.format(Locale.US, "%dx%d -> %dx%d (scale %.2fx)", longSide, shortSide, sp.normW, sp.normH, factor)
        }
    }
}
