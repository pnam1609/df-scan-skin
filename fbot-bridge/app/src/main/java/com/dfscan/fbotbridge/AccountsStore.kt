package com.dfscan.fbotbridge

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Stores configured Garena accounts and facility durations in app-private storage. */
object AccountsStore {

    data class Account(
        val label: String,
        val garenaId: String,
        val password: String,
        val enabled: Boolean,
        val name: String = "",
        val webSyncEnabled: Boolean = false,
        val webUsername: String = "",
        val webRole: String = "member"
    ) {
        val displayName: String get() = name.ifBlank { label }
    }

    data class Pause(val until: Long, val reason: String)

    const val CONFLICT_PAUSE_MS = 4 * 60 * 60_000L
    private const val PREFS = "fbot_accounts"
    private const val KEY_PAUSES = "account_pauses"

    /** Active temporary account pauses (auto-expires when epoch ms <= now). */
    fun accountPauses(ctx: Context, now: Long = System.currentTimeMillis()): Map<String, Pause> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PAUSES, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val active = mutableMapOf<String, Pause>()
            val cleaned = JSONObject()
            var pruned = false
            for (k in obj.keys()) {
                val entry = obj.optJSONObject(k)
                val until = entry?.optLong("until", 0L) ?: 0L
                val reason = entry?.optString("reason", "") ?: ""
                if (until > now) {
                    active[k] = Pause(until, reason)
                    cleaned.put(k, JSONObject().put("until", until).put("reason", reason))
                } else {
                    pruned = true
                }
            }
            if (pruned) {
                prefs.edit().putString(KEY_PAUSES, cleaned.toString()).commit()
            }
            active
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun pauseAccount(ctx: Context, label: String, durationMs: Long = CONFLICT_PAUSE_MS, reason: String = "active_match_elsewhere"): Long {
        val until = System.currentTimeMillis() + durationMs
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val obj = try {
            JSONObject(prefs.getString(KEY_PAUSES, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        obj.put(label, JSONObject().put("until", until).put("reason", reason))
        prefs.edit().putString(KEY_PAUSES, obj.toString()).commit()
        return until
    }

    fun clearAccountPause(ctx: Context, label: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PAUSES, null) ?: return
        try {
            val obj = JSONObject(raw)
            if (obj.has(label)) {
                obj.remove(label)
                prefs.edit().putString(KEY_PAUSES, obj.toString()).commit()
            }
        } catch (_: Exception) {}
    }

    fun load(ctx: Context): List<Account> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("accounts", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Account(
                    o.optString("label", "acc${i + 1}"),
                    o.optString("id", o.optString("garena_id", "")),
                    o.optString("password", ""),
                    o.optBoolean("enabled", true),
                    o.optString("name", ""),
                    o.optBoolean("web_sync_enabled", false),
                    o.optString("web_username", ""),
                    o.optString("web_role", "member").ifBlank { "member" }
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(ctx: Context, accounts: List<Account>) {
        val arr = JSONArray()
        for (a in accounts) {
            arr.put(JSONObject().put("label", a.label).put("id", a.garenaId)
                .put("password", a.password).put("enabled", a.enabled).put("name", a.name)
                .put("web_sync_enabled", a.webSyncEnabled)
                .put("web_username", a.webUsername)
                .put("web_role", a.webRole.ifBlank { "member" }))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("accounts", arr.toString()).apply()
    }

    /** Persistently toggle a single account's enabled flag (synchronous commit). */
    fun setAccountEnabled(ctx: Context, label: String, enabled: Boolean): Boolean {
        val current = load(ctx)
        var found = false
        val updated = current.map { acc ->
            if (acc.label == label) {
                found = true
                acc.copy(enabled = enabled)
            } else acc
        }
        if (!found) return false
        val arr = JSONArray()
        for (a in updated) {
            arr.put(JSONObject().put("label", a.label).put("id", a.garenaId)
                .put("password", a.password).put("enabled", a.enabled).put("name", a.name)
                .put("web_sync_enabled", a.webSyncEnabled)
                .put("web_username", a.webUsername)
                .put("web_role", a.webRole.ifBlank { "member" }))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("accounts", arr.toString()).commit()
        if (enabled) clearAccountPause(ctx, label)
        return true
    }

    /** Facility craft durations in minutes (editable in UI). */
    fun durations(ctx: Context): Map<String, Long> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return mapOf(
            "cyber" to prefs.getLong("dur_cyber", 9 * 60),
            "workbench" to prefs.getLong("dur_workbench", 7 * 60 + 30),
            "pharmacy" to prefs.getLong("dur_pharmacy", 18 * 60),
            "armor" to prefs.getLong("dur_armor", 15 * 60),
        )
    }

    /**
     * Facilities whose timers end within this window are handled in ONE login:
     * the bot waits for the LAST one and then collects + re-crafts the whole group.
     * Default 15 minutes (user requirement 2026-11-04), editable in the UI.
     */
    fun groupWindowMs(ctx: Context): Long {
        val min = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong("group_window_min", 15L)
        return (min.coerceIn(1L, 180L)) * 60_000L
    }

    fun setGroupWindowMin(ctx: Context, minutes: Long) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("group_window_min", minutes.coerceIn(1L, 180L)).apply()
    }

    /** Reason + time of the alarm that is currently armed (for the UI). */
    fun wakeInfo(ctx: Context): Pair<Long, String> {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Pair(p.getLong("wake_at", 0L), p.getString("wake_reason", "") ?: "")
    }

    fun setWakeInfo(ctx: Context, at: Long, reason: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("wake_at", at).putString("wake_reason", reason).apply()
    }

    /** Explicit Stop remains in effect across flow completion, reboot and app updates. */
    fun automationEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("automation_enabled", true)

    /** Each explicit enable/disable invalidates callbacks from an older alarm. */
    fun automationGeneration(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("automation_generation", 0L)

    fun setAutomationEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("automation_enabled", enabled)
            .putLong("automation_generation", automationGeneration(ctx) + 1L).commit()
    }

    // ---------------- skin scan (28 min cadence) ----------------

    fun skinEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("skin_enabled", true)

    fun setSkinEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("skin_enabled", on).apply()
    }

    /** Use the selected market account when enabled, otherwise the first usable enabled account. */
    fun skinAccount(ctx: Context): String {
        val selected = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("skin_account", "acc2") ?: "acc2"
        val usable = load(ctx).filter { it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank() }
        return usable.firstOrNull { it.label == selected }?.label ?: usable.firstOrNull()?.label ?: selected
    }

    fun setSkinAccount(ctx: Context, label: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("skin_account", label).apply()
    }

    fun lastSkinScanAt(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("skin_last", 0L)

    fun setLastSkinScanAt(ctx: Context, at: Long) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("skin_last", at).commit()
    }

    /** Alert keys already sent (skin index + price) so one skin is not re-sent. */
    fun skinSeen(ctx: Context): Set<String> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("skin_seen", "") ?: ""
        return if (raw.isBlank()) emptySet() else raw.split('\n').filter { it.isNotBlank() }.toSet()
    }

    fun markSkinSeen(ctx: Context, key: String) {
        val cur = skinSeen(ctx)
        if (cur.contains(key)) return
        val next = (cur + key).toList().takeLast(400).joinToString("\n")
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("skin_seen", next).commit()
    }

    /** finish epoch ms per account|facility key (legacy un-keyed entries ignored). */
    fun finishTimes(ctx: Context): Map<String, Long> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("finishes", null) ?: return emptyMap()
        val out = mutableMapOf<String, Long>()
        try {
            val o = JSONObject(raw)
            for (k in o.keys()) {
                if (!k.contains("|")) continue // legacy per-facility keys (wrong account)
                val v = o.opt(k)
                if (v is Number) out[k] = v.toLong()
            }
        } catch (e: Exception) {
            // a corrupted blob must not crash the scheduler — start clean
        }
        return out
    }

    fun setFinish(ctx: Context, account: String, facility: String, epochMs: Long) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val o = try {
            JSONObject(prefs.getString("finishes", "{}") ?: "{}")
        } catch (e: Exception) {
            JSONObject()
        }
        o.put("$account|$facility", epochMs)
        // commit (not apply): a timer lost to a process death means a missed craft
        prefs.edit().putString("finishes", o.toString()).commit()
    }

