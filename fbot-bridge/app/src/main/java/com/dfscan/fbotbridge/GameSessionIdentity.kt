package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import kotlin.math.sqrt

/** Matches only the stable UID glyphs learned after an explicit successful game login. */
object GameSessionIdentity {
    private const val PREFS = "fbot_accounts"
    private const val KEY = "game_session_uid_signatures"
    private const val VERSION = 1
    private const val GLYPHS = 20
    private const val GLYPH_WIDTH = 14
    private const val GLYPH_HEIGHT = 16
    private const val GLYPH_PIXELS = GLYPH_WIDTH * GLYPH_HEIGHT
    private const val MIN_GLYPH_MATCH = 0.97

    private fun credentialBinding(account: AccountsStore.Account): String =
        MessageDigest.getInstance("SHA-256").digest(account.garenaId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun records(ctx: Context): JSONObject = try {
        JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    private fun glyphVector(pixels: ByteArray, index: Int): DoubleArray? {
        val start = index * GLYPH_PIXELS
        var sum = 0.0
        var darkest = 255
        var brightest = 0
        for (offset in 0 until GLYPH_PIXELS) {
            val value = pixels[start + offset].toInt() and 255
            sum += value
            darkest = minOf(darkest, value)
            brightest = maxOf(brightest, value)
        }
        // The UID is subdued grey text on the bottom black strip. Reject missing,
        // obscured and excessively dim glyphs before brightness normalization.
        if (brightest < 60 || brightest - darkest < 40 || darkest > 45) return null
        val mean = sum / GLYPH_PIXELS
        val vector = DoubleArray(GLYPH_PIXELS) { (pixels[start + it].toInt() and 255) - mean }
        val norm = sqrt(vector.sumOf { it * it })
        if (norm / sqrt(GLYPH_PIXELS.toDouble()) < 12.0) return null
        for (offset in vector.indices) vector[offset] /= norm
        return vector
    }

    private fun vectors(pixels: ByteArray): List<DoubleArray>? {
        if (pixels.size != GLYPHS * GLYPH_PIXELS) return null
        return (0 until GLYPHS).map { glyphVector(pixels, it) ?: return null }
    }

    private fun capture(screen: Bitmap): ByteArray? {
        // Uniform height-1080 landscape frame: UID sits on the bottom-left black strip.
        // If a phone's cutout shifts it, glyphVector rejects blank/obscured glyphs safely.
        if (screen.height != DisplayScaler.REF_H || screen.width < 1600 ||
            394 + GLYPHS * GLYPH_WIDTH > screen.width) return null
        val pixels = ByteArray(GLYPHS * GLYPH_PIXELS)
        for (glyph in 0 until GLYPHS) {
            for (y in 0 until GLYPH_HEIGHT) for (x in 0 until GLYPH_WIDTH) {
                val color = screen.getPixel(394 + glyph * GLYPH_WIDTH + x, 1060 + y)
                pixels[glyph * GLYPH_PIXELS + y * GLYPH_WIDTH + x] =
                    ((Color.red(color) * 3 + Color.green(color) * 6 + Color.blue(color)) / 10).toByte()
            }
        }
        return pixels.takeIf { vectors(it) != null }
    }

    /** Call only after the account's credentials were submitted and a stable lobby was confirmed. */
    @Synchronized
    fun rememberAuthenticated(ctx: Context, account: AccountsStore.Account, screen: Bitmap): Boolean {
        if (!account.enabled || account.label.isBlank() || account.garenaId.isBlank()) return false
        val pixels = capture(screen) ?: return false
        return try {
            val data = records(ctx).put(account.label, JSONObject().put("version", VERSION)
                .put("layout", "${screen.width}x${screen.height}")
                .put("credentialBinding", credentialBinding(account))
                .put("glyphs", Base64.getEncoder().encodeToString(pixels)))
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, data.toString()).commit()
        } catch (e: Exception) {
            false
        }
    }

    /** Call on a confirmed live lobby; absent, unreadable or ambiguous identity requires authentication. */
    @Synchronized
    fun recognize(ctx: Context, accounts: List<AccountsStore.Account>, screen: Bitmap): String? {
        val observed = capture(screen)?.let { vectors(it) } ?: return null
        val data = records(ctx)
        val matches = accounts.filter { it.enabled && it.label.isNotBlank() && it.garenaId.isNotBlank() }.filter { account ->
            try {
                val record = data.optJSONObject(account.label) ?: return@filter false
                val savedLayout = record.optString("layout", "${DisplayScaler.REF_W}x${DisplayScaler.REF_H}")
                if (record.optInt("version") != VERSION ||
                    savedLayout != "${screen.width}x${screen.height}" ||
                    record.optString("credentialBinding") != credentialBinding(account)) return@filter false
                val expected = vectors(Base64.getDecoder().decode(record.optString("glyphs"))) ?: return@filter false
                observed.indices.all { index ->
                    val current = observed[index]
                    val known = expected[index]
                    current.indices.sumOf { current[it] * known[it] } >= MIN_GLYPH_MATCH
                }
            } catch (e: Exception) {
                false
            }
        }
        return matches.singleOrNull()?.label
    }
}
