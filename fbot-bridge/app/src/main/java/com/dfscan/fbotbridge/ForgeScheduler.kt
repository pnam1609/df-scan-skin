package com.dfscan.fbotbridge

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Schedules the wake-up for the next GROUP of facilities.
 *
 * Requirement (user, 2026-11-04): the 4 furnaces of one account whose timers end
 * within `groupWindow` (default 15 min) must be handled in a SINGLE login, after
 * the LAST timer of the group has finished — instead of logging in for every
 * single furnace.
 */
object ForgeScheduler {

    const val ACTION_WAKE = "com.dfscan.fbotbridge.WAKE_FORGE"
    const val SKIN_SCAN_INTERVAL_MS = 28 * 60_000L
    private val facilityNames = listOf("cyber", "workbench", "pharmacy", "armor")

    /** Safety net: never sleep longer than this without a full reconciliation pass. */
    const val MAX_GAP_MS = 4 * 60 * 60_000L

    /** Never wake more often than this (a failed run retries, it does not spin). */
    const val MIN_GAP_MS = 5 * 60_000L

    /** Margin added to the last finish of a group so the game timer really hit 0. */
    const val MARGIN_MS = 90_000L

    /** One planned wake: when, why, and which group produced it. */
    data class Wake(val at: Long, val reason: String, val account: String, val group: List<String>)

    /**
     * Group each account's facility timers: facilities whose finish times differ by
     * at most `groupWindow` belong to one login. Returns the earliest group to act on.
     */
    fun planNext(ctx: Context): Wake? {
        val finishes = AccountsStore.finishTimes(ctx)
        val window = AccountsStore.groupWindowMs(ctx)
        val now = System.currentTimeMillis()
        val earliestWake = now + MIN_GAP_MS
        var best: Wake? = null

        // Only accounts still configured, enabled, and not temporarily paused own active timers.
        val accounts = AccountsStore.load(ctx).filter {
            it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
        }
        val pauses = AccountsStore.accountPauses(ctx, now)
        val activeAccounts = accounts.filter { it.label !in pauses }
        val labels = activeAccounts.map { it.label }.toSet()
        val byAccount = finishes.entries
            .filter { it.key.substringBefore('|') in labels }
            .groupBy(
            { it.key.substringBefore('|') },
            { it.key.substringAfter('|') to it.value }
        )
        for ((account, entries) in byAccount) {
            val sorted = entries.sortedBy { it.second }
            var i = 0
            while (i < sorted.size) {
                var j = i
                while (j + 1 < sorted.size && sorted[j + 1].second - sorted[i].second <= window) j++
                val last = sorted[j].second
                val group = sorted.subList(i, j + 1).map { it.first }
                val clusterAt = last + MARGIN_MS
                val capped = clusterAt > now + MAX_GAP_MS
                val candidate = if (capped) {
                    Wake(now + MAX_GAP_MS, "cap", account, group)
                } else {
                    Wake(clusterAt, "cluster", account, group)
                }
                if (best == null || maxOf(candidate.at, earliestWake) < maxOf(best!!.at, earliestWake)) best = candidate
                i = j + 1
            }
        }

        // The market scan runs every 28 min, serialized with the crafting wakes.
        val skinAccount = AccountsStore.skinAccount(ctx)
        if (AccountsStore.skinEnabled(ctx) &&
            activeAccounts.any { it.label == skinAccount }
        ) {
            val last = AccountsStore.lastSkinScanAt(ctx)
            val skinAt = if (last == 0L) now + MIN_GAP_MS else last + SKIN_SCAN_INTERVAL_MS
            val skinWake = Wake(skinAt, "skin", skinAccount, listOf("skin"))
            if (best == null || maxOf(skinWake.at, earliestWake) < maxOf(best!!.at, earliestWake)) best = skinWake
        }
        // A newly configured account needs a first visit even before it has any timers.
        for (account in activeAccounts) {
            val missing = facilityNames.filter { "${account.label}|$it" !in finishes }
            if (missing.isEmpty()) continue
            val reconcile = Wake(earliestWake, "reconcile", account.label, missing)
            if (best == null || reconcile.at < maxOf(best!!.at, earliestWake)) best = reconcile
        }
        // Temporarily paused accounts auto-resume once their 4h cooldown expires.
        for (account in accounts) {
            val pause = pauses[account.label] ?: continue
            val candidate = Wake(minOf(pause.until, now + MAX_GAP_MS), "resume_pause", account.label, listOf("resume"))
            if (best == null || maxOf(candidate.at, earliestWake) < maxOf(best!!.at, earliestWake)) best = candidate
        }
        return best
    }

