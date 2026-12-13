package vn.dfscanskin.app.data.storage

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AtomicListingRuleStoreTest {
    @Test
    fun storesExactJsonAndPreservesPreviousBytesWhenAtomicWriteFails() {
        val files = MemoryAtomicFileStore()
        val store = AtomicListingRuleStore(File("rules.json"), files)
        val first = "{\"version\":1,\"rules\":[]}".toByteArray()
        val replacement = "{ \"version\": 1, \"rules\": [] }".toByteArray()

        store.replace(first)
        assertArrayEquals(first, store.read())
        files.failWrites = true
        assertThrows(IllegalStateException::class.java) { store.replace(replacement) }
        assertArrayEquals(first, store.read())
    }

    @Test
    fun rejectsOversizedDataBeforeWriting() {
        val files = MemoryAtomicFileStore()
        val store = AtomicListingRuleStore(File("rules.json"), files)

        assertThrows(IllegalArgumentException::class.java) {
            store.replace(ByteArray(AtomicListingRuleStore.MAX_BYTES + 1))
        }
        assertNull(store.read())
        assertTrue(files.values.isEmpty())
    }

    private class MemoryAtomicFileStore : AtomicFileStore {
        val values = mutableMapOf<String, ByteArray>()
        var failWrites = false

        override fun write(file: File, bytes: ByteArray) {
            if (failWrites) throw IllegalStateException("simulated atomic write failure")
            values[file.path] = bytes.copyOf()
        }

        override fun read(file: File): ByteArray? = values[file.path]?.copyOf()
        override fun delete(file: File) { values.remove(file.path) }
        override fun files(directory: File): List<File> = emptyList()
    }
}