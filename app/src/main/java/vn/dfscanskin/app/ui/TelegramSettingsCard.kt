package vn.dfscanskin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import vn.dfscanskin.app.data.telegram.TelegramConfigStatus
import vn.dfscanskin.app.data.telegram.TelegramSettingsState

@Composable
fun TelegramSettingsCard(settings: TelegramSettingsState) {
    val ui by settings.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var botToken by remember { mutableStateOf("") }
    var chatId by remember { mutableStateOf("") }
    var showClearConfirmation by remember { mutableStateOf(false) }

    LaunchedEffect(settings) { settings.refresh() }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Thông báo Telegram", style = MaterialTheme.typography.titleLarge)
            Text(
                "Cấu hình đã lưu được mã hóa trên thiết bị. Tin nhắn thử chỉ gửi khi bạn nhấn nút gửi riêng.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Trạng thái: ${when (ui.status) {
                    TelegramConfigStatus.NOT_CONFIGURED -> "Chưa cấu hình"
                    TelegramConfigStatus.READY -> "Đã cấu hình (thông tin được ẩn)"
                    TelegramConfigStatus.INVALID -> "Cấu hình không khả dụng"
                }}",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = botToken,
                onValueChange = { botToken = it },
                label = { Text("Bot token") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                enabled = !ui.isBusy,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = chatId,
                onValueChange = { chatId = it },
                label = { Text("Chat ID hoặc @tên_kênh") },
                singleLine = true,
                enabled = !ui.isBusy,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    scope.launch {
                        if (settings.save(botToken, chatId)) {
                            botToken = ""
                            chatId = ""
                        }
                    }
                },
                enabled = !ui.isBusy && botToken.isNotBlank() && chatId.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Lưu cấu hình") }
            Button(
                onClick = { scope.launch { settings.sendTestAfterExplicitTap() } },
                enabled = !ui.isBusy && ui.status == TelegramConfigStatus.READY && botToken.isBlank() && chatId.isBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (ui.isBusy) "Đang xử lý…" else "Gửi thử cấu hình đã lưu") }
            if (ui.status != TelegramConfigStatus.NOT_CONFIGURED) {
                TextButton(
                    onClick = { showClearConfirmation = true },
                    enabled = !ui.isBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Xóa cấu hình đã lưu") }
            }
            ui.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text("Xóa cấu hình Telegram?") },
            text = { Text("Bot token và chat đích đã lưu trên thiết bị sẽ bị xóa.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmation = false
                        scope.launch { settings.clearSavedConfiguration() }
                    },
                ) { Text("Xóa") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmation = false }) { Text("Hủy") }
            },
        )
    }
}
