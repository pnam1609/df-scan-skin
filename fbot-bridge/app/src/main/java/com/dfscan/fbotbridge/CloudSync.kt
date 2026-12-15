package com.dfscan.fbotbridge

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Two-way HTTPS sync client between Android Fbot Bridge and the Cloudflare Workers Rust API.
 *
 * Security invariant:
 * - Garena game IDs, Garena passwords, and Telegram bot tokens NEVER leave this device.
 * - Only non-secret telemetry, desired enable/disable toggles, and separate Web login credentials
 *   (which the server hashes via PBKDF2-SHA256) are sent over HTTPS with X-Device-Token.
 */
object CloudSync {

    data class SyncResult(
        val ok: Boolean,
        val detail: String,
        val desiredVersion: Long = 0L,
        val appliedRemote: Boolean = false,
        val commandsHandled: Int = 0
    )

    private val syncLock = Any()

    /** Fire-and-forget background sync (never blocks the UI or game thread). */
    fun syncAsync(ctx: Context, localOverride: Boolean = false) {
        val appCtx = ctx.applicationContext
        if (!AccountsStore.cloudConfigured(appCtx)) return
        Thread {
            try {
                syncNow(appCtx, localOverride = localOverride)
            } catch (e: Exception) {
                android.util.Log.w("FBOT", "cloud syncAsync failed: ${e.message}")
            }
        }.apply { isDaemon = true; start() }
    }

    /**
     * Synchronously push telemetry and pull desired state + pending commands from Cloudflare D1.
     * Safe to call offline: all network errors are caught and persisted to cloud_last_error.
     */
    fun syncNow(
        ctx: Context,
        localOverride: Boolean = false,
        ackedCmdIds: List<String> = emptyList(),
        allowFollowupAck: Boolean = true
    ): SyncResult {
        val appCtx = ctx.applicationContext
        if (!AccountsStore.cloudConfigured(appCtx)) {
            return SyncResult(false, "Cloud sync chưa bật hoặc thiếu URL / Device Token")
        }
        val baseUrl = AccountsStore.cloudUrl(appCtx)
        val token = AccountsStore.cloudDeviceToken(appCtx)
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            val err = "Cloud URL phải bắt đầu bằng https://"
            AccountsStore.setCloudSyncStatus(appCtx, 0L, err)
            return SyncResult(false, err)
        }

        val followUpAcks = mutableListOf<String>()
        val result: SyncResult = synchronized(syncLock) {
            try {
                val payload = buildTelemetryPayload(appCtx, localOverride, ackedCmdIds)
                val (code, body) = postJson("$baseUrl/api/device/sync", token, payload, connectMs = 6000, readMs = 10000)
                val json = try { JSONObject(body) } catch (_: Exception) { null }
                if (code !in 200..299 || json?.optBoolean("ok", false) != true) {
                    val err = json?.optString("error")?.takeIf { it.isNotBlank() } ?: "HTTP $code"
                    AccountsStore.setCloudSyncStatus(appCtx, 0L, err)
                    return@synchronized SyncResult(false, err)
                }

                val desiredVersion = json.optLong("desired_version", 0L)
                val adoptedLocal = json.optBoolean("adopted_local", false)
                val localApplied = AccountsStore.cloudAppliedVersion(appCtx)
                var appliedRemote = false

                if (!adoptedLocal && desiredVersion > localApplied) {
                    applyDesiredState(appCtx, json)
                    appliedRemote = true
                }
                if (desiredVersion > localApplied || adoptedLocal) {
                    AccountsStore.setCloudAppliedVersion(appCtx, desiredVersion)
                }

                val cmds = json.optJSONArray("commands")
                if (cmds != null && cmds.length() > 0) {
                    for (i in 0 until cmds.length()) {
                        val c = cmds.optJSONObject(i) ?: continue
                        val cid = c.optString("id", "")
                        val cmdName = c.optString("command", "")
                        if (cid.isBlank() || cmdName.isBlank()) continue
                        executeRemoteCommand(appCtx, cmdName)
                        followUpAcks.add(cid)
                    }
                }

                val now = System.currentTimeMillis()
                AccountsStore.setCloudSyncStatus(appCtx, now, "")
                val note = when {
                    appliedRemote -> "Đã đồng bộ & áp dụng cấu hình từ Web (v$desiredVersion)"
                    adoptedLocal -> "Đã đẩy thay đổi lên Cloud (v$desiredVersion)"
                    else -> "Đồng bộ thành công (v$desiredVersion)"
                }
                SyncResult(true, note, desiredVersion, appliedRemote, followUpAcks.size)
            } catch (e: Exception) {
                val err = e.message?.take(160) ?: e.javaClass.simpleName
                AccountsStore.setCloudSyncStatus(appCtx, 0L, err)
                android.util.Log.w("FBOT", "cloud sync error: $err")
                SyncResult(false, err)
            }
        }

