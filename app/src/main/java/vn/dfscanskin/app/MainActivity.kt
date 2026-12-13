package vn.dfscanskin.app

import android.os.Bundle
import android.media.projection.MediaProjectionManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import vn.dfscanskin.app.composition.AuthProbeState
import vn.dfscanskin.app.composition.AuthProbeUiState
import vn.dfscanskin.app.composition.DFScanSkinAppGraph
import vn.dfscanskin.app.platform.capture.CaptureProjectionService
import vn.dfscanskin.app.platform.capture.CaptureProjectionState
import vn.dfscanskin.app.platform.capture.ProjectionStatus
import vn.dfscanskin.app.platform.settings.AndroidListingRulesImporter
import vn.dfscanskin.app.ui.ListingRulesCard
import vn.dfscanskin.app.ui.TelegramSettingsCard
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            CaptureProjectionService.start(applicationContext, result.resultCode, data)
        } else {
            CaptureProjectionService.consentCancelled()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DFScanSkinStatusScreen(
                DFScanSkinAppGraph.authProbe(applicationContext),
                ::requestCapture,
            )
        }
    }

    override fun onPause() {
        if (CaptureProjectionService.isActive()) CaptureProjectionService.stopForOwnerExit(this)
        super.onPause()
    }

    private fun requestCapture() {
        launchProjectionConsent()
    }

    private fun launchProjectionConsent() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

}

