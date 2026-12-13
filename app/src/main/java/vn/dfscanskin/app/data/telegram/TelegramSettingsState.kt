package vn.dfscanskin.app.data.telegram

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class TelegramSettingsUiState(
    val status: TelegramConfigStatus = TelegramConfigStatus.NOT_CONFIGURED,
    val isBusy: Boolean = false,
    val message: String? = null,
)

/** Runs encrypted config access and explicit Telegram test sends away from the UI thread. */
class TelegramSettingsState(
    private val config: TelegramDeliveryConfigRepository,
    private val testSender: TelegramTestMessageSender,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutableUiState = MutableStateFlow(TelegramSettingsUiState())
    val uiState: StateFlow<TelegramSettingsUiState> = mutableUiState.asStateFlow()

    suspend fun refresh() {
        if (mutableUiState.value.isBusy) return
        mutableUiState.value = mutableUiState.value.copy(isBusy = true, message = null)
        try {
            mutableUiState.value = withContext(ioDispatcher) {
                TelegramSettingsUiState(status = config.status().status)
            }
        } catch (cancelled: CancellationException) {
            mutableUiState.value = mutableUiState.value.copy(isBusy = false)
            throw cancelled
        } catch (_: Exception) {
            mutableUiState.value = TelegramSettingsUiState(TelegramConfigStatus.INVALID, message = STORAGE_ERROR)
        }
    }

    suspend fun save(botToken: String, chatId: String): Boolean {
        if (mutableUiState.value.isBusy) return false
        mutableUiState.value = mutableUiState.value.copy(isBusy = true, message = null)
        return try {
            val (result, status) = withContext(ioDispatcher) {
                val writeResult = config.replace(botToken, chatId)
                writeResult to config.status().status
            }
            mutableUiState.value = TelegramSettingsUiState(
                status = status,
                message = when (result) {
                    TelegramConfigWriteResult.Saved -> SAVED
                    is TelegramConfigWriteResult.Rejected -> result.error.toSafeMessage()
                },
            )
            result == TelegramConfigWriteResult.Saved
        } catch (cancelled: CancellationException) {
            mutableUiState.value = mutableUiState.value.copy(isBusy = false)
            throw cancelled
        } catch (_: Exception) {
            mutableUiState.value = TelegramSettingsUiState(TelegramConfigStatus.INVALID, message = STORAGE_ERROR)
            false
        }
    }

    suspend fun sendTestAfterExplicitTap() {
        if (mutableUiState.value.isBusy || mutableUiState.value.status != TelegramConfigStatus.READY) return
        mutableUiState.value = mutableUiState.value.copy(isBusy = true, message = null)
        try {
            val result = withContext(ioDispatcher) { testSender.sendAfterUserAction(explicitlyRequested = true) }
            mutableUiState.value = mutableUiState.value.copy(
                isBusy = false,
                message = when (result) {
                    TelegramTestMessageResult.NotExplicitlyRequested -> TEST_NOT_SENT
                    TelegramTestMessageResult.ConfigurationUnavailable -> CONFIG_UNAVAILABLE
                    is TelegramTestMessageResult.Sent -> TEST_SENT
                    TelegramTestMessageResult.RateLimited -> RATE_LIMITED
                    TelegramTestMessageResult.Rejected -> TEST_REJECTED
                    TelegramTestMessageResult.DeliveryUnknown -> DELIVERY_UNKNOWN
                },
            )
        } catch (cancelled: CancellationException) {
            mutableUiState.value = mutableUiState.value.copy(isBusy = false)
            throw cancelled
        } catch (_: Exception) {
            mutableUiState.value = mutableUiState.value.copy(isBusy = false, message = DELIVERY_UNKNOWN)
        }
    }

    suspend fun clearSavedConfiguration() {
        if (mutableUiState.value.isBusy || mutableUiState.value.status == TelegramConfigStatus.NOT_CONFIGURED) return
        mutableUiState.value = mutableUiState.value.copy(isBusy = true, message = null)
        try {
            val status = withContext(ioDispatcher) {
                config.clear()
                config.status().status
            }
            mutableUiState.value = TelegramSettingsUiState(status = status, message = CONFIG_CLEARED)
        } catch (cancelled: CancellationException) {
            mutableUiState.value = mutableUiState.value.copy(isBusy = false)
            throw cancelled
        } catch (_: Exception) {
            mutableUiState.value = TelegramSettingsUiState(TelegramConfigStatus.INVALID, message = STORAGE_ERROR)
        }
    }

    private fun TelegramConfigError.toSafeMessage() = when (this) {
        TelegramConfigError.INVALID_BOT_TOKEN -> INVALID_TOKEN
        TelegramConfigError.INVALID_CHAT_DESTINATION -> INVALID_CHAT
        TelegramConfigError.STORAGE_UNAVAILABLE -> STORAGE_ERROR
    }

    private companion object {
        const val SAVED = "Đã lưu cấu hình Telegram an toàn."
        const val CONFIG_CLEARED = "Đã xóa cấu hình Telegram đã lưu."
        const val INVALID_TOKEN = "Bot token không hợp lệ."
        const val INVALID_CHAT = "Chat ID hoặc tên kênh không hợp lệ."
        const val STORAGE_ERROR = "Không thể đọc hoặc lưu cấu hình Telegram trên thiết bị."
        const val CONFIG_UNAVAILABLE = "Cấu hình Telegram chưa sẵn sàng."
        const val TEST_SENT = "Đã gửi tin nhắn kiểm tra."
        const val RATE_LIMITED = "Telegram yêu cầu chờ trước khi gửi lại."
        const val TEST_REJECTED = "Telegram từ chối tin nhắn kiểm tra; hãy kiểm tra cấu hình."
        const val DELIVERY_UNKNOWN = "Chưa xác định được kết quả gửi tin nhắn kiểm tra."
        const val TEST_NOT_SENT = "Chưa gửi tin nhắn kiểm tra."
    }
}
