package com.dfscan.fbotbridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import android.util.Log
import java.net.SocketTimeoutException

/**
 * AccessibilityService that exposes gesture/text input over a loopback TCP server.
 * The PC connects via `adb reverse tcp:6200 tcp:6200` and sends JSON lines:
 *   {"id":1,"cmd":"ping"}
 *   {"id":2,"cmd":"tap","x":100,"y":200}
 *   {"id":3,"cmd":"swipe","x1":1,"y1":2,"x2":3,"y2":4,"ms":400}
 *   {"id":4,"cmd":"back"} / {"cmd":"home"}
 *   {"id":5,"cmd":"text","text":"abc"}      (sets text on the focused editable node)
 *   {"id":6,"cmd":"tree"}                   (dumps visible node tree as JSON)
 *   {"id":7,"cmd":"click_text","text":"...","index":0}  (tap the Nth visible node containing text)
 * Response: {"id":..,"ok":true/false,"..."}
 */
class BridgeService : AccessibilityService() {

    private var serverThread: Thread? = null
    private var cloudThread: Thread? = null
    @Volatile
    var engine: FlowEngine? = null
    private var overlayView: android.view.View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Notifier.clearServiceOff(applicationContext)
        getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
            .edit().remove("service_off_tg_at").apply()
        CraftEventLog.record(applicationContext, "bridge_service_connected", null, null)
        startServer()
        startCloudLoop()
        TelegramOutboxWorker.kick(applicationContext)
        if (AccountsStore.automationEnabled(applicationContext)) {
            val (wakeAt, wakeReason) = AccountsStore.wakeInfo(applicationContext)
            if (wakeAt <= System.currentTimeMillis() || wakeReason == "retry") {
                ForgeScheduler.scheduleNext(applicationContext)
            }
        }
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /**
     * Keep a small accessibility overlay available during on-device navigation.
     * MIUI also requires its per-app background activity start permission when
     * the service launches the game from HOME.
     * addView() must run on a Looper thread — post it to the main handler.
     */
    fun ensureOverlayWindow() {
        if (overlayView != null) return
        val latch = java.util.concurrent.CountDownLatch(1)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                val v = android.view.View(this)
                val lp = android.view.WindowManager.LayoutParams(
                    1, 1,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    android.graphics.PixelFormat.TRANSLUCENT
                )
                (getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager)
                    .addView(v, lp)
                overlayView = v
            } catch (e: Exception) {
                android.util.Log.e("FBOT", "overlay window fail", e)
            } finally {
                latch.countDown()
            }
        }
        latch.await(4, java.util.concurrent.TimeUnit.SECONDS)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        serverThread?.interrupt()
        cloudThread?.interrupt()
        // a stale instance would make ping say OK and WakeReceiver "find" a dead
        // service — clear it so the scheduler can fall back to its retry path
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun startCloudLoop() {
        if (cloudThread?.isAlive == true) return
        cloudThread = Thread {
            try {
                Thread.sleep(3000L)
                while (!Thread.currentThread().isInterrupted) {
                    if (AccountsStore.cloudConfigured(applicationContext)) {
                        try {
                            CloudSync.syncNow(applicationContext, localOverride = false)
                        } catch (e: Exception) {
                            Log.w("FBOT", "cloud heartbeat error: ${e.message}")
                        }
                    }
                    Thread.sleep(60_000L)
                }
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true; start() }
    }

    private fun startServer() {
        if (serverThread?.isAlive == true) return
        serverThread = Thread {
            try {
                // 62083 can fall inside a Windows reserved (excluded) TCP range and
                // then adb forward fails with 10013 — allow overriding via prefs.
                val port = getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
                    .getInt("bridge_port", 61083)
                ServerSocket(port, 8, java.net.InetAddress.getLoopbackAddress()).use { server ->
                    server.soTimeout = 1000
                    while (!Thread.currentThread().isInterrupted) {
                        val sock: Socket = try {
                            server.accept()
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        handleClient(sock)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("FBOT", "server died", e)
            }
        }.apply { isDaemon = true; start() }
    }

    private fun handleClient(sock: Socket) {
        try {
            sock.use { s ->
                s.soTimeout = 90000
                val reader = s.getInputStream().bufferedReader()
                val writer = s.getOutputStream().bufferedWriter()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val resp = try {
                        handle(JSONObject(line))
                    } catch (e: Exception) {
                        JSONObject().put("ok", false).put("error", e.message ?: e.toString())
                    }
                    writer.write(resp.toString())
                    writer.write("\n")
                    writer.flush()
                }
            }
        } catch (e: Exception) {
            Log.e("FBOT", "client error", e)
        }
    }

    private fun handle(req: JSONObject): JSONObject {
        val out = JSONObject()
        val id = req.optInt("id", 0)
        out.put("id", id)
        when (req.optString("cmd")) {
            "ping" -> {
                out.put("ok", true)
                out.put("service", BridgeService.instance != null)
                out.put("pkg", rootInActiveWindow?.packageName?.toString() ?: "")
                out.put("display", DisplayScaler.describe(applicationContext))
            }
            "tap" -> {
                val ok = tap(req.getInt("x"), req.getInt("y"))
                out.put("ok", ok)
            }
            "swipe" -> {
                val ok = swipe(
                    req.getInt("x1"), req.getInt("y1"),
                    req.getInt("x2"), req.getInt("y2"),
                    req.optInt("ms", 400)
                )
                out.put("ok", ok)
            }
            "back" -> {
                out.put("ok", performGlobalAction(GLOBAL_ACTION_BACK))
            }
            "home" -> {
                out.put("ok", performGlobalAction(GLOBAL_ACTION_HOME))
            }
            "text" -> {
                val r = setTextOnFocused(req.optString("text"))
                out.put("ok", r.first)
                out.put("detail", r.second)
            }
            "click_text" -> {
                val r = clickNodeWithText(req.optString("text"), req.optInt("index", 0))
                out.put("ok", r.first)
                out.put("detail", r.second)
            }
            "tree" -> {
                out.put("ok", true)
                out.put("nodes", dumpTree(req.optInt("limit", 400)))
            }
            "skin_list_check" -> {
                // Replay two saved frames through the actual Android bitmap and list matcher.
                val directory = java.io.File(getExternalFilesDir(null), "vision_check")
                val before = android.graphics.BitmapFactory.decodeFile(java.io.File(directory, "before.png").absolutePath)
                val after = android.graphics.BitmapFactory.decodeFile(java.io.File(directory, "after.png").absolutePath)
                try {
                    if (before == null || after == null) {
                        out.put("ok", false).put("error", "vision_check/before.png or after.png missing")
                    } else {
                        val beforeRows = SkinListVision.rows(before)
                        val afterRows = SkinListVision.rows(after)
                        fun rowsJson(rows: List<SkinListVision.Row>): org.json.JSONArray {
                            val result = org.json.JSONArray()
                            for (row in rows) result.put(org.json.JSONObject().put("y", row.y)
                                .put("focused", row.focused).put("clipped", row.clipped).put("tapY", row.tapY))
                            return result
                        }
                        val comparisons = org.json.JSONArray()
                        for (row in beforeRows) {
                            val scores = org.json.JSONArray()
                            for (candidate in afterRows) scores.put(org.json.JSONObject().put("y", candidate.y)
                                .put("similarity", SkinListVision.similarity(row.signature, candidate.signature))
                                .put("focusSimilarity", SkinListVision.focusSimilarity(row, candidate)))
                            comparisons.put(org.json.JSONObject().put("beforeY", row.y).put("scores", scores))
                        }
                        out.put("ok", true).put("before", rowsJson(beforeRows)).put("after", rowsJson(afterRows))
                            .put("sameWindow", SkinListVision.sameWindow(beforeRows, afterRows))
                            .put("sameWindowWithAnchors", SkinListVision.sameWindowWithAnchors(beforeRows, afterRows))
                            .put("overlapShift", SkinListVision.overlapShift(beforeRows, afterRows) ?: org.json.JSONObject.NULL)
                            .put("comparisons", comparisons)
                    }
                } finally { before?.recycle(); after?.recycle() }
            }
            "set_accounts" -> {
                val arr = req.optJSONArray("accounts")
                if (arr != null) {
                    val existingByLabel = AccountsStore.load(applicationContext).associateBy { it.label }
                    val accs = (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        val lbl = o.optString("label", "acc${i + 1}")
                        val prev = existingByLabel[lbl]
                        AccountsStore.Account(
                            lbl,
                            o.optString("garena_id", o.optString("id", "")),
                            o.optString("password", ""),
                            o.optBoolean("enabled", true),
                            o.optString("name", ""),
                            if (o.has("web_sync_enabled")) o.optBoolean("web_sync_enabled", false) else (prev?.webSyncEnabled ?: false),
                            if (o.has("web_username")) o.optString("web_username", "") else (prev?.webUsername ?: ""),
                            if (o.has("web_role")) o.optString("web_role", "member") else (prev?.webRole ?: "member")
                        )
                    }
                    AccountsStore.save(applicationContext, accs)
                    for (a in accs) {
                        if (a.enabled) AccountsStore.clearAccountPause(applicationContext, a.label)
                    }
                    ForgeScheduler.scheduleNext(applicationContext)
                    val enabledLabels = accs.filter {
                        it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
                    }.map { it.label }.toSet()
                    val activeEng = engine
                    val activeAcc = activeEng?.activeAccount()
                    val stoppedRun = activeEng?.running == true &&
                        (enabledLabels.isEmpty() || (activeAcc != null && activeAcc !in enabledLabels))
                    if (stoppedRun) {
                        activeEng?.stopRequested = true
                        android.util.Log.i("FBOT", "set_accounts: stopped active run (active=$activeAcc, enabled=$enabledLabels)")
                    }
                    CloudSync.syncAsync(applicationContext, localOverride = true)
                    out.put("ok", true).put("stoppedActiveRun", stoppedRun)
                        .put("detail", "${accs.size} accounts saved")
                } else { out.put("ok", false); out.put("error", "no accounts") }
            }
            "run_all" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "already running")
                } else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    val ctx = applicationContext
                    // manual run inspects every furnace; the scheduler sends force=false
                    val force = req.optBoolean("force", true)
                    Thread {
                        try {
                            val res = eng.runAllAccounts(ctx, force)
                            android.util.Log.i("FBOT", "runAll result: $res")
                        } catch (t: Throwable) {
                            android.util.Log.e("FBOT", "runAll CRASHED", t)
                        }
                    }.start()
                    out.put("ok", true); out.put("detail", "multi-account loop started (force=$force)")
                }
            }
            "tg_set" -> {
                val thread = req.optLong("message_thread_id", req.optLong("thread", 0L))
                Telegram.setCredentials(applicationContext,
                    req.optString("token", ""), req.optString("chat", ""), thread)
                out.put("ok", true)
                out.put("configured", Telegram.configured(applicationContext))
                out.put("chat_masked", Telegram.maskedChat(applicationContext))
                out.put("message_thread_id", Telegram.threadId(applicationContext))
                out.put("detail", "telegram configured=" + Telegram.configured(applicationContext))
            }
            "tg_status" -> {
                out.put("ok", true)
                out.put("configured", Telegram.configured(applicationContext))
                out.put("chat_masked", Telegram.maskedChat(applicationContext))
                out.put("message_thread_id", Telegram.threadId(applicationContext))
            }
            "cloud_set" -> {
                val url = req.optString("url", req.optString("cloud_url", AccountsStore.cloudUrl(applicationContext))).trim()
                val token = req.optString("token", req.optString("device_token", "")).trim()
                    .ifBlank { AccountsStore.cloudDeviceToken(applicationContext) }
                val enabled = if (req.has("enabled")) req.optBoolean("enabled", true) else true
                AccountsStore.setCloudConfig(applicationContext, url, token, enabled)
                var syncDetail = "saved"
                var syncOk = true
                if (req.optBoolean("sync", false) && AccountsStore.cloudConfigured(applicationContext)) {
                    val res = CloudSync.syncNow(applicationContext, localOverride = req.optBoolean("local_override", false))
                    syncOk = res.ok
                    syncDetail = res.detail
                }
                out.put("ok", syncOk)
                out.put("configured", AccountsStore.cloudConfigured(applicationContext))
                out.put("enabled", AccountsStore.cloudEnabled(applicationContext))
                out.put("url", AccountsStore.cloudUrl(applicationContext))
                out.put("token_masked", AccountsStore.maskedCloudToken(applicationContext))
                out.put("detail", syncDetail)
            }
            "cloud_status" -> {
                out.put("ok", true)
                out.put("configured", AccountsStore.cloudConfigured(applicationContext))
                out.put("enabled", AccountsStore.cloudEnabled(applicationContext))
                out.put("url", AccountsStore.cloudUrl(applicationContext))
                out.put("token_masked", AccountsStore.maskedCloudToken(applicationContext))
                out.put("applied_version", AccountsStore.cloudAppliedVersion(applicationContext))
                out.put("last_sync_at", AccountsStore.cloudLastSyncAt(applicationContext))
                out.put("last_error", AccountsStore.cloudLastError(applicationContext))
            }
            "cloud_sync" -> {
                val res = CloudSync.syncNow(applicationContext, localOverride = req.optBoolean("local_override", false))
                out.put("ok", res.ok)
                out.put("desired_version", res.desiredVersion)
                out.put("applied_remote", res.appliedRemote)
                out.put("commands_handled", res.commandsHandled)
                out.put("detail", res.detail)
            }
            "tg_delivery_status" -> {
                val items = JSONArray()
                for ((key, record) in SkinAlertState.snapshot(applicationContext)) {
                    items.put(JSONObject().put("key", key).put("status", record.optString("status"))
                        .put("messageId", record.optLong("messageId", 0)).put("reason", record.optString("reason"))
                        .put("textAttempts", record.optInt("textAttempts")).put("photoAttempts", record.optInt("photoAttempts"))
                        .put("nextAttemptAt", record.optLong("nextAttemptAt")).put("capturedAt", record.optLong("capturedAt")))
                }
                out.put("ok", true).put("summary", SkinAlertDelivery.statusSummary(applicationContext)).put("items", items)
            }
            "tg_retry_pending" -> {
                TelegramOutboxWorker.kick(applicationContext)
                out.put("ok", true).put("detail", "pending delivery worker started")
            }
            "tg_test" -> {
                val stamp = java.text.SimpleDateFormat("HH:mm:ss dd/MM", java.util.Locale.US)
                    .format(java.util.Date())
                val ok = Telegram.sendMessage(applicationContext, "DFScanSkin: test luc $stamp")
                out.put("ok", ok)
                out.put("detail", if (ok) "da gui" else "gui that bai (kiem tra token/chat)")
            }
            "skin_scan", "verify_skins" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "dang chay (forge/skin)")
                }
                else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    val ctx = applicationContext
                    Thread {
                        try {
                            android.util.Log.i("FBOT", "skin scan: " + eng.skinScanManual(reviewOnly = req.optBoolean("review", false), verifyOnly = req.optString("cmd") == "verify_skins" || req.optBoolean("verify_only", false), verifySkips = req.optBoolean("verify_skips", false)))
                        } catch (t: Throwable) {
                            android.util.Log.e("FBOT", "skin scan crashed", t)
                        }
                    }.start()
                    out.put("ok", true); out.put("detail", "skin scan started")
                }
            }
            "skin_on" -> {
                AccountsStore.setSkinEnabled(applicationContext, true)
                ForgeScheduler.scheduleNext(applicationContext)
                ReportScheduler.scheduleNext(applicationContext)
                CloudSync.syncAsync(applicationContext, localOverride = true)
                out.put("ok", true); out.put("detail", "skin scan ON")
            }
            "skin_off" -> {
                AccountsStore.setSkinEnabled(applicationContext, false)
                ReportScheduler.cancel(applicationContext)
                ForgeScheduler.scheduleNext(applicationContext)
                CloudSync.syncAsync(applicationContext, localOverride = true)
                out.put("ok", true); out.put("detail", "skin scan OFF")
            }
            "skin_account" -> {
                val label = req.optString("label", "")
                if (label.isNotBlank() && AccountsStore.load(applicationContext).none {
                    it.label == label && it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
                }) {
                    out.put("ok", false).put("error", "account khong bat hoac thieu thong tin dang nhap")
                } else {
                    if (label.isNotBlank()) {
                        AccountsStore.setSkinAccount(applicationContext, label)
                        ForgeScheduler.scheduleNext(applicationContext)
                        CloudSync.syncAsync(applicationContext, localOverride = true)
                    }
                    out.put("ok", true).put("account", AccountsStore.skinAccount(applicationContext))
                }
            }
            "skin_favorites" -> {
                val prefs = getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
                if (req.has("value")) {
                    val enabled = req.optString("value", "off").equals("on", true) || req.optBoolean("value", false)
                    prefs.edit().putBoolean("skin_add_favorites", enabled).apply()
                    CloudSync.syncAsync(applicationContext, localOverride = true)
                }
                val enabled = prefs.getBoolean("skin_add_favorites", false)
                out.put("ok", true); out.put("enabled", enabled)
                out.put("detail", "skin_add_favorites=$enabled")
            }
            "skin_seen_clear" -> {
                getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
                    .edit().remove("skin_seen").commit()
                SkinAlertState.clearConfirmed(applicationContext)
                out.put("ok", true); out.put("detail", "da xoa lich su da gui; giu cac lan gui chua ro ket qua")
            }
            "skin_limits" -> {
                out.put("ok", true)
                out.put("detail", SkinLimits.describe(applicationContext))
                val code = req.optString("code", "")
                if (code.isNotBlank()) {
                    val limits = SkinLimits.forSkin(applicationContext, code)
                    out.put("code", code)
                    out.put("alert", JSONObject(limits.alert))
                    out.put("report", limits.report)
                    if (req.has("grade")) {
                        val grade = req.optString("grade", "").trim().uppercase(java.util.Locale.ROOT)
                        val alert = limits.alertFor(grade)
                        if (alert == null) {
                            out.put("ok", false); out.put("error", "grade phai la S/A/B/C")
                        } else {
                            out.put("grade", grade); out.put("alertLimit", alert)
                        }
                    }
                }
            }
            "skin_price_check" -> {
                val runId = req.optString("run_id", "")
                if (runId.isBlank() || !runId.all { it.isDigit() }) {
                    out.put("ok", false); out.put("error", "run_id khong hop le")
                } else {
                    val folder = java.io.File(getExternalFilesDir(null), "skin_scan/$runId")
                    val results = org.json.JSONArray()
                    for (file in (folder.listFiles() ?: emptyArray()).filter { (it.name.startsWith("filtered_") || it.name.startsWith("listing_") || it.name == "failure.png") && it.extension == "png" }) {
                        val bitmap = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: continue
                        val prices = org.json.JSONArray()
                        val grades = org.json.JSONArray()
                        for ((column, right) in intArrayOf(951, 1654).withIndex()) for (bottom in intArrayOf(453, 716, 980)) {
                            prices.put(MarketPriceOCR.read(applicationContext, bitmap, right - 150, bottom - 64, right - 4, bottom - 14) ?: JSONObject.NULL)
                            val left = if (column == 0) 263 else 967
                            val box = SkinGrade.gradeBox(left, right, bottom)
                            val crop = android.graphics.Bitmap.createBitmap(bitmap, box[0], box[1], box[2] - box[0], box[3] - box[1])
                            grades.put(MarketGradeOCR.read(applicationContext, crop))
                            crop.recycle()
                        }
                        val strip = SkinIdentity.cropStrip(bitmap)
                        val code = try { if (strip != null) SkinIdentity.identifyCode(applicationContext, strip) else "?" }
                            finally { strip?.recycle() }
                        val limits = SkinLimits.forSkin(applicationContext, code)
                        val decisions = org.json.JSONArray()
                        for (index in 0 until prices.length()) {
                            val price = if (prices.isNull(index)) null else prices.getInt(index)
                            val grade = grades.optString(index, "?")
                            decisions.put(JSONObject().put("price", price ?: JSONObject.NULL).put("grade", grade)
                                .put("alertLimit", limits.alertFor(grade) ?: JSONObject.NULL)
                                .put("alertEligible", price != null && limits.isAlertEligible(price, grade))
                                .put("reportEligible", price != null && price < limits.report))
                        }
                        results.put(JSONObject().put("file", file.name).put("prices", prices).put("grades", grades)
                            .put("code", code).put("decisions", decisions)
                            .put("alertLimits", JSONObject(limits.alert)).put("reportLimit", limits.report).put("readLimit", limits.readLimit)
                            .put("remainingSeconds", MarketAvailabilityOCR.readRemainingSeconds(applicationContext, bitmap) ?: JSONObject.NULL)
                            .put("availableNow", MarketAvailabilityOCR.isAvailableNow(bitmap))
                            .put("pricingAlert", ForgeVision.find(applicationContext, bitmap, "pricing_alert_title", 0.82) != null))
                        bitmap.recycle()
                    }
                    out.put("ok", true); out.put("results", results)
                }
            }
            "skin_limit_set" -> {
                val name = req.optString("name", "")
                val alert = req.optInt("alert", 0)
                val report = req.optInt("report", 0)
                val grade = if (req.has("grade")) req.optString("grade", "").trim().uppercase(java.util.Locale.ROOT) else null
                if (name.isBlank() || alert <= 0 || report <= 0) {
                    out.put("ok", false); out.put("error", "can name + alert + report")
                } else if (grade != null && grade !in listOf("S", "A", "B", "C")) {
                    out.put("ok", false); out.put("error", "grade phai la S/A/B/C")
                } else {
                    SkinLimits.setByName(applicationContext, name, alert, report, grade)
                    out.put("ok", true); out.put("detail", "$name alert[${grade ?: "S/A/B/C"}]=$alert report=$report")
                }
            }
            "skin_report", "report_send" -> {
                val day = req.optString("day", "")
                val now = System.currentTimeMillis()
                val dayMs = if (day.isBlank()) now else {
                    require(Regex("\\d{2}/\\d{2}/\\d{4}").matches(day)) { "day phai theo dd/MM/yyyy" }
                    val fmt = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.US)
                    fmt.isLenient = false
                    fmt.parse(day)?.time ?: throw IllegalArgumentException("day khong hop le")
                }
                val cutoffMs = if (req.has("cutoff_at")) req.getLong("cutoff_at") else now
                require(cutoffMs > 0L) { "cutoff_at phai la epoch milliseconds duong" }
                val text = if (req.optString("cmd") == "report_send") {
                    SkinData.sendReport(applicationContext, dayMs, cutoffMs)
                } else SkinData.buildReport(applicationContext, dayMs, cutoffMs)
                out.put("ok", !text.startsWith("gui that bai")); out.put("detail", text)
                out.put("cutoffAt", cutoffMs)
            }
            "report_schedule" -> {
                ReportScheduler.scheduleNext(applicationContext)
                val at = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US)
                    .format(java.util.Date(ReportScheduler.nextReportAt()))
                out.put("ok", true); out.put("detail", "hen bao cao luc $at")
            }
            "skin_tpl_dump" -> {
                var n = 0
                val sorted = SkinIdentity.templates(applicationContext).entries
                    .sortedBy { it.key.toIntOrNull() ?: 999 }
                for ((key, f) in sorted) {
                    val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath) ?: continue
                    val bos = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 92, bos)
                    val name = SkinData.names(applicationContext)[key] ?: "(chua dat ten)"
                    val ok = Telegram.sendPhoto(applicationContext, bos.toByteArray(),
                        "#$key — $name\n/skin_name $key <ten skin>")
                    if (ok) n++
                }
                out.put("ok", true); out.put("detail", "da gui $n template ten skin")
            }
            "accounts_json" -> {
                val raw = req.optString("value", "")
                if (raw.isBlank()) { out.put("ok", false); out.put("error", "can value=<json>") }
                else {
                    try {
                        val arr = org.json.JSONArray(raw)
                        val list = (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            AccountsStore.Account(
                                o.optString("label", "acc${i + 1}"),
                                o.optString("id", o.optString("garena_id", "")),
                                o.optString("password", ""),
                                o.optBoolean("enabled", true),
                                o.optString("name", "")
                            )
                        }
                        AccountsStore.save(applicationContext, list)
                        ForgeScheduler.scheduleNext(applicationContext)
                        out.put("ok", true); out.put("detail", "da luu ${'$'}{list.size} account")
                    } catch (e: Exception) {
                        out.put("ok", false); out.put("error", e.message ?: "json loi")
                    }
                }
            }
            "accounts_get" -> {
                val list = AccountsStore.load(applicationContext)
                val arr = org.json.JSONArray()
                for (a in list) {
                    arr.put(org.json.JSONObject().put("label", a.label).put("id", a.garenaId)
                        .put("enabled", a.enabled).put("name", a.name))
                }
                out.put("ok", true); out.put("detail", arr.toString())
            }
            "skin_names_reset" -> {
                getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
                    .edit().remove("skin_names").commit()
                out.put("ok", true); out.put("detail", "da xoa bang ten skin")
            }
            "skin_name" -> {
                val key = req.optString("key", "")
                val name = req.optString("name", "")
                if (key.isBlank() || name.isBlank()) {
                    out.put("ok", false); out.put("error", "can key + name")
                } else {
                    SkinData.setName(applicationContext, key, name)
                    out.put("ok", true); out.put("detail", "#$key = $name")
                }
            }
            "bench_cell" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    Thread {
                        try {
                            val r = eng.benchCell(req.optInt("n", 100))
                            android.util.Log.i("FBOT", "bench: " + r)
                        } catch (t: Throwable) { android.util.Log.e("FBOT", "bench crashed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "bench started")
                }
            }
            "harvest_strips" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "dang chay")
                } else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    Thread {
                        try { android.util.Log.i("FBOT", "harvest: " + eng.harvestStrips()) }
                        catch (t: Throwable) { android.util.Log.e("FBOT", "harvest crashed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "harvest started")
                }
            }
            "filter_probe" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    Thread {
                        try { android.util.Log.i("FBOT", "probe: " + eng.filterProbe()) }
                        catch (t: Throwable) { android.util.Log.e("FBOT", "probe failed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "filter probe started")
                }
            }
            "verify_send" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    Thread {
                        try { android.util.Log.i("FBOT", "send albums: " + eng.sendVerifiedAlbums(req.optString("run_id", ""))) }
                        catch (t: Throwable) { android.util.Log.e("FBOT", "send albums failed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "dang gui album da luu")
                }
            }
            "capture_list" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "dang chay")
                } else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    Thread {
                        try { android.util.Log.i("FBOT", "capture list: " + eng.captureList()) }
                        catch (t: Throwable) { android.util.Log.e("FBOT", "capture crashed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "capture started")
                }
            }
            "focus_shots" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "dang chay")
                } else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    Thread {
                        try { android.util.Log.i("FBOT", "focus shots: " + eng.captureFocusShots()) }
                        catch (t: Throwable) { android.util.Log.e("FBOT", "focus shots crashed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "focus shots started")
                }
            }
            "scroll_cal" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "dang chay")
                } else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    Thread {
                        try {
                            val r = eng.calibrateScroll(
                                req.optInt("steps", 8),
                                req.optInt("fromy", 800),
                                req.optInt("toy", 460),
                                req.optInt("dur", 1200)
                            )
                            android.util.Log.i("FBOT", "scroll cal:\n" + r)
                        } catch (t: Throwable) { android.util.Log.e("FBOT", "cal crashed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "calibration started")
                }
            }
            "probe_grade" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "dang chay")
                } else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    Thread {
                        try { android.util.Log.i("FBOT", "grade probe:\n" + eng.probeGrade()) }
                        catch (t: Throwable) { android.util.Log.e("FBOT", "grade probe crashed", t) }
                    }.start()
                    out.put("ok", true); out.put("detail", "grade probe started")
                }
            }
            "grade_name" -> {
                val key = req.optString("key", "")
                val name = req.optString("name", "")
                if (key.isBlank() || name.isBlank()) { out.put("ok", false); out.put("error", "can key + name") }
                else {
                    SkinGrade.setName(applicationContext, key, name)
                    out.put("ok", true); out.put("detail", "grade #$key = $name")
                }
            }
            "probe_sell" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    out.put("ok", true)
                    out.put("detail", eng.probeSell(
                        req.optString("facility", "armor"),
                        if (req.has("account")) req.optString("account") else null
                    ))
                }
            }
            "auto_sell" -> {
                val on = req.optString("value", "off").equals("on", true) ||
                    req.optBoolean("value", false)
                getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("auto_sell", on).apply()
                CloudSync.syncAsync(applicationContext, localOverride = true)
                out.put("ok", true); out.put("detail", "auto_sell=$on")
            }
            "alarm_off" -> {
                ForgeScheduler.cancel(applicationContext)
                CloudSync.syncAsync(applicationContext, localOverride = true)
                out.put("ok", true); out.put("automation_enabled", false)
                out.put("detail", "da tat tu dong va huy bao thuc")
            }
            "alarm_on" -> {
                ForgeScheduler.enable(applicationContext)
                CloudSync.syncAsync(applicationContext, localOverride = true)
                val info = AccountsStore.wakeInfo(applicationContext)
                out.put("ok", true); out.put("detail", "wake_at=${info.first} reason=${info.second}")
            }
            "plan" -> {
                out.put("ok", true)
                out.put("detail", ForgeScheduler.describePlan(applicationContext))
            }
            "schedule" -> {
                ForgeScheduler.enable(applicationContext)
                CloudSync.syncAsync(applicationContext, localOverride = true)
                val info = AccountsStore.wakeInfo(applicationContext)
                out.put("ok", true)
                out.put("detail", ForgeScheduler.describePlan(applicationContext) +
                    "\nwake_at=${info.first} reason=${info.second}")
            }
            "game_close" -> {
                if (FlowEngine.busy) {
                    out.put("ok", false); out.put("error", "already running")
                } else {
                    val eng = FlowEngine(this)
                    engine = eng
                    val detail = eng.closeGameNow()
                    out.put("ok", detail.startsWith("ok,")); out.put("detail", detail)
                }
            }
            "account_session" -> {
                val account = req.optString("account", "")
                if (FlowEngine.busy) {
                    out.put("ok", false); out.put("error", "already running")
                } else if (account.isBlank()) {
                    out.put("ok", false); out.put("error", "can account")
                } else {
                    val eng = FlowEngine(this)
                    engine = eng
                    val detail = eng.prepareAccountSession(account)
                    out.put("ok", detail.startsWith("ok,")); out.put("detail", detail)
                }
            }
            "logout" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    out.put("ok", true)
                    out.put("detail", eng.logoutNow())
                }
            }
            "probe" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    out.put("ok", true)
                    out.put("detail", eng.probeBlacksite())
                }
            }
            "scan" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    out.put("ok", true)
                    out.put("detail", eng.scanState())
                }
            }
            "craft_state" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else {
                    val eng = FlowEngine(svc2)
                    engine = eng
                    out.put("ok", true)
                    out.put("detail", eng.inspectCraft(req.optString("facility", "cyber")))
                }
            }
            "sell" -> {
                val svc2 = BridgeService.instance
                if (svc2 == null) { out.put("ok", false); out.put("error", "service off") }
                else if (FlowEngine.busy || svc2.engine?.running == true) {
                    out.put("ok", false); out.put("error", "already running")
                } else {
                    val name = req.optString("facility", "cyber")
                    val eng = FlowEngine(svc2)
                    engine = eng
                    val ctx = applicationContext
                    Thread {
                        val res = eng.sellForTest(
                            name,
                            if (req.has("account")) req.optString("account") else null
                        )
                        android.util.Log.i("FBOT", "sell: $res")
                    }.start()
                    out.put("ok", true); out.put("detail", "sell started for $name")
                }
            }
            "run_forge" -> {
                val cur = engine
                if (FlowEngine.busy || cur?.running == true) {
                    out.put("ok", false); out.put("error", "already running")
                } else {
                    val eng = FlowEngine(this)
                    engine = eng
                    Thread {
                        eng.runForge()
                        try { ForgeScheduler.scheduleNext(applicationContext) } catch (e: Exception) {}
                    }.start()
                    out.put("ok", true); out.put("detail", "started")
                }
            }
            "fstatus" -> {
                val eng = engine
                out.put("ok", true)
                out.put("running", eng?.running ?: false)
                out.put("logs", eng?.logs() ?: "")
                out.put("telegram", SkinAlertDelivery.statusSummary(applicationContext))
            }
            "stop_run" -> {
                engine?.stopRequested = true
                out.put("ok", true)
            }
            "shot" -> {
                val r = takeScreenshotPng()
                out.put("ok", r.first)
                if (r.first) out.put("png_base64", r.second)
                else out.put("error", r.second)
            }
            else -> {
                out.put("ok", false)
                out.put("error", "unknown cmd")
            }
        }
        return out
    }

    private fun takeScreenshotPng(): Pair<Boolean, String> {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            return Pair(false, "requires API 30+")
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        var pngBytes: ByteArray? = null
        var errMsg: String? = null
        try {
            val directExecutor = java.util.concurrent.Executor { it.run() }
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                directExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        try {
                            val hw = android.graphics.Bitmap.wrapHardwareBuffer(
                                screenshot.hardwareBuffer, screenshot.colorSpace
                            )
                            val bmp = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            screenshot.hardwareBuffer.close()
                            if (bmp == null) {
                                errMsg = "wrapHardwareBuffer null"
                            } else {
                                val bos = java.io.ByteArrayOutputStream()
                                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                                pngBytes = bos.toByteArray()
                                bmp.recycle()
                            }
                        } catch (e: Exception) {
                            errMsg = e.message
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        errMsg = "screenshot failure code $errorCode"
                        latch.countDown()
                    }
                }
            )
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            return Pair(false, e.message ?: e.toString())
        }
        val bytes = pngBytes ?: return Pair(false, errMsg ?: "no screenshot")
        return Pair(true, Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    fun tap(x: Int, y: Int): Boolean = tapFloat(x.toFloat(), y.toFloat())

    fun tapFloat(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 60)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, ms.toLong().coerceIn(50, 20000))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun setTextOnFocused(text: String): Pair<Boolean, String> {
        val root = rootInActiveWindow ?: return Pair(false, "no-active-window")
        var node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (node == null || !node.isEditable) {
            node = findEditable(root, 0) ?: return Pair(false, "no-editable-focus")
        }
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return Pair(ok, node.viewIdResourceName ?: node.className?.toString() ?: "?")
    }

    private fun findEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 25) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            val r = findEditable(c, depth + 1)
            if (r != null) return r
        }
        return null
    }

    private fun clickNodeWithText(text: String, index: Int): Pair<Boolean, String> {
        val root = rootInActiveWindow ?: return Pair(false, "no-active-window")
        val matches = mutableListOf<AccessibilityNodeInfo>()
        collectByText(root, text, matches, 0)
        if (index >= matches.size) return Pair(false, "only-${matches.size}-matches")
        val node = matches[index]
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_CLICK) || tap(cx, cy)
        return Pair(ok, "($cx,$cy)")
    }

    private fun collectByText(node: AccessibilityNodeInfo, text: String, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (depth > 25 || out.size > 50) return
        val t = node.text?.toString() ?: ""
        val d = node.contentDescription?.toString() ?: ""
        if (t.contains(text, ignoreCase = true) || d.contains(text, ignoreCase = true)) out.add(node)
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            collectByText(c, text, out, depth + 1)
        }
    }

    private fun dumpTree(limit: Int): JSONArray {
        val arr = JSONArray()
        val root = rootInActiveWindow ?: return arr
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || arr.length() >= limit || depth > 25) return
            val o = JSONObject()
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            o.put("cls", node.className?.toString() ?: "")
            o.put("text", node.text?.toString() ?: "")
            o.put("desc", node.contentDescription?.toString() ?: "")
            o.put("id", node.viewIdResourceName ?: "")
            o.put("bounds", JSONArray().put(bounds.left).put(bounds.top).put(bounds.right).put(bounds.bottom))
            o.put("editable", node.isEditable)
            o.put("focused", node.isFocused)
            o.put("clickable", node.isClickable)
            arr.put(o)
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return arr
    }

    companion object {
        @Volatile
        var instance: BridgeService? = null
    }

    init {
        instance = this
    }
}
