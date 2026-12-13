package com.dfscan.fbotbridge

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Durable alert history and pending delivery states, committed before every network transition. */
object SkinAlertState {
    private const val PREFS = "fbot_accounts"
    private const val KEY = "skin_delivery_attempts"
    private const val MAX_CONFIRMED = 400
    private const val RETENTION_MS = 84L * 24 * 60 * 60 * 1000
    private var prunedDay: String? = null

    private fun read(ctx: Context): JSONObject = JSONObject(
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}"
    )

    private fun write(ctx: Context, states: JSONObject) {
        check(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, states.toString()).commit()) { "Cannot persist skin alert delivery state" }
    }

    /** Return a detached record and the key that owns it, including an older grade-less alias. */
    @Synchronized
    fun lookup(ctx: Context, key: String, legacyKey: String? = null): Pair<String, JSONObject>? {
        val states = read(ctx)
        val existing = if (states.has(key)) key else legacyKey?.takeIf { states.has(it) } ?: return null
        return existing to JSONObject(states.optJSONObject(existing)?.toString() ?: "{}")
    }

    /** Detached snapshots keep UI reads independent of the delivery worker's network lock. */
    @Synchronized
    fun snapshot(ctx: Context): List<Pair<String, JSONObject>> {
        val states = read(ctx)
        return states.keys().asSequence().map { key ->
            key to JSONObject(states.optJSONObject(key)?.toString() ?: "{}")
        }.toList()
    }

    /** Commit one transition without discarding pending items or another key's concurrent update. */
    @Synchronized
    fun save(ctx: Context, key: String, record: JSONObject) {
        val states = read(ctx)
        record.put("updatedAt", System.currentTimeMillis())
        states.put(key, record)
        val expired = states.keys().asSequence().filter {
            val old = states.optJSONObject(it) ?: return@filter false
            old.optString("status") in listOf("SENT", "FAILED") && old.optLong("capturedAt") > 0L &&
                old.optLong("capturedAt") < System.currentTimeMillis() - RETENTION_MS
        }.toList()
        val removedEvidence = expired.mapNotNull { states.optJSONObject(it)?.optString("photoFile") }
            .toMutableList()
        for (old in expired) states.remove(old)
        val confirmed = states.keys().asSequence().filter {
            states.optJSONObject(it)?.optString("status") == "SENT"
        }.sortedBy { states.optJSONObject(it)?.optLong("updatedAt", 0L) ?: 0L }.toList()
        for (old in confirmed.dropLast(MAX_CONFIRMED)) {
            states.optJSONObject(old)?.optString("photoFile")?.let { removedEvidence.add(it) }
            states.remove(old)
        }
        write(ctx, states)
        for (name in removedEvidence) {
            if (name.isBlank() || File(name).name != name || name.contains('\\')) continue
            File(ctx.filesDir, "skin_alert_outbox/$name").delete()
            File(ctx.filesDir, "skin_alert_outbox/$name.receipt.json").delete()
        }
        event(ctx, key, record.optString("status"), record.optLong("messageId", 0).takeIf { it > 0 },
            record.optInt("textAttempts") + record.optInt("photoAttempts"), record.optString("reason").ifBlank { null },
            record.optInt("retryCount"))
    }

    @Synchronized
    fun status(ctx: Context, key: String, legacyKey: String? = null): String? =
        lookup(ctx, key, legacyKey)?.second?.optString("status", "IN_FLIGHT")

    /** Retained for older callers; new deliveries persist a complete outbox record through save(). */
    @Synchronized
    fun reserve(ctx: Context, key: String, candidate: JSONObject, legacyKey: String? = null): Boolean {
        if (lookup(ctx, key, legacyKey) != null) return false
        val now = System.currentTimeMillis()
        save(ctx, key, candidate.put("status", "IN_FLIGHT").put("startedAt", now).put("updatedAt", now))
        return true
    }

    /** Legacy transition behavior; the new outbox keeps retryable failures as pending records. */
    @Synchronized
    fun finish(ctx: Context, key: String, result: Telegram.SendResult) {
        if (result.outcome == Telegram.Outcome.FAILED) {
            val states = read(ctx)
            states.remove(key)
            write(ctx, states)
            event(ctx, key, result.outcome.name, result.messageId, result.attempts, result.reason)
        } else {
            val current = lookup(ctx, key)?.second ?: JSONObject()
            save(ctx, key, current.put("status", result.outcome.name)
                .put("messageId", result.messageId ?: JSONObject.NULL)
                .put("attempts", result.attempts).put("reason", result.reason ?: JSONObject.NULL))
        }
    }

    /** Reset confirmations without deleting pending text or photo deliveries. */
    @Synchronized
    fun clearConfirmed(ctx: Context): Int {
        val states = read(ctx)
        val keys = states.keys().asSequence().filter {
            states.optJSONObject(it)?.optString("status") == "SENT"
        }.toList()
        for (key in keys) states.remove(key)
        write(ctx, states)
        return keys.size
    }

    private fun event(ctx: Context, key: String, status: String, messageId: Long?, attempts: Int, reason: String?, retries: Int = 0) {
        try {
            val now = System.currentTimeMillis()
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
            val directory = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "skin_delivery_events")
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create skin delivery log directory" }
            val entry = JSONObject().put("at", now)
                .put("localTime", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date(now)))
                .put("key", key).put("status", status).put("messageId", messageId ?: JSONObject.NULL)
                .put("attempts", attempts).put("retries", retries).put("reason", reason ?: JSONObject.NULL)
            File(directory, "$day.jsonl").appendText(entry.toString() + "\n", Charsets.UTF_8)
            if (prunedDay != day) {
                for (file in directory.listFiles().orEmpty()) {
                    if (file.isFile && Regex("\\d{4}-\\d{2}-\\d{2}\\.jsonl").matches(file.name) && file.lastModified() < now - RETENTION_MS) {
                        file.delete()
                    }
                }
                prunedDay = day
            }
        } catch (e: Exception) {
            Log.w("FBOT", "Cannot write skin delivery state event", e)
        }
    }
}