    // ---------------- cloud sync (Cloudflare Worker + D1) ----------------

    fun cloudUrl(ctx: Context): String =
        (ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("cloud_url", "") ?: "")
            .trim().trimEnd('/')

    fun cloudDeviceToken(ctx: Context): String =
        (ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("cloud_device_token", "") ?: "").trim()

    fun cloudEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("cloud_enabled", false)

    fun cloudConfigured(ctx: Context): Boolean =
        cloudEnabled(ctx) && cloudUrl(ctx).isNotBlank() && cloudDeviceToken(ctx).isNotBlank()

    fun setCloudConfig(ctx: Context, url: String, token: String, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("cloud_url", url.trim().trimEnd('/'))
            .putString("cloud_device_token", token.trim())
            .putBoolean("cloud_enabled", enabled)
            .commit()
    }

    fun maskedCloudToken(ctx: Context): String {
        val t = cloudDeviceToken(ctx)
        return when {
            t.isBlank() -> ""
            t.length > 8 -> "···${t.takeLast(6)}"
            else -> "••••"
        }
    }

    fun cloudAppliedVersion(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("cloud_applied_version", 0L)

    fun setCloudAppliedVersion(ctx: Context, version: Long) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("cloud_applied_version", version.coerceAtLeast(0L)).commit()
    }