@Composable
private fun DFScanSkinStatusScreen(
    state: AuthProbeState,
    requestCapture: () -> Unit,
) {
    val ui by state.uiState.collectAsState()
    val capture by CaptureProjectionState.states.collectAsState()
    val context = LocalContext.current
    val rulesState = remember { DFScanSkinAppGraph.listingRules(context.applicationContext) }
    val telegramSettings = remember { DFScanSkinAppGraph.telegramSettings(context.applicationContext) }
    val rulesImporter = remember { AndroidListingRulesImporter(context.contentResolver) }
    val scope = rememberCoroutineScope()
    val rulesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { rulesState.importFrom { rulesImporter.read(uri) } }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) state.importScreenshot(uri)
    }
    MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF356859), background = Color(0xFFF5F7F4))) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("DFScanSkin", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color(0xFF19352D))
                Text("Kiểm tra kết nối tài khoản", style = MaterialTheme.typography.bodyLarge, color = Color(0xFF53635C))
                Text("Tự động chụp và điều khiển trò chơi hiện không khả dụng trong bản này.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53635C))

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Trạng thái", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        StatusRow("Danh tính", when { ui.isInitializing -> "Đang kiểm tra"; ui.hasVerifiedIdentity -> "Đã xác thực"; else -> "Chưa kết nối" })
                        StatusRow(
                            "Quyền dùng gói ChatGPT",
                            when {
                                ui.isInitializing -> "Đang kiểm tra"
                                !ui.hasVerifiedIdentity -> "Chưa xác định"
                                ui.hasPlanUsePermission -> "Đã được cấp"
                                else -> "Chưa được cấp"
                            }
                        )
                        StatusRow("Dữ liệu quét", "Chưa có")
                    }
                }

                if (ui.notice != null) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            ui.notice.orEmpty(),
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF40564C)
                        )
                    }
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Kiểm tra chụp màn hình", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Phiên thủ công, tối đa 10 giây và hai ảnh riêng. Android sẽ hỏi quyền mỗi lần. Hãy giữ DFScanSkin ở màn hình này; không điều hướng tới game hoặc màn hình riêng tư. Ảnh lưu trong vùng riêng của ứng dụng; không được tải lên hay phân tích tự động.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF53635C),
                        )
                        StatusRow("Trạng thái", capture.status.label)
                        Text(capture.message, style = MaterialTheme.typography.bodySmall, color = Color(0xFF53635C))
                        if (capture.savedCaptureIds.isNotEmpty()) StatusRow("Ảnh đã lưu", capture.savedCaptureIds.size.toString())
                        Button(
                            onClick = requestCapture,
                            enabled = capture.status != ProjectionStatus.CAPTURING && !ui.isBusy && !ui.isInitializing && !ui.isLoadingModels,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Kiểm tra chụp màn hình") }
                        if (capture.status == ProjectionStatus.CAPTURING) {
                            OutlinedButton(onClick = { CaptureProjectionService.stop(context) }, modifier = Modifier.fillMaxWidth()) { Text("Dừng phiên chụp") }
                        }
                    }
                }

                Button(onClick = state::connect, enabled = !ui.isBusy && !ui.isInitializing && !ui.isLoadingModels && (ui.hasVerifiedIdentity || !ui.hasPendingRegistration), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        when {
                            ui.isInitializing -> "Đang kiểm tra trạng thái…"
                            ui.hasPendingRegistration && !ui.hasVerifiedIdentity -> "Có đăng ký đang chờ"
                            ui.isSigningIn -> "Đang chờ xác nhận…"
                            ui.hasVerifiedIdentity -> "Kết nối lại với ChatGPT"
                            else -> "Tiếp tục với ChatGPT"
                        }
                    )
                }
                if (ui.isSigningIn) {
                    Text(
                        "Hoàn tất đăng nhập và xác nhận quyền trong Chrome, rồi quay lại DFScanSkin. Phiên chờ tối đa 10 phút; bạn có thể hủy bằng nút bên dưới.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF53635C),
                    )
                    OutlinedButton(onClick = state::cancelSignIn, modifier = Modifier.fillMaxWidth()) {
                        Text("Hủy đăng nhập")
                    }
                }
                if (ui.hasPendingRegistration) {
                    OutlinedButton(
                        onClick = state::retryPendingRegistration,
                        enabled = !ui.isBusy && !ui.isInitializing && !ui.isLoadingModels,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Thử lại bước đăng ký đang chờ")
                    }
                }

                if (ui.hasVerifiedIdentity) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("GPT 5.6", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            if (!ui.hasPlanUsePermission) {
                                Text(
                                    "Chưa truy vấn model vì tài khoản chưa cấp quyền dùng gói ChatGPT. Kết nối lại để xem lại quyền.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF53635C)
                                )
                            } else if (!ui.canLoadModels) {
                                Text(
                                    "Quyền đã được cấp nhưng phiên truy vấn không còn dùng được. Kết nối lại với ChatGPT để làm mới phiên.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF53635C)
                                )
                            } else if (ui.isLoadingModels) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    CircularProgressIndicator()
                                    Text("Đang tải danh sách từ tài khoản…")
                                }
                            } else if (ui.fixedModel != null) {
                                Text(
                                    "Đã xác nhận GPT 5.6 từ tài khoản. Ứng dụng luôn dùng model này để phân tích.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF53635C)
                                )
                            } else {
                                Text(
                                    "GPT 5.6 chưa sẵn sàng. Hãy kiểm tra kết nối và quyền tài khoản.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF53635C)
                                )
                            }
                            if (ui.canLoadModels) {
                                OutlinedButton(
                                    onClick = state::refreshModels,
                                    enabled = !ui.isBusy && !ui.isLoadingModels,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Kiểm tra lại GPT 5.6")
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = state::signOut,
                        enabled = !ui.isBusy && !ui.isInitializing && !ui.isLoadingModels,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Đăng xuất")
                    }
                }

                ListingRulesCard(rulesState, onChooseJson = { rulesPicker.launch(arrayOf("application/json", "text/plain")) })
                TelegramSettingsCard(telegramSettings)

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Chẩn đoán đọc ảnh", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Bạn chủ động chọn một ảnh PNG, JPEG hoặc WebP. Ứng dụng lưu nguyên bản trong dữ liệu riêng, rồi chỉ gửi ảnh khi bạn bấm phân tích. Đây là bước kiểm tra thủ công, không tự quét và không tạo cảnh báo.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF53635C),
                        )
                        OutlinedButton(
                            onClick = { imagePicker.launch(arrayOf("image/png", "image/jpeg", "image/webp")) },
                            enabled = !ui.isBusy && !ui.isInitializing && !ui.isLoadingModels,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (ui.isImportingImage) "Đang nhập ảnh…" else "Chọn ảnh từ thiết bị") }
                        ui.importedScreenshot?.let { image ->
                            StatusRow("Định dạng", image.mimeType)
                            StatusRow("Kích thước", "${image.width} × ${image.height} · ${image.sizeBytes / 1024} KiB")
                            StatusRow("Thời điểm nhập", image.importedAtUtc)
                            Text("Không xác định thời điểm chụp gốc.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53635C))
                        }
                        if (ui.imageNotice != null) {
                            Text(ui.imageNotice.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF40564C))
                        }
                        if (ui.importedScreenshot != null) {
                            Button(
                                onClick = state::analyzeImportedImage,
                                enabled = !ui.isBusy && !ui.isInitializing && !ui.isLoadingModels && ui.canLoadModels && ui.fixedModel != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (ui.isAnalyzingImage) "Đang phân tích ảnh…" else "Phân tích bằng GPT 5.6")
                            }
                            if (ui.fixedModel == null) {
                                Text("Cần đăng nhập và xác nhận GPT 5.6 khả dụng trước khi phân tích.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53635C))
                            }
                        }
                        ui.analysisResult?.let { result ->
                            Text("Kết quả đọc từ ảnh", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            StatusRow("Model", "GPT 5.6")
                            if (result.extraction.rows.isEmpty()) {
                                Text("Không đọc được dòng thông tin nào từ ảnh này.", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                result.extraction.rows.forEachIndexed { index, row ->
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("Dòng ${index + 1}", fontWeight = FontWeight.SemiBold)
                                            ObservedField("Vũ khí", row.weaponName?.rawText, row.weaponName?.interpretationHint)
                                            ObservedField("Biến thể", row.skinVariant?.rawText, row.skinVariant?.interpretationHint)
                                            ObservedField("Bậc", row.tierLabel?.rawText, row.tierLabel?.interpretationHint)
                                            ObservedField("Giá", row.priceText?.rawText, row.priceText?.interpretationHint)
                                        }
                                    }
                                }
                                Text("Đây là nội dung model nhận dạng từ ảnh, chưa được xác minh và không tạo thông báo.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53635C))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Ứng dụng không đọc hội thoại ChatGPT và không điều khiển trò chơi. Ảnh chỉ được gửi sau thao tác phân tích rõ ràng; mọi giá trị trả về cần được kiểm tra thủ công.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF53635C)
                )
            }
        }
    }
}

@Composable
private fun ObservedField(label: String, rawText: String?, hint: String?) {
    if (rawText == null) {
        Text("$label: Không đọc rõ", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53635C))
    } else {
        Text("$label: $rawText", style = MaterialTheme.typography.bodyMedium)
        if (hint != null) Text("Gợi ý diễn giải: $hint", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53635C))
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color(0xFF53635C), modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.Medium, color = Color(0xFF19352D))
    }
}
