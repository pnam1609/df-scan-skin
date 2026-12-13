package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color

/** Restrict fixed forge controls to their observed positions on the 2400x1080 game layout. */
object ForgeVision {
    private val regions = mapOf(
        "bs_enter" to intArrayOf(1884, 876, 2208, 1016),
        "lobby_prepare" to intArrayOf(1504, 876, 2056, 1036),
        "craft_filters" to intArrayOf(84, 92, 756, 184),
        "obtained_text" to intArrayOf(984, 136, 1416, 276),
        "press_continue" to intArrayOf(884, 976, 1516, 1068),
        "btn_goto_prod" to intArrayOf(1264, 792, 1528, 880),
        "btn_produce_upg" to intArrayOf(1668, 920, 2316, 1060),
        "btn_produce_craft" to intArrayOf(1980, 960, 2164, 1028),
        "btn_quick_refill" to intArrayOf(1948, 960, 2196, 1032),
        "fillall_title" to intArrayOf(336, 72, 596, 180),
        "pricing_alert_title" to intArrayOf(280, 75, 915, 170),
        "auction_title" to intArrayOf(152, 8, 524, 92),
        "auction_select" to intArrayOf(1168, 80, 1616, 160),
        "stash_sort" to intArrayOf(2048, 964, 2344, 1072),
        "sort_drawer_main" to intArrayOf(2028, 158, 2218, 226),
        "sort_drawer_confirm" to intArrayOf(1994, 949, 2308, 1049),
        "btn_list" to intArrayOf(1484, 804, 1972, 936),
        "bs_tab" to intArrayOf(1036, 936, 1288, 1036),
        "settings_title" to intArrayOf(124, 12, 416, 108),
        "btn_logout" to intArrayOf(1724, 956, 1968, 1056),
        "btn_cancel" to intArrayOf(724, 684, 1208, 864),
        "compliance_ok" to intArrayOf(1284, 668, 1596, 876),
        "compliance_title" to intArrayOf(544, 144, 1256, 240),
        "exit_title" to intArrayOf(1044, 404, 1356, 492),
        "login_guest_land" to intArrayOf(384, 840, 768, 984),
        "login_garena_button" to intArrayOf(384, 840, 768, 984),
        "season_final_rank_title" to intArrayOf(373, 170, 681, 247),
        "season_press_continue" to intArrayOf(1073, 996, 1328, 1055),
        "login_guest" to intArrayOf(1528, 828, 2044, 984),
    )

    private val positions = mapOf(
        "bs_enter" to arrayOf(intArrayOf(1900, 890)),
        "lobby_prepare" to arrayOf(intArrayOf(1520, 890)),
        "craft_filters" to arrayOf(intArrayOf(100, 108)),
        "obtained_text" to arrayOf(intArrayOf(1000, 150)),
        "press_continue" to arrayOf(intArrayOf(900, 990)),
        "btn_goto_prod" to arrayOf(intArrayOf(1278, 805)),
        "btn_produce_upg" to arrayOf(intArrayOf(1683, 936), intArrayOf(1845, 943)),
        "btn_produce_craft" to arrayOf(intArrayOf(1996, 976)),
        "btn_quick_refill" to arrayOf(intArrayOf(1964, 976)),
        "fillall_title" to arrayOf(intArrayOf(352, 88)),
        "pricing_alert_title" to arrayOf(intArrayOf(305, 99)),
        "auction_title" to arrayOf(intArrayOf(165, 24)),
        "auction_select" to arrayOf(intArrayOf(1185, 96)),
        "stash_sort" to arrayOf(intArrayOf(2061, 978)),
        "sort_drawer_main" to arrayOf(intArrayOf(2044, 174)),
        "sort_drawer_confirm" to arrayOf(intArrayOf(2010, 965)),
        "btn_list" to arrayOf(intArrayOf(1500, 818)),
        "bs_tab" to arrayOf(intArrayOf(1050, 950)),
        "settings_title" to arrayOf(intArrayOf(140, 25)),
        "btn_logout" to arrayOf(intArrayOf(1740, 970)),
        "btn_cancel" to arrayOf(intArrayOf(740, 700), intArrayOf(740, 756)),
        "compliance_ok" to arrayOf(intArrayOf(1300, 740), intArrayOf(1300, 684)),
        "compliance_title" to arrayOf(intArrayOf(560, 160)),
        "exit_title" to arrayOf(intArrayOf(1060, 420)),
        "login_guest_land" to arrayOf(intArrayOf(400, 855)),
        "login_garena_button" to arrayOf(intArrayOf(420, 873)),
        "season_final_rank_title" to arrayOf(intArrayOf(389, 186)),
        "season_press_continue" to arrayOf(intArrayOf(1089, 1012)),
        "login_guest" to arrayOf(intArrayOf(1545, 845)),
    )

    /** The same every-second-pixel NCC as Vision's refinement, evaluated once at a known position. */
    private fun scoreAt(screen: Bitmap, template: Bitmap, x: Int, y: Int): Double {
        val width = template.width
        val height = template.height
        val actual = IntArray(width * height)
        val expected = IntArray(width * height)
        screen.getPixels(actual, 0, width, x, y, width, height)
        template.getPixels(expected, 0, width, 0, 0, width, height)
        var sumA = 0.0
        var sumB = 0.0
        var sumAA = 0.0
        var sumBB = 0.0
        var sumAB = 0.0
        var count = 0
        for (yy in 0 until height step 2) for (xx in 0 until width step 2) {
            val a = actual[yy * width + xx]
            val b = expected[yy * width + xx]
            val grayA = ((Color.red(a) * 3 + Color.green(a) * 6 + Color.blue(a)) / 10).toDouble()
            val grayB = ((Color.red(b) * 3 + Color.green(b) * 6 + Color.blue(b)) / 10).toDouble()
            sumA += grayA
            sumB += grayB
            sumAA += grayA * grayA
            sumBB += grayB * grayB
            sumAB += grayA * grayB
            count++
        }
        val energyA = sumAA - sumA * sumA / count
        val energyB = sumBB - sumB * sumB / count
        return if (energyA < 1.0 || energyB < 1.0) 0.0 else
            (sumAB - sumA * sumB / count) / kotlin.math.sqrt(energyA * energyB)
    }

    /** Use the original matcher and threshold; unfamiliar layouts keep the full-screen search. */
    fun find(ctx: Context, screen: Bitmap, name: String, threshold: Double): Vision.Match? {
        val template = Vision.loadAnchor(ctx, name) ?: return null
        val region = regions[name]
        return if (screen.width == 2400 && screen.height == 1080 && region != null) {
            if (threshold > 0.0) for (position in positions[name].orEmpty()) {
                val score = scoreAt(screen, template, position[0], position[1])
                if (score >= threshold) return Vision.Match(score, position[0] + template.width / 2, position[1] + template.height / 2)
            }
            Vision.findIn(screen, template, region[0], region[1], region[2], region[3], threshold, 0)
        } else {
            Vision.find(screen, template, threshold)
        }
    }
}
