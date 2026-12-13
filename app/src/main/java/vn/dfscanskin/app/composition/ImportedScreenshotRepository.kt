package vn.dfscanskin.app.composition

import android.content.ContentResolver
import android.net.Uri
import android.graphics.BitmapFactory
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.data.storage.CaptureRepository
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.util.UUID

data class ImportedScreenshot(
    val captureId: String,
    val mimeType: String,
    val sizeBytes: Int,
    val width: Int,
    val height: Int,
    val importedAtUtc: String,
)

class ImportedScreenshotRepository(
    private val contentResolver: ContentResolver,
    private val captures: CaptureRepository,
    private val now: () -> Instant = Instant::now,
) {
    fun import(uri: Uri): ImportedScreenshot {
        val declaredMime = contentResolver.getType(uri)
        val bytes = contentResolver.openInputStream(uri)?.use(::readBounded) ?: throw InvalidImportedScreenshot()
        val mime = ImportedImageValidator.validate(bytes, declaredMime) ?: throw InvalidImportedScreenshot()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) throw InvalidImportedScreenshot()
        val importedAt = now().toString()
        val captureId = UUID.randomUUID().toString()
        captures.save(bytes, importedCaptureManifest(captureId, importedAt, mime, options.outWidth, options.outHeight))
        return ImportedScreenshot(captureId, mime, bytes.size, options.outWidth, options.outHeight, importedAt)
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > ImportedImageValidator.MAX_BYTES) throw InvalidImportedScreenshot()
            output.write(buffer, 0, count)
        }
        return output.toByteArray().takeIf { it.isNotEmpty() } ?: throw InvalidImportedScreenshot()
    }
}

internal fun importedCaptureManifest(captureId: String, importedAtUtc: String, mimeType: String, width: Int, height: Int) = CaptureManifest(
    captureId = captureId,
    runId = null,
    watchItemId = null,
    source = "IMPORTED_IMAGE",
    imageFileName = "",
    imageSha256 = "",
    imageSizeBytes = 0,
    capturedAtUtc = importedAtUtc,
    capturedElapsedMs = null,
    bootSessionId = null,
    width = width,
    height = height,
    orientationDegrees = null,
    pageId = null,
    viewportId = null,
    sequence = null,
    pairedCaptureId = null,
    sourceUriForDisplay = null,
    metadata = mapOf("timeConfidence" to "IMPORT_TIME_ONLY", "importedAtUtc" to importedAtUtc, "mimeType" to mimeType),
)

class InvalidImportedScreenshot : IOException("The selected image is unavailable or invalid")

object ImportedImageValidator {
    const val MAX_BYTES = 15 * 1024 * 1024

    fun canonicalMime(value: String): String? = when (value.lowercase().substringBefore(';').trim()) {
        "image/png" -> "image/png"
        "image/jpeg", "image/jpg" -> "image/jpeg"
        "image/webp" -> "image/webp"
        else -> null
    }

    fun validate(bytes: ByteArray, declaredMime: String?): String? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val detected = detectMime(bytes) ?: return null
        if (declaredMime != null && canonicalMime(declaredMime) != detected) return null
        return detected
    }

    fun detectMime(bytes: ByteArray): String? = when {
        bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)) -> "image/png"
        bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte() -> "image/jpeg"
        bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
        else -> null
    }
}