    /** Human-readable plan using configured display names, including facilities awaiting a first timer. */
    fun describePlan(ctx: Context): String {
        val finishes = AccountsStore.finishTimes(ctx)
        val accounts = AccountsStore.load(ctx).filter {
            it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
        }
        val plan = planNext(ctx)
        if (accounts.isEmpty() && plan == null) return "chua co tai khoan hop le, khong co lich"
        val window = AccountsStore.groupWindowMs(ctx)
        val fmt = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US)
        val sb = StringBuilder("gom lo trong ${window / 60_000L} phut\n")
        if (!AccountsStore.automationEnabled(ctx)) sb.append("tu dong dang tat\n")
        val pauses = AccountsStore.accountPauses(ctx)
        for (account in accounts) {
            val pause = pauses[account.label]
            if (pause != null) {
                sb.append("${account.displayName}: TAM TAT den ${fmt.format(java.util.Date(pause.until))} (tu bat lai sau 4h)\n")
                continue
            }
            val sorted = finishes.entries.filter { it.key.substringBefore('|') == account.label }
                .map { it.key.substringAfter('|') to it.value }.sortedBy { it.second }
            var i = 0
            while (i < sorted.size) {
                var j = i
                while (j + 1 < sorted.size && sorted[j + 1].second - sorted[i].second <= window) j++
                val group = sorted.subList(i, j + 1)
                sb.append("${account.displayName}: ${group.joinToString("+") { it.first }}")
                sb.append(" -> ${fmt.format(java.util.Date(group.last().second + MARGIN_MS))}\n")
                i = j + 1
            }
            val missing = facilityNames.filter { "${account.label}|$it" !in finishes }
            if (missing.isNotEmpty()) {
                sb.append("${account.displayName}: ${missing.joinToString("+")} -> chua co timer, cho kiem tra\n")
            }
        }
        if (plan != null) {
            sb.append("ke tiep: ${accounts.firstOrNull { it.label == plan.account }?.displayName ?: plan.account} ${plan.group.joinToString("+")} ")
            sb.append(fmt.format(java.util.Date(plan.at))).append(" (${plan.reason})")
        }
        return sb.toString()
    }

    /** Explicitly resume automation; ordinary replans never override an explicit Stop. */
    @Synchronized
    fun enable(ctx: Context) {
        AccountsStore.setAutomationEnabled(ctx, true)
        scheduleNext(ctx)
    }

    /** A delayed wake belongs to the enable/disable generation that received its alarm. */
    @Synchronized
    fun isCurrentWake(ctx: Context, generation: Long): Boolean =
        AccountsStore.automationEnabled(ctx) && AccountsStore.automationGeneration(ctx) == generation

    /** Publish/start a wake under the same lock as cancellation. The block must not run the flow inline. */
    @Synchronized
    fun launchWakeIfCurrent(ctx: Context, generation: Long, launch: () -> Unit): Boolean {
        if (!isCurrentWake(ctx, generation)) return false
        launch()
        return true
    }

    /** Arm the alarm for the next group and remember why (used by WakeReceiver). */
    @Synchronized
    fun scheduleNext(ctx: Context) {
        if (!AccountsStore.automationEnabled(ctx)) return
        val plan = planNext(ctx) ?: run {
            cancelAlarm(ctx)
            AccountsStore.setWakeInfo(ctx, 0L, "idle")
            return
        }
        scheduleAt(ctx, plan.at, plan.reason)
    }

    /** Preserve a future target; overdue targets retry after MIN_GAP and distant ones use MAX_GAP. */
    @Synchronized
    fun scheduleAt(ctx: Context, target: Long, reason: String = "manual") {
        if (!AccountsStore.automationEnabled(ctx)) return
        val now = System.currentTimeMillis()
        val boundedTarget = minOf(target, now + MAX_GAP_MS)
        val next = if (boundedTarget <= now) now + MIN_GAP_MS else boundedTarget
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(ctx, WakeReceiver::class.java).setAction(ACTION_WAKE)
            .putExtra("automation_generation", AccountsStore.automationGeneration(ctx))
        val pi = PendingIntent.getBroadcast(
            ctx, 1001, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else true
        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
        AccountsStore.setWakeInfo(ctx, next, reason)
        val fmt = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US)
        android.util.Log.i("FBOT", "scheduled wake at ${fmt.format(java.util.Date(next))} ($reason)")
    }

    /** Persist Stop before cancelling so finishing flows and boot receivers cannot re-arm it. */
    @Synchronized
    fun cancel(ctx: Context) {
        AccountsStore.setAutomationEnabled(ctx, false)
        cancelAlarm(ctx)
        AccountsStore.setWakeInfo(ctx, 0L, "off")
    }

    private fun cancelAlarm(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(ctx, WakeReceiver::class.java).setAction(ACTION_WAKE)
        val pi = PendingIntent.getBroadcast(
            ctx, 1001, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }
}

