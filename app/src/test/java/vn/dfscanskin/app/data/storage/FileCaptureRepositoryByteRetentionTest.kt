package vn.dfscanskin.app.data.storage

import java.io.File
import java.nio.file.Files
import java.util.Properties
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileCaptureRepositoryByteRetentionTest {
    @Test
    fun byteLimitEvictsOldestOwnedCapturesUntilWithinLimit() = withTempDirectory { root ->
        val repo = repository(root)
        val oldest = UUID.randomUUID().toString()
        val middle = UUID.randomUUID().toString()
        val newest = UUID.randomUUID().toString()
        repo.save(ByteArray(4) { 1 }, manifest(oldest, "2026-10-01T00:00:00Z"))
        repo.save(ByteArray(3) { 2 }, manifest(middle, "2026-10-02T00:00:00Z"))
        repo.save(ByteArray(2) { 3 }, manifest(newest, "2026-10-03T00:00:00Z"))

        val result = repo.enforceOwnedImageByteLimit(5, emptySet())

        assertEquals(9L, result.bytesBefore)
        assertEquals(5L, result.bytesAfter)
        assertEquals(listOf(oldest), result.removedCaptureIds)
        assertEquals(ByteRetentionStatus.WITHIN_LIMIT, result.status)
        assertFalse(File(root, "images/$oldest.image").exists())
        assertTrue(File(root, "images/$middle.image").exists())
        assertTrue(File(root, "images/$newest.image").exists())
    }

    @Test
    fun activeAndUnresolvedEvidenceCanTruthfullyBlockLimit() = withTempDirectory { root ->
        val repo = repository(root)
        val active = UUID.randomUUID().toString()
        val eligible = UUID.randomUUID().toString()
        repo.save(ByteArray(5) { 1 }, manifest(active, "2026-10-01T00:00:00Z"))
        repo.save(ByteArray(3) { 2 }, manifest(eligible, "2026-10-02T00:00:00Z"))

        val result = repo.enforceOwnedImageByteLimit(4, setOf(active))

        assertEquals(listOf(eligible), result.removedCaptureIds)
        assertEquals(5L, result.bytesAfter)
        assertEquals(ByteRetentionStatus.LIMIT_UNMET_PROTECTED_DATA, result.status)
        assertEquals(setOf(ByteRetentionBlocker.ACTIVE_EVIDENCE), result.protectedCaptureIds[active])
    }

    @Test
    fun futureCorruptAndMismatchedRecordsProtectReferencedCanonicalImages() = withTempDirectory { root ->
        val repo = repository(root)
        val future = UUID.randomUUID().toString()
        val corrupt = UUID.randomUUID().toString()
        val referencedOwner = UUID.randomUUID().toString()
        val mismatchRecord = UUID.randomUUID().toString()
        repo.save(ByteArray(2) { 1 }, manifest(future, "2026-10-01T00:00:00Z"))
        repo.save(ByteArray(2) { 2 }, manifest(referencedOwner, "2026-10-02T00:00:00Z"))
        File(root, "manifests/$corrupt.manifest").writeText("not a properties manifest")
        File(root, "manifests/$mismatchRecord.manifest").writeBytes(File(root, "manifests/$referencedOwner.manifest").readBytes())
        markFutureSchema(File(root, "manifests/$future.manifest"))

        val result = repo.enforceOwnedImageByteLimit(0, emptySet())

        assertEquals(ByteRetentionStatus.LIMIT_UNMET_PROTECTED_DATA, result.status)
        assertTrue(File(root, "images/$future.image").exists())
        assertTrue(File(root, "images/$referencedOwner.image").exists())
        assertTrue(result.protectedCaptureIds.containsKey(future))
        assertTrue(result.protectedCaptureIds.containsKey(corrupt))
        assertTrue(result.protectedCaptureIds.containsKey(referencedOwner))
        assertEquals(4L, result.bytesAfter)
    }

    @Test
    fun unresolvedManifestPreventsDeletingUnregisteredUuidOrphanAndForeignImagesStayOutOfBudget() = withTempDirectory { root ->
        val repo = repository(root)
        val corrupt = UUID.randomUUID().toString()
        val orphan = UUID.randomUUID().toString()
        File(root, "manifests/$corrupt.manifest").writeText("broken")
        File(root, "images/$orphan.image").writeBytes(byteArrayOf(1, 2, 3, 4))
        val foreign = File(root, "images/imported-photo.jpg").apply { writeBytes(ByteArray(500)) }

        val result = repo.enforceOwnedImageByteLimit(0, emptySet())

        assertEquals(4L, result.bytesBefore)
        assertEquals(4L, result.bytesAfter)
        assertEquals(ByteRetentionStatus.LIMIT_UNMET_PROTECTED_DATA, result.status)
        assertTrue(File(root, "images/$orphan.image").exists())
        assertTrue(foreign.exists())
    }

    @Test
    fun integrityInvalidImageStillCountsTowardLimitAndIsProtected() = withTempDirectory { root ->
        val repo = repository(root)
        val id = UUID.randomUUID().toString()
        repo.save(byteArrayOf(1, 2), manifest(id, "2026-10-01T00:00:00Z"))
        File(root, "images/$id.image").writeBytes(ByteArray(7))

        val result = repo.enforceOwnedImageByteLimit(0, emptySet())

        assertEquals(7L, result.bytesBefore)
        assertEquals(7L, result.bytesAfter)
        assertEquals(ByteRetentionStatus.LIMIT_UNMET_PROTECTED_DATA, result.status)
        assertEquals(setOf(ByteRetentionBlocker.IMAGE_INTEGRITY_FAILURE), result.protectedCaptureIds[id])
        assertTrue(File(root, "images/$id.image").exists())
    }

    @Test
    fun failedDeletionReportsActualBytesAndCleanupBlocker() = withTempDirectory { root ->
        val id = UUID.randomUUID().toString()
        val image = File(root, "images/$id.image")
        image.parentFile!!.mkdirs()
        image.writeBytes(ByteArray(6))
        val repo = FileCaptureRepository(File(root, "manifests"), File(root, "images"), FailImageDelete())

        val result = repo.enforceOwnedImageByteLimit(0, emptySet())

        assertEquals(6L, result.bytesBefore)
        assertEquals(6L, result.bytesAfter)
        assertEquals(ByteRetentionStatus.LIMIT_UNMET_PROTECTED_DATA, result.status)
        assertEquals(setOf(ByteRetentionBlocker.CLEANUP_FAILED), result.protectedCaptureIds[id])
        assertTrue(image.exists())
    }

    private fun markFutureSchema(file: File) {
        val properties = Properties()
        file.inputStream().use(properties::load)
        properties.setProperty("schemaVersion", "99")
        file.outputStream().use { properties.store(it, null) }
    }

    private fun repository(root: File) = FileCaptureRepository(File(root, "manifests"), File(root, "images"))

    private fun manifest(id: String, capturedAtUtc: String) = CaptureManifest(
        captureId = id, runId = "run", watchItemId = null, source = "capture", imageFileName = "ignored",
        imageSha256 = "ignored", imageSizeBytes = 0, capturedAtUtc = capturedAtUtc, capturedElapsedMs = null,
        bootSessionId = null, width = null, height = null, orientationDegrees = null, pageId = null,
        viewportId = null, sequence = null, pairedCaptureId = null, sourceUriForDisplay = null,
    )

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("dfscan-byte-retention-test-").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private class FailImageDelete : AtomicFileStore by AtomicFileStoreImpl() {
        override fun delete(file: File) {
            if (file.name.endsWith(".image")) error("simulated image cleanup failure")
            AtomicFileStoreImpl().delete(file)
        }
    }
}
