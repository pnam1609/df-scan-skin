package com.dfscan.fbotbridge

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var skinFavorites: CheckBox
    private lateinit var accountRows: LinearLayout
    private val ids = mutableListOf<EditText>()
    private val pws = mutableListOf<EditText>()
    private val labels = mutableListOf<EditText>()
    private val names = mutableListOf<EditText>()
    private var renderedAccounts = emptyList<AccountsStore.Account>()
    private val ui = Handler(Looper.getMainLooper())
    private val ticks = object : Runnable {
        override fun run() {
            refreshStatus()
            ui.postDelayed(this, 2000)
        }
    }

    /** Save the configured rows, preserving stable labels, names and per-account switches. */
    private fun saveAccountsFromUi(ctx: android.content.Context, enabledChange: Pair<Int, Boolean>? = null): Boolean {
        val out = renderedAccounts.mapIndexed { i, old ->
            old.copy(
                label = labels[i].text.toString().trim().ifBlank { old.label },
                garenaId = ids[i].text.toString().trim().ifBlank { old.garenaId },
                password = pws[i].text.toString().trim().ifBlank { old.password },
                enabled = if (enabledChange?.first == i) enabledChange.second else old.enabled,
                name = names[i].text.toString().trim()
            )
        }
        if (out.map { it.label }.distinct().size != out.size) {
            status.text = "Mã account bị trùng. Mỗi account cần một mã riêng."
            return false
        }
        AccountsStore.save(ctx, out)
        renderAccountRows(out)
        ForgeScheduler.scheduleNext(ctx)
        return true
    }

    /** Render exactly the configured array, including names and switches for newly added accounts. */
    private fun renderAccountRows(accounts: List<AccountsStore.Account>) {
        accountRows.removeAllViews()
        ids.clear(); pws.clear(); labels.clear(); names.clear()
        renderedAccounts = accounts
        if (accounts.isEmpty()) {
            accountRows.addView(TextView(this).apply { text = "Chưa có account. Đồng bộ file accounts.json để thêm." })
        }
        for ((i, account) in accounts.withIndex()) {
            accountRows.addView(TextView(this).apply {
                text = "${i + 1}. ${account.displayName}"
                textSize = 17f
                setPadding(0, 20, 0, 10)
            })
            fun field(hintText: String, value: String): EditText = EditText(this).apply {
                hint = hintText; setText(value); textSize = 14f; setSingleLine(true)
                accountRows.addView(this)
            }
            labels.add(field("Mã account", account.label))
            names.add(field("Tên hiển thị", account.name))
            ids.add(field("Garena ID ${i + 1}", account.garenaId))
            pws.add(field("Password ${i + 1}", account.password))
            val on = CheckBox(this).apply {
                text = "Cho phép bot đăng nhập ${account.displayName}"
                isChecked = account.enabled
            }
            accountRows.addView(on)
            on.setOnCheckedChangeListener { _, checked ->
                if (saveAccountsFromUi(this, i to checked)) refreshStatus()
                else on.isChecked = renderedAccounts[i].enabled
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 50, 40, 40)
        }
        setContentView(root)
        root.addView(box)

        fun head(text: String, size: Float, color: Int = Color.BLACK): TextView =
            TextView(this).apply {
                this.text = text; textSize = size; setTextColor(color)
                setPadding(0, 20, 0, 10)
            }

        fun input(hint: String, value: String): EditText =
            EditText(this).apply {
                this.hint = hint; setText(value); textSize = 14f
                setSingleLine(true)
            }

        box.addView(head("FBOT — Auto Đúc Đồ Delta Force", 22f, Color.rgb(0, 90, 180)))

        box.addView(head("Tài khoản Garena (điền id + password):", 15f))
        accountRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(accountRows)
        renderAccountRows(AccountsStore.load(this))

        box.addView(head("Thời gian đúc (phút — chỉ là ước lượng ban đầu, bot đọc timer thật):", 15f))
        val durs = AccountsStore.durations(this)
        val durFields = ArrayList<EditText>(4)
        for (name in listOf("cyber", "workbench", "pharmacy", "armor")) {
            val f = input(name, durs[name]?.toString() ?: "480")
            durFields.add(f)
            box.addView(f)
        }

        box.addView(head("Gom lò: các lò xong trong vòng (phút) sẽ được nhận + đúc trong MỘT lần login:", 15f))
        val groupField = input("phút", (AccountsStore.groupWindowMs(this) / 60_000L).toString())
        box.addView(groupField)

        val save = Button(this).apply { text = "LƯU CẤU HÌNH" }
        box.addView(save)


        box.addView(head("Quyền cần thiết:", 15f))
        val btnA11y = Button(this).apply { text = "1. Bật Accessibility (bắt buộc)" }
        btnA11y.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        box.addView(btnA11y)
        val btnOverlay = Button(this).apply { text = "2. Cho phép hiển thị trên ứng dụng khác" }
        btnOverlay.setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        box.addView(btnOverlay)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val btnAlarm = Button(this).apply { text = "3. Cho phép Báo thức & lời nhắc (exact alarm)" }
            btnAlarm.setOnClickListener {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
            box.addView(btnAlarm)
        }

        val btnStart = Button(this).apply {
            text = "▶ CHẠY NGAY (1 lượt tất cả account)"
            setBackgroundColor(Color.rgb(0, 130, 60)); setTextColor(Color.WHITE)
        }
        box.addView(btnStart)
        val btnAuto = Button(this).apply {
            text = "⏰ BẬT TỰ ĐỘNG (đánh thức khi đúc xong)"
            setBackgroundColor(Color.rgb(180, 90, 0)); setTextColor(Color.WHITE)
        }
        box.addView(btnAuto)
        val btnStop = Button(this).apply {
            text = "■ DỪNG"
            setBackgroundColor(Color.rgb(160, 30, 30)); setTextColor(Color.WHITE)
        }
        box.addView(btnStop)

        val btnSell = Button(this).apply {
            val on = getSharedPreferences("fbot_accounts", MODE_PRIVATE).getBoolean("auto_sell", false)
            text = if (on) "AUTO BÁN GIÁP: BẬT" else "AUTO BÁN GIÁP: TẮT (dry-run)"
            setBackgroundColor(if (on) Color.rgb(0, 120, 60) else Color.rgb(90, 90, 90))
            setTextColor(Color.WHITE)
            setOnClickListener {
                val cur = getSharedPreferences("fbot_accounts", MODE_PRIVATE).getBoolean("auto_sell", false)
                val next = !cur
                getSharedPreferences("fbot_accounts", MODE_PRIVATE).edit().putBoolean("auto_sell", next).apply()
                text = if (next) "AUTO BÁN GIÁP: BẬT" else "AUTO BÁN GIÁP: TẮT (dry-run)"
                setBackgroundColor(if (next) Color.rgb(0, 120, 60) else Color.rgb(90, 90, 90))
                status.text = if (next) "Bật auto bán giáp: sau khi nhận giáp sẽ bấm LIST thật"
                else "Tắt auto bán giáp: chỉ dry-run (không list)"
            }
        }
        box.addView(btnSell)

        skinFavorites = CheckBox(this).apply {
            text = "Tự thêm skin vào yêu thích"
            isChecked = getSharedPreferences("fbot_accounts", MODE_PRIVATE).getBoolean("skin_add_favorites", false)
            setOnCheckedChangeListener { _, checked ->
                getSharedPreferences("fbot_accounts", MODE_PRIVATE).edit().putBoolean("skin_add_favorites", checked).apply()
            }
        }
        box.addView(skinFavorites)

        status = TextView(this).apply {
            textSize = 15f; setTextColor(Color.rgb(0, 100, 0)); setPadding(0, 20, 0, 8)
        }
        box.addView(status)

        val btnReport = Button(this).apply { text = "📊 XEM BÁO CÁO SKIN HÔM NAY (<8k)" }
        box.addView(btnReport)
        val btnSendReport = Button(this).apply { text = "📤 GỬI BÁO CÁO QUA TELEGRAM" }
        box.addView(btnSendReport)
        val reportView = TextView(this).apply {
            textSize = 12f; setTextColor(Color.DKGRAY); setPadding(0, 8, 0, 40)
        }
        box.addView(reportView)
        btnReport.setOnClickListener { reportView.text = SkinData.buildReport(this) }
        btnSendReport.setOnClickListener {
            reportView.text = "Đang gửi..."
            Thread { val t = SkinData.sendReport(this); runOnUiThread { reportView.text = t } }.start()
        }
        // the 21:00 report must be armed even if the app was only just opened
        try { ReportScheduler.scheduleNext(this) } catch (e: Exception) {}

        save.setOnClickListener {
            if (!saveAccountsFromUi(this)) return@setOnClickListener
            val names = listOf("cyber", "workbench", "pharmacy", "armor")
            val prefs = getSharedPreferences("fbot_accounts", MODE_PRIVATE).edit()
            for (i in names.indices) {
                prefs.putLong("dur_${names[i]}", durFields[i].text.toString().toLongOrNull() ?: 480L)
            }
            prefs.apply()
            AccountsStore.setGroupWindowMin(this, groupField.text.toString().toLongOrNull() ?: 15L)
            refreshStatus()
            status.text = "Đã lưu cấu hình\n" + status.text
        }

        btnStart.setOnClickListener {
            if (!saveAccountsFromUi(this)) return@setOnClickListener
            val svc = BridgeService.instance
            if (svc == null) {
                status.text = "Bật Accessibility trước (nút 1)!"
                return@setOnClickListener
            }
            if (svc.engine?.running == true) {
                status.text = "Bot đang chạy rồi — bấm DỪNG trước"
                return@setOnClickListener
            }
            // bring the game up then run
            try {
                startActivity(Intent().setClassName("com.garena.game.df", "com.epicgames.ue4.GameActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
            val engine = FlowEngine(svc)
            svc.engine = engine // so fstatus/log/stop see THIS run
            Thread {
                val res = engine.runAllAccounts(this)
                runOnUiThread { status.text = "Kết quả: $res" }
            }.start()
            status.text = "Đang chạy..."
        }

        btnAuto.setOnClickListener {
            ForgeScheduler.enable(this)
            refreshStatus()
            status.text = "Đã đặt báo thức — app sẽ tự mở game khi đúc xong\n" + status.text
        }

        btnStop.setOnClickListener {
            // stop the RUNNING engine, not a fresh empty one (the old code set the
            // flag on a throw-away instance, so DỪNG never actually stopped anything)
            ForgeScheduler.cancel(this)
            BridgeService.instance?.engine?.stopRequested = true
            status.text = "Đã dừng — báo thức cũng đã huỷ"
        }

        refreshStatus()
    }

    private fun refreshStatus() {
        skinFavorites.isChecked = getSharedPreferences("fbot_accounts", MODE_PRIVATE).getBoolean("skin_add_favorites", false)
        val svc = BridgeService.instance
        val accounts = AccountsStore.load(this)
        if (accounts != renderedAccounts) renderAccountRows(accounts)
        val fin = AccountsStore.finishTimes(this)
        val fmt = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US)
        val sb = StringBuilder()
        val now = System.currentTimeMillis()
        sb.append("Service: ${if (svc != null) "RUNNING" else "OFF"}")
        val eng = svc?.engine
        sb.append("  |  Bot: ${if (eng?.running == true) "ĐANG CHẠY" else "chờ"}\n")
        sb.append(SkinAlertDelivery.statusSummary(this)).append("\n")
        sb.append("Gom lò: ${AccountsStore.groupWindowMs(this) / 60_000L} phút\n")
        val (wakeAt, reason) = AccountsStore.wakeInfo(this)
        if (wakeAt > 0) {
            val why = when (reason) {
                "cluster" -> "nhóm lò"
                "cap" -> "quét lại toàn bộ (4h)"
                "retry" -> "thử lại"
                "reconcile" -> "kiểm tra tài khoản mới"
                else -> reason
            }
            sb.append("Báo thức: ${fmt.format(java.util.Date(wakeAt))} ($why)\n")
        }
        val skinEnabled = AccountsStore.skinEnabled(this)
        val skinAccount = AccountsStore.skinAccount(this)
        val skinAccountReady = skinEnabled && accounts.any {
            it.label == skinAccount && it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
        }
        if (!skinEnabled) {
            sb.append("Scan skin kế tiếp: đang tắt\n")
        } else if (!AccountsStore.automationEnabled(this)) {
            sb.append("Scan skin kế tiếp: tự động đang tắt\n")
        } else if (!skinAccountReady) {
            sb.append("Scan skin kế tiếp: chưa có tài khoản hợp lệ\n")
        } else if (wakeAt <= 0L) {
            sb.append("Scan skin kế tiếp: chưa đặt báo thức\n")
        } else {
            val lastSkinScan = AccountsStore.lastSkinScanAt(this)
            val nextSkinAt = if (lastSkinScan > 0L) lastSkinScan + ForgeScheduler.SKIN_SCAN_INTERVAL_MS else wakeAt
            if (nextSkinAt > now) {
                val remainingMinutes = (nextSkinAt - now + 59_999L) / 60_000L
                sb.append("Scan skin kế tiếp: ${fmt.format(java.util.Date(nextSkinAt))} (còn $remainingMinutes phút)\n")
            } else if (eng?.running == true) {
                sb.append("Scan skin kế tiếp: đã đến giờ, bot đang xử lý\n")
            } else if (wakeAt > now) {
                sb.append("Scan skin kế tiếp: đã đến giờ, chờ báo thức ${fmt.format(java.util.Date(wakeAt))}\n")
            } else {
                sb.append("Scan skin kế tiếp: đã đến giờ, chờ kích hoạt\n")
            }
        }
        for ((index, account) in accounts.withIndex()) {
            sb.append("\n${index + 1}. ${account.displayName}\n")
            for ((facility, title) in listOf("cyber" to "Cyber", "workbench" to "Workbench",
                "pharmacy" to "Pharmacy", "armor" to "Giáp")) {
                val finishAt = fin["${account.label}|$facility"]
                if (finishAt == null) {
                    sb.append("- $title: chưa có timer\n")
                } else {
                    val state = if (finishAt <= now) "ĐÃ XONG" else "chờ"
                    sb.append("- $title: ${fmt.format(java.util.Date(finishAt))} ($state)\n")
                }
            }
        }
        status.text = sb.toString()
    }

    override fun onResume() {
        super.onResume()
        TelegramOutboxWorker.kick(applicationContext)
        ui.removeCallbacks(ticks)
        ui.post(ticks)
    }

    override fun onPause() {
        ui.removeCallbacks(ticks)
        super.onPause()
    }
}
