package vn.dfscanskin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import vn.dfscanskin.app.composition.ListingRulesState
import vn.dfscanskin.app.domain.rules.PriceOperator

@Composable
fun ListingRulesCard(state: ListingRulesState, onChooseJson: () -> Unit) {
    LaunchedEffect(state) { state.initialize() }
    val ui by state.uiState.collectAsState()
    val snapshot = ui.snapshot
    val scope = rememberCoroutineScope()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Quy tắc giá", style = MaterialTheme.typography.titleLarge)
            when {
                ui.isLoading -> Text("Đang đọc cấu hình…", style = MaterialTheme.typography.bodyMedium)
                snapshot == null -> Text(
                    "Chưa có quy tắc. Hãy chọn tệp JSON của bạn để nhập cấu hình.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> {
                    Text("Đang dùng ${snapshot.ruleSet.rules.size} quy tắc.", style = MaterialTheme.typography.bodyMedium)
                    snapshot.ruleSet.rules.forEach { rule ->
                        val operator = when (rule.price.operator) {
                            PriceOperator.LT -> "nhỏ hơn"
                            PriceOperator.LTE -> "nhỏ hơn hoặc bằng"
                        }
                        Text("${rule.weapon} · ${rule.variant} · giá $operator ${rule.price.value}")
                    }
                }
            }
            ui.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = onChooseJson, enabled = !ui.isLoading, modifier = Modifier.fillMaxWidth()) {
                Text("Chọn tệp JSON")
            }
            if (ui.snapshot != null) {
                OutlinedButton(
                    onClick = { scope.launch { state.removeConfiguration() } },
                    enabled = !ui.isLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Xóa cấu hình") }
            }
        }
    }
}
