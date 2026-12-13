package vn.dfscanskin.app.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import vn.dfscanskin.app.data.storage.AtomicFileStore
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ModelCatalogDiagnosticsTest {
    @Test fun writesOnlyBoundedPublicCatalogFieldsAndReplacesPreviousSnapshot() {
        val files = MemoryFiles()
        val store = ModelCatalogDiagnosticStore(File("catalog.json"), files, Clock.fixed(Instant.parse("2026-10-27T10:20:30Z"), ZoneOffset.UTC))

        store.record(listOf(AvailableModel("first-slug", "First model")))
        store.record(listOf(AvailableModel("current-slug", "Current model")))

        assertEquals(ModelCatalogDiagnosticSnapshot(capturedAtUtc = "2026-10-27T10:20:30Z", models = listOf(CatalogDiagnosticModel("current-slug", "Current model"))), store.read())
        val encoded = files.bytes!!.toString(Charsets.UTF_8)
        assertTrue(encoded.contains("current-slug"))
        assertTrue(!encoded.contains("first-slug"))
        assertTrue(!encoded.contains("profileId"))
        assertTrue(!encoded.contains("accessToken"))
        assertTrue(!encoded.contains("requestBody"))
    }

    @Test fun rejectsCorruptAndOversizedSnapshotsBeforeUnboundedRead() {
        val file = File.createTempFile("catalog", ".json")
        try {
            val files = DiskFiles()
            val store = ModelCatalogDiagnosticStore(file, files)
            file.writeText("not-json")
            assertNull(store.read())
            file.writeBytes(ByteArray(ModelCatalogDiagnosticStore.MAX_BYTES + 1))
            assertNull(store.read())
            assertEquals(1, files.readCount)
        } finally {
            file.delete()
        }
    }

    @Test fun rejectsCatalogsThatExceedModelOrFieldBounds() {
        val store = ModelCatalogDiagnosticStore(File("catalog.json"), MemoryFiles())
        assertThrows(IllegalArgumentException::class.java) {
            store.record((0..ModelCatalogDiagnosticStore.MAX_MODELS).map { AvailableModel("slug-$it", "Model $it") })
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.record(listOf(AvailableModel("s".repeat(ModelCatalogDiagnosticStore.MAX_TEXT_LENGTH + 1), "Name")))
        }
    }

    private class MemoryFiles : AtomicFileStore {
        var bytes: ByteArray? = null
        var readCount = 0
        override fun write(file: File, bytes: ByteArray) { this.bytes = bytes.copyOf() }
        override fun read(file: File): ByteArray? { readCount++; return bytes?.copyOf() }
        override fun delete(file: File) { bytes = null }
        override fun files(directory: File) = emptyList<File>()
    }

    private class DiskFiles : AtomicFileStore {
        var readCount = 0
        override fun write(file: File, bytes: ByteArray) { file.writeBytes(bytes) }
        override fun read(file: File): ByteArray? { readCount++; return file.takeIf(File::isFile)?.readBytes() }
        override fun delete(file: File) { file.delete() }
        override fun files(directory: File) = directory.listFiles()?.toList().orEmpty()
    }
}
