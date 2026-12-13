package vn.dfscanskin.app.composition

import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import vn.dfscanskin.app.data.storage.AtomicFileStore
import vn.dfscanskin.app.data.storage.AtomicListingRuleStore

class ListingRulesStateTest {
    @Test
    fun failedImportsKeepActiveSnapshotAndRestoredRevisionIsStable() = runTest {
        val files = MemoryFiles()
        val state = ListingRulesState(AtomicListingRuleStore(File("rules.json"), files), UnconfinedTestDispatcher(testScheduler))
        state.initialize()
        val source = """{"version":1,"rules":[{"id":"m7-c","weapon":"M7","variant":"Superior | C","price":{"op":"LT","value":2500}}]}""".toByteArray()
        state.importJson(source)
        val active = state.snapshotForRun()
        assertNotNull(active)

        state.importJson("not json".toByteArray())
        assertEquals(active, state.snapshotForRun())
        state.importJson(byteArrayOf(0xC3.toByte(), 0x28))
        assertEquals(active, state.snapshotForRun())

        files.failWrites = true
        val replacement = source.decodeToString().replace("2500", "2800").toByteArray()
        state.importJson(replacement)
        assertEquals(active, state.snapshotForRun())
        assertNotNull(state.uiState.value.errorMessage)

        val restored = ListingRulesState(AtomicListingRuleStore(File("rules.json"), files), UnconfinedTestDispatcher(testScheduler))
        restored.initialize()
        assertEquals(active, restored.snapshotForRun())
        assertThrows(UnsupportedOperationException::class.java) {
            @Suppress("UNCHECKED_CAST")
            (active!!.ruleSet.rules as MutableList<Any?>).clear()
        }
    }

    @Test
    fun emptyStateDoesNotCreateOrActivateAnExampleConfiguration() = runTest {
        val state = ListingRulesState(AtomicListingRuleStore(File("rules.json"), MemoryFiles()), UnconfinedTestDispatcher(testScheduler))

        state.initialize()

        assertNull(state.snapshotForRun())
        assertEquals(null, state.uiState.value.errorMessage)
    }

    private class MemoryFiles : AtomicFileStore {
        private var bytes: ByteArray? = null
        var failWrites = false
        override fun write(file: File, bytes: ByteArray) {
            if (failWrites) throw IllegalStateException("simulated atomic write failure")
            this.bytes = bytes.copyOf()
        }
        override fun read(file: File): ByteArray? = bytes?.copyOf()
        override fun delete(file: File) { bytes = null }
        override fun files(directory: File): List<File> = emptyList()
    }
}