        if (result.ok && allowFollowupAck && (followUpAcks.isNotEmpty() || result.appliedRemote)) {
            try {
                syncNow(appCtx, localOverride = false, ackedCmdIds = followUpAcks, allowFollowupAck = false)
            } catch (_: Exception) {}
        }
        return result
    }

    /**
     * Called when saving an account from the Android dual-section Add/Edit sheet.
     * Sends ONLY game account metadata + optional Web login credentials (never Garena ID/password).
     */
    fun upsertAccount(
        ctx: Context,
        account: AccountsStore.Account,
        clearPause: Boolean,
        webPassword: String?
    ): SyncResult {
        val appCtx = ctx.applicationContext
        if (!AccountsStore.cloudConfigured(appCtx)) {
            return SyncResult(false, "Cloud sync chưa bật")
        }
        val baseUrl = AccountsStore.cloudUrl(appCtx)
        val token = AccountsStore.cloudDeviceToken(appCtx)
        return synchronized(syncLock) {
            try {
                val bodyObj = JSONObject()
                    .put("label", account.label)
                    .put("display_name", account.displayName)
                    .put("enabled", account.enabled)
                    .put("clear_pause", clearPause)
                    .put("web_sync_enabled", account.webSyncEnabled)
                if (account.webSyncEnabled) {
                    bodyObj.put("web_username", account.webUsername.trim())
                    bodyObj.put("web_role", if (account.webRole == "admin") "admin" else "member")
                    if (!webPassword.isNullOrBlank()) {
                        bodyObj.put("web_password", webPassword)
                    }
                }
                val (code, body) = postJson(
                    "$baseUrl/api/device/accounts/upsert",
                    token,
                    bodyObj.toString(),
                    connectMs = 8000,
                    readMs = 12000
                )
                val json = try { JSONObject(body) } catch (_: Exception) { null }
                if (code !in 200..299 || json?.optBoolean("ok", false) != true) {
                    val err = json?.optString("error")?.takeIf { it.isNotBlank() } ?: "HTTP $code"
                    AccountsStore.setCloudSyncStatus(appCtx, 0L, err)
                    return@synchronized SyncResult(false, err)
                }
                val nextVer = json.optLong("desired_version", AccountsStore.cloudAppliedVersion(appCtx))
                if (nextVer > AccountsStore.cloudAppliedVersion(appCtx)) {
                    AccountsStore.setCloudAppliedVersion(appCtx, nextVer)
                }
                AccountsStore.setCloudSyncStatus(appCtx, System.currentTimeMillis(), "")
                val webUser = json.optString("web_username", "")
                val detail = if (webUser.isNotBlank() && webUser != "null") {
                    "Đã sync lên Cloud (@$webUser)"
                } else {
                    "Đã sync tài khoản lên Cloud"
                }
                SyncResult(true, detail, nextVer)
            } catch (e: Exception) {
                val err = e.message?.take(160) ?: e.javaClass.simpleName
                AccountsStore.setCloudSyncStatus(appCtx, 0L, err)
                SyncResult(false, err)
            }
        }
    }

    private fun buildTelemetryPayload(ctx: Context, localOverride: Boolean, ackedCmdIds: List<String>): String {
        val prefs = ctx.getSharedPreferences("fbot_accounts", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val accounts = AccountsStore.load(ctx)
        val pauses = AccountsStore.accountPauses(ctx, now)
        val finishes = AccountsStore.finishTimes(ctx)
        val (wakeAt, wakeReason) = AccountsStore.wakeInfo(ctx)
        val svc = BridgeService.instance
        val botRunning = FlowEngine.busy || svc?.engine?.running == true
        val activeAcc = if (botRunning) (svc?.engine?.activeAccount() ?: "") else ""

        val (tgPending, tgFailed) = try {
            val records = SkinAlertState.snapshot(ctx).map { it.second }
            val pending = records.count { it.optString("status") !in listOf("SENT", "FAILED") }
            val failed = records.count { it.optString("status") == "FAILED" }
            pending to failed
        } catch (_: Exception) {
            0 to 0
        }

        val accArr = JSONArray()
        for (a in accounts) {
            val p = pauses[a.label]
            val facObj = JSONObject()
            for (fac in listOf("cyber", "workbench", "pharmacy", "armor")) {
                finishes["${a.label}|$fac"]?.let { facObj.put(fac, it) }
            }
            // NEVER include garenaId or password here!
            accArr.put(
                JSONObject()
                    .put("label", a.label)
                    .put("display_name", a.displayName)
                    .put("enabled", a.enabled)
                    .put("pause_until", p?.until ?: 0L)
                    .put("pause_reason", p?.reason ?: "")
                    .put("finishes", facObj)
                    .put("has_local_creds", a.garenaId.isNotBlank() && a.password.isNotBlank())
            )
        }

        val ackArr = JSONArray()
        for (id in ackedCmdIds) ackArr.put(id)

        return JSONObject()
            .put("applied_version", AccountsStore.cloudAppliedVersion(ctx))
            .put("local_override", localOverride)
            .put("service_on", svc != null)
            .put("bot_running", botRunning)
            .put("active_account", activeAcc)
            .put("display_info", DisplayScaler.describe(ctx))
            .put("wake_at", wakeAt)
            .put("wake_reason", wakeReason)
            .put("automation_enabled", AccountsStore.automationEnabled(ctx))
            .put("auto_sell", prefs.getBoolean("auto_sell", false))
            .put("skin_enabled", AccountsStore.skinEnabled(ctx))
            .put("skin_add_favorites", prefs.getBoolean("skin_add_favorites", false))
            .put("group_window_min", AccountsStore.groupWindowMs(ctx) / 60_000L)
            .put("skin_account", AccountsStore.skinAccount(ctx))
            .put("tg_pending", tgPending)
            .put("tg_failed", tgFailed)
            .put("tg_chat_masked", Telegram.maskedChat(ctx))
            .put("acked_command_ids", ackArr)
            .put("accounts", accArr)
            .toString()
    }

    private fun applyDesiredState(ctx: Context, json: JSONObject) {
        val prefs = ctx.getSharedPreferences("fbot_accounts", Context.MODE_PRIVATE)
        val settings = json.optJSONObject("settings")
        if (settings != null) {
            if (settings.has("auto_sell")) {
                prefs.edit().putBoolean("auto_sell", settings.optBoolean("auto_sell", false)).commit()
            }
            if (settings.has("skin_add_favorites")) {
                prefs.edit().putBoolean("skin_add_favorites", settings.optBoolean("skin_add_favorites", false)).commit()
            }
            if (settings.has("group_window_min")) {
                AccountsStore.setGroupWindowMin(ctx, settings.optLong("group_window_min", 15L))
            }
            if (settings.has("skin_enabled")) {
                val nextSkin = settings.optBoolean("skin_enabled", false)
                if (nextSkin != AccountsStore.skinEnabled(ctx)) {
                    AccountsStore.setSkinEnabled(ctx, nextSkin)
                    if (nextSkin) ReportScheduler.scheduleNext(ctx) else ReportScheduler.cancel(ctx)
                }
            }
            if (settings.has("skin_account")) {
                val sa = settings.optString("skin_account", "").trim()
                if (sa.isNotBlank() && AccountsStore.load(ctx).any { it.label == sa }) {
                    AccountsStore.setSkinAccount(ctx, sa)
                }
            }
            if (settings.has("automation_enabled")) {
                val nextAuto = settings.optBoolean("automation_enabled", true)
                val curAuto = AccountsStore.automationEnabled(ctx)
                if (nextAuto != curAuto) {
                    if (nextAuto) ForgeScheduler.enable(ctx) else ForgeScheduler.cancel(ctx)
                }
            }
        }

        val desiredArr = json.optJSONArray("accounts")
        if (desiredArr != null && desiredArr.length() > 0) {
            val desiredMap = mutableMapOf<String, Pair<Boolean, Boolean>>()
            for (i in 0 until desiredArr.length()) {
                val o = desiredArr.optJSONObject(i) ?: continue
                val lbl = o.optString("label", "")
                if (lbl.isBlank()) continue
                desiredMap[lbl] = o.optBoolean("desired_enabled", true) to o.optBoolean("clear_pause_requested", false)
            }
            val current = AccountsStore.load(ctx)
            var changed = false
            val updated = current.map { acc ->
                val target = desiredMap[acc.label]
                if (target != null) {
                    val (wantEnabled, wantClearPause) = target
                    if (wantClearPause || (!acc.enabled && wantEnabled)) {
                        AccountsStore.clearAccountPause(ctx, acc.label)
                    }
                    if (acc.enabled != wantEnabled) {
                        changed = true
                        acc.copy(enabled = wantEnabled)
                    } else {
                        acc
                    }
                } else {
                    acc
                }
            }
            if (changed) {
                AccountsStore.save(ctx, updated)
            }
            // Stop active flow if its account was disabled from the website
            val enabledLabels = updated.filter {
                it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
            }.map { it.label }.toSet()
            val activeEng = BridgeService.instance?.engine
            val activeAcc = activeEng?.activeAccount()
            if (activeEng?.running == true &&
                (enabledLabels.isEmpty() || (activeAcc != null && activeAcc !in enabledLabels))
            ) {
                activeEng.stopRequested = true
                android.util.Log.i("FBOT", "cloud sync: stopped active run because $activeAcc was disabled remotely")
            }
        }
        ForgeScheduler.scheduleNext(ctx)
    }

    private fun executeRemoteCommand(ctx: Context, command: String) {
        android.util.Log.i("FBOT", "cloud command received: $command")
        when (command) {
            "stop_run" -> {
                ForgeScheduler.cancel(ctx)
                BridgeService.instance?.engine?.stopRequested = true
            }
            "run_all" -> {
                val svc = BridgeService.instance ?: return
                if (FlowEngine.busy || svc.engine?.running == true) return
                try {
                    svc.ensureOverlayWindow()
                    svc.startActivity(
                        Intent().setClassName("com.garena.game.df", "com.epicgames.ue4.GameActivity")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) {}
                val eng = FlowEngine(svc)
                svc.engine = eng
                Thread {
                    try {
                        val res = eng.runAllAccounts(ctx, forceAll = true)
                        android.util.Log.i("FBOT", "remote run_all result: $res")
                    } catch (t: Throwable) {
                        android.util.Log.e("FBOT", "remote run_all crashed", t)
                    }
                }.apply { isDaemon = true; start() }
            }
            "send_report" -> {
                Thread {
                    try {
                        SkinData.sendReport(ctx)
                    } catch (_: Exception) {}
                }.apply { isDaemon = true; start() }
            }
        }
    }

    private fun postJson(urlStr: String, deviceToken: String, jsonBody: String, connectMs: Int, readMs: Int): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        try {
            val c = URL(urlStr).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.instanceFollowRedirects = false
            c.doOutput = true
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "FbotBridge-Android/1.0")
            c.setRequestProperty("X-Device-Token", deviceToken)
            val bytes = jsonBody.toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn?.disconnect()
        }
    }
}
