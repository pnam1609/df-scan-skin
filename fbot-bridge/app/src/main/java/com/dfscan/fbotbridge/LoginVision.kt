package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color

/** Recognizes the provider control from its stable logo/text, excluding the animated login background. */
object LoginVision {
    /** Return the Garena provider button on the height-1080 landscape game layout. */
    fun providerButton(ctx: Context, screen: Bitmap): Vision.Match? {
        if (screen.height != DisplayScaler.REF_H || screen.width < 1600) return null
        return ForgeVision.find(ctx, screen, "login_garena_button", 0.90)
    }

    /** Return Continue only when the stable FINAL RANK title and its prompt are both visible. */
    fun seasonContinueButton(ctx: Context, screen: Bitmap): Vision.Match? {
        if (screen.height != DisplayScaler.REF_H || screen.width < 1600) return null
        if (ForgeVision.find(ctx, screen, "season_final_rank_title", 0.90) == null) return null
        return ForgeVision.find(ctx, screen, "season_press_continue", 0.90)
    }

    /** Locate Login Now's wide red rectangle; callers must already establish the Garena credential form. */
    fun submitButton(screen: Bitmap): Vision.Match? {
        val row = IntArray(screen.width)
        var top = -1
        var bottom = -1
        var left = 0
        var right = 0
        var density = 1.0
        var best: Vision.Match? = null
        var bestHeight = 0
        fun finishBand() {
            val height = bottom - top + 2
            if (top >= 0 && height >= 20 && height > bestHeight) {
                best = Vision.Match(density, (left + right) / 2, (top + bottom) / 2)
                bestHeight = height
            }
            top = -1
        }
        for (y in screen.height / 4 until screen.height step 2) {
            screen.getPixels(row, 0, screen.width, 0, y, screen.width, 1)
            var first = -1
            var last = -1
            var red = 0
            for (x in row.indices step 2) {
                val c = row[x]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                if (r >= 160 && g < 100 && b < 100 && r > g * 3 / 2 && r > b * 3 / 2) {
                    if (first < 0) first = x
                    last = x
                    red++
                }
            }
            val width = last - first + 2
            val rowDensity = red * 2.0 / width.coerceAtLeast(1)
            if (red * 2 >= screen.width / 2 && rowDensity >= 0.90) {
                if (top >= 0 && (kotlin.math.abs(first - left) > 8 || kotlin.math.abs(last - right) > 8)) finishBand()
                if (top < 0) {
                    top = y
                    left = first
                    right = last
                    density = rowDensity
                }
                bottom = y
                density = minOf(density, rowDensity)
            } else {
                finishBand()
            }
        }
        finishBand()
        return best
    }
}
