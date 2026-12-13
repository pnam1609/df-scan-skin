package vn.dfscanskin.app.composition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportedScreenshotRepositoryTest {
    @Test fun acceptsOnlyRecognizedBytesMatchingDeclaredImageType() {
        val png = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)

        assertEquals("image/png", ImportedImageValidator.validate(png, "image/png"))
        assertNull(ImportedImageValidator.validate(png, "image/jpeg"))
        assertNull(ImportedImageValidator.validate(byteArrayOf(1, 2, 3), "image/png"))
        assertNull(ImportedImageValidator.canonicalMime("image/gif"))
    }

    @Test fun enforcesImageSizeLimitAndCanonicalizesJpegAliases() {
        assertEquals("image/jpeg", ImportedImageValidator.canonicalMime("image/jpg; charset=binary"))
        assertNull(ImportedImageValidator.validate(ByteArray(ImportedImageValidator.MAX_BYTES + 1), null))
    }

    @Test fun importedManifestRecordsOnlyImportTimeAndNeverInventsCaptureElapsedTime() {
        val manifest = importedCaptureManifest(
            captureId = "00000000-0000-4000-8000-000000000001",
            importedAtUtc = "2026-10-27T12:30:00Z",
            mimeType = "image/png",
            width = 1280,
            height = 720,
        )

        assertEquals("IMPORTED_IMAGE", manifest.source)
        assertEquals("IMPORT_TIME_ONLY", manifest.metadata["timeConfidence"])
        assertEquals(manifest.capturedAtUtc, manifest.metadata["importedAtUtc"])
        assertNull(manifest.capturedElapsedMs)
        assertNull(manifest.bootSessionId)
        assertNull(manifest.watchItemId)
    }
}
