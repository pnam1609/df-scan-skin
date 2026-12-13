package vn.dfscanskin.app.data.telegram

import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TelegramSettingsStateTest {
    @Test
    fun saveExposesOnlyRedactedReadyStateAndClearsBusyFlag() = runTest {
        val store = MemoryConfigStore()
        val repository = TelegramDeliveryConfigRepository(store)
        val settings = state(repository)
        val token = validToken()

        assertTrue(settings.save(token, "-1001234567890"))

        assertEquals(TelegramConfigStatus.READY, settings.uiState.value.status)
        assertFalse(settings.uiState.value.isBusy)
        assertEquals("Đã lưu cấu hình Telegram an toàn.", settings.uiState.value.message)
        assertFalse(settings.uiState.value.toString().contains(token))
    }

    @Test
    fun invalidConfigShowsSafeValidationStateWithoutEchoingInput() = runTest {
        val settings = state(TelegramDeliveryConfigRepository(MemoryConfigStore()))

        assertFalse(settings.save("private-invalid-token", "bad-chat"))

        assertEquals(TelegramConfigStatus.NOT_CONFIGURED, settings.uiState.value.status)
        assertEquals("Bot token không hợp lệ.", settings.uiState.value.message)
        assertFalse(settings.uiState.value.toString().contains("private-invalid-token"))
    }

    @Test
    fun testMessageRequiresSavedConfigurationAndUsesFixedSenderOnlyAfterExplicitMethodCall() = runTest {
        var sends = 0
        val transport = TelegramTextTransport { _, _, text ->
            sends++
            assertEquals("DFScanSkin: Telegram test message", text)
            TelegramSendOutcome.Confirmed(12)
        }
        val settings = state(TelegramDeliveryConfigRepository(MemoryConfigStore()), transport)

        settings.sendTestAfterExplicitTap()
        assertEquals(0, sends)

        settings.save(validToken(), "123456")
        settings.sendTestAfterExplicitTap()

        assertEquals(1, sends)
        assertEquals("Đã gửi tin nhắn kiểm tra.", settings.uiState.value.message)
        assertFalse(settings.uiState.value.isBusy)
    }

    @Test
    fun clearRemovesSavedConfigurationAndLeavesOnlyRedactedStatus() = runTest {
        val store = MemoryConfigStore()
        val repository = TelegramDeliveryConfigRepository(store)
        val settings = state(repository)
        val token = validToken()
        val chatId = "-1001234567890"
        assertTrue(settings.save(token, chatId))
        assertEquals(token, repository.readValidated()?.botToken)

        settings.clearSavedConfiguration()

        assertEquals(null, repository.readValidated())
        assertEquals(TelegramConfigStatus.NOT_CONFIGURED, settings.uiState.value.status)
        assertEquals("Đã xóa cấu hình Telegram đã lưu.", settings.uiState.value.message)
        assertFalse(settings.uiState.value.toString().contains(token))
        assertFalse(settings.uiState.value.toString().contains(chatId))
    }

    private fun state(
        config: TelegramDeliveryConfigRepository,
        transport: TelegramTextTransport = TelegramTextTransport { _, _, _ -> error("No request expected") },
    ) = TelegramSettingsState(
        config,
        TelegramTestMessageSender(config, transport),
        UnconfinedTestDispatcher(),
    )

    private fun validToken() = "123456789:abcdefghijklmnopqrstuvwxyz_ABC-123"

    private class MemoryConfigStore : TelegramDeliveryConfigStore {
        private var value: TelegramDeliveryConfig? = null
        override fun replace(botToken: String, chatId: String) { value = TelegramDeliveryConfig(botToken, chatId) }
        override fun read() = value
        override fun delete() { value = null }
    }
}
