package vn.dfscanskin.app.data.storage

import java.io.File
import java.nio.file.Files
import java.util.Properties
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileCaptureRepositoryTest {
    @Test
    fun commitAndRestartRestoresBytesAndManifest() = withTempDirectory { root ->
        val id = UUID.randomUUID().toString()
        val bytes = byteArrayOf(1, 2, 3, 4)
        val first = repository(root).save(bytes, manifest(id))

        val restarted = repository(root)
        assertEquals(ProcessingState.COMPLETE, first.processingState)
        assertEquals(first, restarted.get(id))
        assertArrayEquals(bytes, restarted.readImage(id))
    }

    @Test
    fun interruptedImageCommitRecoversWithoutPublishingCompleteRecord() = withTempDirectory { root ->
        val id = UUID.randomUUID().toString()
        val failing = repository(root, FailOnWrite(2))

        runCatching { failing.save(byteArrayOf(9, 8), manifest(id)) }
        val report = repository(root).recover()

        assertEquals(listOf(id), report.removedIncompleteIds)
        assertNull(repository(root).get(id))
        assertFalse(File(root, "images/$id.image").exists())
    }

    @Test
    fun interruptedCompleteManifestReplacementDoesNotSurviveRecovery() = withTempDirectory { root ->
        val id = UUID.randomUUID().toString()
        runCatching { repository(root, FailOnWrite(3)).save(byteArrayOf(7), manifest(id)) }

        val restarted = repository(root)
        assertEquals(listOf(id), restarted.recover().removedIncompleteIds)
        assertNull(restarted.get(id))
        assertFalse(File(root, "images/$id.image").exists())
    }

    @Test
    fun recoveryDropsCorruptImageAndUnregisteredOwnedOrphanOnly() = withTempDirectory { root ->
        val id = UUID.randomUUID().toString()
        val nonOwnedImage = File(root, "images/user-import.image")
        repository(root).save(byteArrayOf(3, 4), manifest(id))
        File(root, "images/$id.image").writeBytes(byteArrayOf(0))
        File(root, "images/${UUID.randomUUID()}.image").writeBytes(byteArrayOf(5))
        File(root, "images/user-import.jpg").writeBytes(byteArrayOf(6))
        nonOwnedImage.writeBytes(byteArrayOf(7))

        val report = repository(root).recover()

        assertEquals(listOf(id), report.removedIncompleteIds)
        assertNull(repository(root).get(id))
        assertTrue(File(root, "images/user-import.jpg").exists())
        assertTrue(nonOwnedImage.exists())
        assertEquals(1, report.removedOrphanImageNames.size)
    }

    @Test
    fun recoveryRemovesInterruptedOwnedTemporaryFilesOnly() = withTempDirectory { root ->
        val repo = repository(root)
        val captureId = UUID.randomUUID().toString()
        val writeId = UUID.randomUUID().toString()
        val ownedTemporary = File(root, "images/.$captureId.image.$writeId.tmp")
        val unrelatedTemporary = File(root, "images/.user-import.image.$writeId.tmp")
        ownedTemporary.writeBytes(byteArrayOf(1, 2))
        unrelatedTemporary.writeBytes(byteArrayOf(3, 4))

        val report = repo.recover()

        assertEquals(listOf(ownedTemporary.name), report.removedTemporaryNames)
        assertFalse(ownedTemporary.exists())
        assertTrue(unrelatedTemporary.exists())
    }

    @Test
    fun futureSchemaRecordAndImageArePreservedButNotExposedToCurrentReaders() = withTempDirectory { root ->
        val id = UUID.randomUUID().toString()
        repository(root).save(byteArrayOf(2, 4, 6), manifest(id))
        val manifestFile = File(root, "manifests/$id.manifest")
        val properties = Properties()
        manifestFile.inputStream().use { properties.load(it) }
        properties.setProperty("schemaVersion", "2")
        manifestFile.outputStream().use { properties.store(it, null) }

        val repo = repository(root)
        val originalManifestBytes = manifestFile.readBytes()
        assertTrue(repo.recover().removedIncompleteIds.isEmpty())
        assertNull(repo.get(id))
        assertTrue(repo.enforceRetention(0, emptySet()).isEmpty())
        repo.delete(id)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { repo.save(byteArrayOf(9), manifest(id)) }
        assertArrayEquals(originalManifestBytes, manifestFile.readBytes())
        assertTrue(manifestFile.exists())
        assertTrue(File(root, "images/$id.image").exists())
    }

    @Test
    fun mismatchedManifestIdentityCannotDeleteAnotherCaptureAsset() = withTempDirectory { root ->
        val actualId = UUID.randomUUID().toString()
        val fileId = UUID.randomUUID().toString()
        val repo = repository(root)
        repo.save(byteArrayOf(3, 1, 4), manifest(actualId))
        val actualManifest = File(root, "manifests/$actualId.manifest")
        val mismatchedManifest = File(root, "manifests/$fileId.manifest")
        actualManifest.copyTo(mismatchedManifest)

        assertTrue(repo.recover().removedIncompleteIds.isEmpty())
        assertTrue(mismatchedManifest.exists())
        assertArrayEquals(byteArrayOf(3, 1, 4), repo.readImage(actualId))
        assertEquals(actualId, repo.get(actualId)?.captureId)
        assertNull(repo.get(fileId))
    }

    @Test
    fun exportOmitsPrivateUriAndImageStorageDetails() = withTempDirectory { root ->
        val id = UUID.randomUUID().toString()
        repository(root).save(byteArrayOf(1), manifest(id).copy(sourceUriForDisplay = "content://private/document/42", metadata = mapOf("diagnostic" to "refresh-token-secret")))

        val exported = requireNotNull(repository(root).exportManifest(id))
        val text = exported.toString()

        assertFalse(text.contains("content://private"))
        assertFalse(text.contains("$id.image"))
        assertFalse(text.contains("imageSha256"))
        assertFalse(text.contains("refresh-token-secret"))
    }

    @Test
    fun retentionSkipsActiveEvidenceAndDeletesOnlyRegisteredCaptures() = withTempDirectory { root ->
        val old = UUID.randomUUID().toString()
        val current = UUID.randomUUID().toString()
        val repo = repository(root)
        repo.save(byteArrayOf(1), manifest(old).copy(capturedAtUtc = "2026-10-01T00:00:00Z"))
        repo.save(byteArrayOf(2), manifest(current).copy(capturedAtUtc = "2026-10-02T00:00:00Z"))
        File(root, "images/user-import.jpg").writeBytes(byteArrayOf(3))

        assertEquals(listOf(current), repo.enforceRetention(0, setOf(old)))
        assertTrue(File(root, "images/$old.image").exists())
        assertFalse(File(root, "images/$current.image").exists())
        assertTrue(File(root, "images/user-import.jpg").exists())
        assertEquals(listOf(old), repo.enforceRetention(0, emptySet()))
        assertTrue(File(root, "images/user-import.jpg").exists())
    }

    @Test
    fun retentionOrdersUtcInstantsIncludingFractionalSeconds() = withTempDirectory { root ->
        val earlier = UUID.randomUUID().toString()
        val later = UUID.randomUUID().toString()
        val repo = repository(root)
        repo.save(byteArrayOf(1), manifest(earlier).copy(capturedAtUtc = "2026-10-02T00:00:00.100Z"))
        repo.save(byteArrayOf(2), manifest(later).copy(capturedAtUtc = "2026-10-02T00:00:00.900Z"))

        assertEquals(listOf(earlier), repo.enforceRetention(1, emptySet()))
    }

    private fun repository(root: File, store: AtomicFileStore = AtomicFileStoreImpl()) =
        FileCaptureRepository(File(root, "manifests"), File(root, "images"), store)

    private fun manifest(id: String) = CaptureManifest(
        captureId = id, runId = "run-opaque", watchItemId = null, source = "imported",
        imageFileName = "ignored", imageSha256 = "ignored", imageSizeBytes = 0,
        capturedAtUtc = "2026-10-27T00:00:00Z", capturedElapsedMs = 1200L, bootSessionId = "boot-opaque",
        width = 100, height = 200, orientationDegrees = 90, pageId = "page-opaque", viewportId = "viewport-1", sequence = 1,
        pairedCaptureId = null, sourceUriForDisplay = null, metadata = mapOf("futureField" to "raw unknown value"),
    )

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("dfscan-storage-test-").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private class FailOnWrite(private val failureIndex: Int, private val delegate: AtomicFileStoreImpl = AtomicFileStoreImpl()) : AtomicFileStore by delegate {
        private var writes = 0
        override fun write(file: File, bytes: ByteArray) {
            if (++writes == failureIndex) error("simulated process interruption")
            delegate.write(file, bytes)
        }
    }
}
