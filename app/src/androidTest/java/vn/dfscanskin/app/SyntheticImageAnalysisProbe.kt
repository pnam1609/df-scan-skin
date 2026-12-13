package vn.dfscanskin.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import vn.dfscanskin.app.data.ai.AnalysisHttpFailure
import vn.dfscanskin.app.data.ai.ImageAnalysisFailure
import vn.dfscanskin.app.data.ai.ModelRepository
import vn.dfscanskin.app.data.ai.SingleImageAnalysisClient
import vn.dfscanskin.app.data.auth.ProfileTokenProvider
import vn.dfscanskin.app.data.auth.UrlConnectionTransport
import vn.dfscanskin.app.data.storage.AndroidKeystoreCipher
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.data.storage.EncryptedSecretStore
import vn.dfscanskin.app.data.storage.FileCaptureRepository
import vn.dfscanskin.app.data.storage.InMemoryProfileRefreshLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.UUID

/** One real plan-authorized request containing only an app-generated, non-live test image. */
class SyntheticImageAnalysisProbe(private val context: Context) {
    fun run(): Bundle {
        val result = Bundle()
        val root = File(context.cacheDir, "image-probe-${UUID.randomUUID()}")
        try {
            val profileId = File(context.noBackupFilesDir, "active-profile-id").readText(Charsets.US_ASCII)
            check(profileId.matches(Regex("[A-Za-z0-9_-]{43}")))
            val secrets = EncryptedSecretStore(File(context.noBackupFilesDir, "credential-records"), AndroidKeystoreCipher())
            val transport = UrlConnectionTransport()
            val provider = ProfileTokenProvider(secrets, InMemoryProfileRefreshLock(), transport)
            val captures = FileCaptureRepository(File(root, "manifests"), File(root, "images"))
            val captureId = UUID.randomUUID().toString()
            captures.save(syntheticImage(), CaptureManifest(
                captureId = captureId, runId = null, watchItemId = null, source = "SYNTHETIC_TEST_IMAGE",
                imageFileName = "", imageSha256 = "", imageSizeBytes = 0,
                capturedAtUtc = Instant.now().toString(), capturedElapsedMs = null, bootSessionId = null,
                width = 1280, height = 720, orientationDegrees = 0, pageId = null, viewportId = null,
                sequence = null, pairedCaptureId = null, sourceUriForDisplay = null,
                metadata = mapOf("timeConfidence" to "SYNTHETIC"),
            ))
            val analyzed = SingleImageAnalysisClient(captures, provider, ModelRepository(provider, transport)).analyze(profileId, captureId)
            val fields = analyzed.extraction.rows.map { row ->
                Triple(row.weaponName?.rawText, row.skinVariant?.rawText, row.priceText?.rawText)
            }
            val expected = setOf(Triple("M7", "Superior | C", "2400"), Triple("M7", "Superior | S", "10000"))
            val matches = fields.size == expected.size && fields.toSet() == expected
            result.putString("model_slug", analyzed.modelSlug)
            result.putString("request_id", analyzed.requestId)
            result.putInt("row_count", fields.size)
            result.putBoolean("fields_match", matches)
            result.putString("synthetic_observed_fields", fields.joinToString("; "))
            result.putString("image_probe", if (matches) "PASS" else "FIELD_MISMATCH")
        } catch (error: Exception) {
            result.putString("image_probe", "FAIL")
            result.putString("failure_class", error.javaClass.simpleName)
            if (error is AnalysisHttpFailure) result.putInt("http_status", error.status)
            if (error is ImageAnalysisFailure) result.putString("safe_code", error.safeCode)
        } finally {
            // The only files below this UUID fixture directory were created by this probe.
            root.walkBottomUp().forEach { if (it.exists()) check(it.delete()) }
        }
        return result
    }

    private fun syntheticImage(): ByteArray {
        val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 42f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            }
            canvas.drawText("TEST FIXTURE - NOT A LIVE MARKET", 40f, 80f, paint)
            canvas.drawText("Weapon", 40f, 180f, paint)
            canvas.drawText("Variant", 340f, 180f, paint)
            canvas.drawText("Price", 960f, 180f, paint)
            listOf("Superior | C" to "2400", "Superior | S" to "10000").forEachIndexed { index, row ->
                val y = 300f + index * 140f
                canvas.drawText("M7", 40f, y, paint)
                canvas.drawText(row.first, 340f, y, paint)
                canvas.drawText(row.second, 960f, y, paint)
            }
            return ByteArrayOutputStream().use { bytes ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                bytes.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