/**
 * Fired by the alarm: brings the game up and runs the forge loop for the DUE
 * facilities only ("cluster" wake) — or a full reconcile pass when the 4h safety
 * cap fired or the user pressed CHẠY NGAY.
 */
class WakeReceiver : BroadcastReceiver() {

    private fun handleServiceOff(context: Context, reason: String, stage: String) {
        android.util.Log.e("FBOT", "wake: service OFF ($stage) — retry in 5 min")
        CraftEventLog.record(context, "wake_service_off", null, null, "reason" to reason, "stage" to stage)
        // make it visible: with the accessibility service dead the bot can
        // do nothing, and the phone otherwise just looks idle (lost 5 hours
        // on 2026-11-05 and 16 hours on 2026-12-07 this way)
        Notifier.serviceOff(context)
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences("fbot_accounts", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastAlert = prefs.getLong("service_off_tg_at", 0L)
        if (Telegram.configured(appCtx) && now - lastAlert >= 60 * 60_000L) {
            prefs.edit().putLong("service_off_tg_at", now).apply()
            Thread {
                try {
                    Telegram.sendMessage(
                        appCtx,
                        "Fbot đang DỪNG: AccessibilityService bị MIUI tắt/kill ($reason). " +
                            "Mở Cài đặt -> Hỗ trợ tiếp cận -> bật lại Fbot Bridge (và khóa app trong đa nhiệm)."
                    )
                } catch (e: Exception) {
                    android.util.Log.w("FBOT", "serviceOff telegram alert fail: ${e.message}")
                }
            }.start()
        }
        ForgeScheduler.scheduleAt(context, now + 5 * 60_000L, "retry")
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ForgeScheduler.ACTION_WAKE) return
        val generation = intent.getLongExtra("automation_generation", -1L)
        if (!ForgeScheduler.isCurrentWake(context, generation)) return
        val reason = AccountsStore.wakeInfo(context).second
        val fullPass = reason == "cap"
        android.util.Log.i("FBOT", "alarm fired ($reason) — starting forge loop, fullPass=$fullPass")

        if (BridgeService.instance == null) {
            handleServiceOff(context, reason, "before_launch")
            return
        }
        if (FlowEngine.busy) {
            android.util.Log.i("FBOT", "wake: dang co run khac — bo qua luot nay")
            ForgeScheduler.scheduleAt(context, System.currentTimeMillis() + 5 * 60_000L, "retry")
            return
        }

        try {
            val i = Intent().setClassName(
                "com.garena.game.df", "com.epicgames.ue4.GameActivity"
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        } catch (e: Exception) {
            android.util.Log.e("FBOT", "start game fail", e)
        }

        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!ForgeScheduler.isCurrentWake(context, generation)) return@postDelayed
            val svc = BridgeService.instance
            if (svc == null) {
                handleServiceOff(context, reason, "after_launch")
                return@postDelayed
            }
            Notifier.clearServiceOff(context)
            if (FlowEngine.busy) {
                // a manual/bridge run is already driving the UI — never fight it
                android.util.Log.i("FBOT", "wake: dang co run khac — bo qua luot nay")
                ForgeScheduler.scheduleAt(context, System.currentTimeMillis() + 5 * 60_000L, "retry")
                return@postDelayed
            }
            ForgeScheduler.launchWakeIfCurrent(context, generation) {
                val engine = FlowEngine(svc)
                svc.engine = engine // publish before the worker so Stop can reach it immediately
                Thread {
                    if (!ForgeScheduler.isCurrentWake(context, generation) || engine.stopRequested) return@Thread
                    try {
                        val res = engine.runAllAccounts(context, forceAll = fullPass)
                        android.util.Log.i("FBOT", "loop result: $res")
                    } catch (t: Throwable) {
                        android.util.Log.e("FBOT", "wake loop crashed", t)
                    } finally {
                        ForgeScheduler.scheduleNext(context)
                    }
                }.start()
            }
        }, 90_000L)
    }
}

/** Re-arm the schedule after a reboot or an app update (alarms do not survive). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            android.util.Log.i("FBOT", "boot/update — re-arm schedule")
            ForgeScheduler.scheduleNext(context)
            ReportScheduler.scheduleNext(context)
        }
    }
}
