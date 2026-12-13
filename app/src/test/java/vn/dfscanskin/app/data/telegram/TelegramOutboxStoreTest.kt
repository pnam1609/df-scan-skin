package vn.dfscanskin.app.data.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.dfscanskin.app.data.storage.AtomicFileStore
import java.io.File

class TelegramOutboxStoreTest {
    @Test
    fun atomicallyPersistsAttemptTextAndDeliveryStateAcrossStoreRecreation() {
        val files = MemoryFiles()
        val file = File("telegram-outbox.bin")
        val store = AtomicTelegramOutboxStore(file, files)
        val record = TelegramOutboxEntry(
            alertId = "alert-1",
            opportunityId = "opportunity-1",
            destinationRef = "primary",
            createdAtUtc = "2026-10-28T00:00:00Z",
            state = TelegramOutboxState.RETRYABLE_FAILURE,
            attempts = listOf(
                TelegramDeliveryAttempt(
                    number = 1,
                    state = TelegramAttemptState.RETRYABLE_FAILURE,
                    startedAtUtc = "2026-10-28T00:00:01Z",
                    renderedPayload = "M7 Superior | C 2400",
                    outcomeCode = "rate_limited",
                    retryAfterSeconds = 30,
                    nextAttemptAtUtc = "2026-10-28T00:00:31Z",
                ),
            ),
            failureCode = "rate_limited",
        )

        store.replaceAll(listOf(record))
        val recovered = AtomicTelegramOutboxStore(file, files).readAll().single()

        assertEquals(record, recovered)
        assertFalse(String(files.read(file)!!, Charsets.UTF_8).contains("bot-token"))
        assertFalse(String(files.read(file)!!, Charsets.UTF_8).contains("chat-id"))
    }

    @Test
    fun sendingStateAndPayloadSurviveSoStartupCanMarkDeliveryUnknown() {
        val files = MemoryFiles()
        val file = File("telegram-outbox.bin")
        val store = AtomicTelegramOutboxStore(file, files)
        val record = TelegramOutboxEntry(
            alertId = "alert-2",
            opportunityId = "opportunity-2",
            destinationRef = "primary",
            createdAtUtc = "2026-10-28T00:00:00Z",
            state = TelegramOutboxState.SENDING,
            attempts = listOf(
                TelegramDeliveryAttempt(
                    1, TelegramAttemptState.SENDING, "2026-10-28T00:00:01Z", "rendered payload",
                ),
            ),
        )

        store.replaceAll(listOf(record))
        val restored = AtomicTelegramOutboxStore(file, files).readAll().single()

        assertEquals(TelegramOutboxState.SENDING, restored.state)
        assertEquals("rendered payload", restored.attempts.single().renderedPayload)
        assertTrue(restored.attempts.single().messageId == null)
    }

    @Test
    fun malformedOutboxIsRejectedInsteadOfSilentlyReset() {
        val files = MemoryFiles()
        val file = File("telegram-outbox.bin")
        files.write(file, byteArrayOf(1, 2, 3, 4))

        assertThrows(IllegalStateException::class.java) { AtomicTelegramOutboxStore(file, files).readAll() }
    }

    @Test
    fun writeFailurePreservesPriorAtomicOutboxSnapshot() {
        val files = MemoryFiles()
        val file = File("telegram-outbox.bin")
        val store = AtomicTelegramOutboxStore(file, files)
        val pending = TelegramOutboxEntry("alert-1", "opportunity-1", "primary", "2026-10-28T00:00:00Z", TelegramOutboxState.PENDING, emptyList())
        store.replaceAll(listOf(pending))
        val failingFiles = object : AtomicFileStore by files {
            override fun write(file: File, bytes: ByteArray) { throw IllegalStateException("write failed") }
        }

        assertThrows(IllegalStateException::class.java) {
            AtomicTelegramOutboxStore(file, failingFiles).replaceAll(listOf(pending.copy(state = TelegramOutboxState.CANCELLED)))
        }
        assertEquals(listOf(pending), store.readAll())
    }

    private class MemoryFiles : AtomicFileStore {
        private val values = mutableMapOf<String, ByteArray>()
        override fun write(file: File, bytes: ByteArray) { values[file.path] = bytes.copyOf() }
        override fun read(file: File) = values[file.path]?.copyOf()
        override fun delete(file: File) { values.remove(file.path) }
        override fun files(directory: File) = emptyList<File>()
    }
}