    fun cloudLastSyncAt(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("cloud_last_sync_at", 0L)

    fun cloudLastError(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("cloud_last_error", "") ?: ""

    fun setCloudSyncStatus(ctx: Context, lastSyncAt: Long, error: String) {
        val edit = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("cloud_last_error", error.take(240))
        if (lastSyncAt > 0L) edit.putLong("cloud_last_sync_at", lastSyncAt)
        edit.apply()
    }

    // ---------------- retained game session guard ----------------

    /** Account label currently left logged into Delta Force on this phone ("" = logged out). */
    fun retainedSessionAccount(ctx: Context): String =
        (ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("retained_session_account", "") ?: "").trim()

    fun setRetainedSessionAccount(ctx: Context, label: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("retained_session_account", label.trim()).commit()
    }

    /**
     * Retain the in-game Garena session ONLY for the designated skin-scan account
     * while the Skin Scan toggle is ON and that account itself is enabled & not 4h-paused.
     * Every other account (and the skin account when Skin Scan is OFF) MUST log out.
     */
    fun shouldRetainSession(ctx: Context, label: String?): Boolean {
        val clean = label?.trim().orEmpty()
        if (clean.isBlank()) return false
        if (!skinEnabled(ctx)) return false
        if (clean != skinAccount(ctx)) return false
        val acc = load(ctx).firstOrNull { it.label == clean } ?: return false
        if (!acc.enabled) return false
        if (clean in accountPauses(ctx)) return false
        return true
    }

    /**
     * Returns the retained account label if launching the game right now would silently
     * reconnect to an account the user has disabled or paused (which would kick them on another device).
     */
    fun blockedByRetainedDisabledAccount(ctx: Context, now: Long = System.currentTimeMillis()): String? {
        val retained = retainedSessionAccount(ctx)
        if (retained.isBlank()) return null
        val acc = load(ctx).firstOrNull { it.label == retained }
        val pauses = accountPauses(ctx, now)
        if (acc == null || !acc.enabled || retained in pauses) return retained
        return null
    }
}
