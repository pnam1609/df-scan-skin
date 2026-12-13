package com.dfscan.fbotbridge

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Sends the small notification first, then attaches its photo to the same confirmed message. */
object SkinAlertDelivery {
    data class Candidate(
        val code: String,
        val price: Int,
        val grade: String,
        val account: String,
        val alertLimit: Int,
        val capturedAt: Long,
        val imageFile: String,
        val availableAt: Long? = null,
        val runId: Long = capturedAt,
        val cellId: String = imageFile,
        val displayName: String = code,
        val gradeLabel: String = "Elite",
        val requiresAvailability: Boolean = true
    )

    enum class Result { SENT, ALREADY_SENT, ALREADY_ATTEMPTED, UNCERTAIN, NOT_ELIGIBLE, FAILED, QUEUED }

    private const val LEASE_MS = 120_000L
    private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    private const val MAX_RETRIES = 5
    private val enqueueLock = Any()
    private val draining = AtomicBoolean(false)

    fun key(account: String, code: String, grade: String, price: Int, runId: Long, cellId: String): String =
        "v2|$runId|$account|$code|$grade|$price|$cellId"

    fun key(candidate: Candidate): String = key(candidate.account, candidate.code, candidate.grade,
        candidate.price, candidate.runId, candidate.cellId)

    fun toJson(candidate: Candidate): JSONObject = JSONObject()
        .put("code", candidate.code).put("price", candidate.price).put("grade", candidate.grade)
        .put("account", candidate.account).put("alertLimit", candidate.alertLimit)
        .put("capturedAt", candidate.capturedAt).put("imageFile", candidate.imageFile)
        .put("runId", candidate.runId).put("cellId", candidate.cellId)
        .put("availableAt", candidate.availableAt ?: JSONObject.NULL)
        .put("displayName", candidate.displayName).put("gradeLabel", candidate.gradeLabel)
        .put("requiresAvailability", candidate.requiresAvailability)

    /** Retry the same occurrence without suppressing another cell or a later scan at the same price. */
    fun hasAttempt(ctx: Context, key: String): Boolean = try {
        SkinAlertState.lookup(ctx, key) != null
    } catch (e: Exception) {
        android.util.Log.e("FBOT", "Cannot read skin alert delivery state", e)
        true
    }

    private fun directory(ctx: Context): File = File(ctx.filesDir, "skin_alert_outbox").apply {
        check(isDirectory || mkdirs()) { "Cannot create skin alert outbox" }
    }

    private fun ownedFile(ctx: Context, name: String): File {
        require(name.isNotBlank() && File(name).name == name && !name.contains('\\')) { "Invalid outbox filename" }
        return File(directory(ctx), name)
    }

    /** The final filename is unique, so rename is atomic without replacing another queue generation. */
    private fun atomicFile(file: File, bytes: ByteArray) {
        val pending = File(file.parentFile, file.name + ".pending")
        try {
            FileOutputStream(pending).use { stream -> stream.write(bytes); stream.fd.sync() }
            check(pending.renameTo(file)) { "Cannot commit outbox file" }
        } finally { pending.delete() }
    }

    private fun queueImage(ctx: Context, key: String, bytes: ByteArray): String {
        require(bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) { "Invalid alert image size" }
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val name = "$digest-${System.nanoTime()}.png"
        atomicFile(ownedFile(ctx, name), bytes)
        return name
    }

    private fun caption(record: JSONObject): String {
        val title = record.optString("displayName", record.getString("code"))
        val gradeLabel = record.optString("gradeLabel", "Elite")
        val header = "$title · $gradeLabel ${record.getString("grade")} · gia ${record.getInt("price")}"
        val availableAt = record.optLong("availableAt").takeIf { it > 0L }
        val available = availableAt?.let { SimpleDateFormat("HH:mm:ss dd/MM", Locale.US).format(Date(it)) }
        val base = buildString {
            append(header)
            if (available != null) append("\nAvailable on ").append(available)
            append("\nWarning < ").append(record.getInt("alertLimit"))
        }
        return if (record.optBoolean("recovered")) base + "\nCaptured at " +
            SimpleDateFormat("HH:mm:ss dd/MM", Locale.US).format(Date(record.getLong("capturedAt"))) else base
    }

    private fun candidateValid(record: JSONObject): Boolean = record.optString("grade") in listOf("S", "A", "B", "C") &&
        record.optString("code").isNotBlank() && record.optString("account").isNotBlank() &&
        record.optInt("price") > 0 && record.optInt("price") < record.optInt("alertLimit") &&
        (!record.optBoolean("requiresAvailability", true) || record.optLong("availableAt") > 0) &&
        record.optLong("capturedAt") > 0

    private fun enqueue(ctx: Context, key: String, record: JSONObject, imageBytes: ByteArray, recovered: Boolean): JSONObject {
        val photo = queueImage(ctx, key, imageBytes)
        record.put("outboxVersion", 2).put("photoFile", photo).put("recovered", recovered)
            .put("status", "PENDING_TEXT").put("messageId", JSONObject.NULL)
            .put("textAttempts", 0).put("photoAttempts", 0).put("leaseUntil", 0L)
            .put("retryCount", 0).put("maxRetries", MAX_RETRIES)
            .put("nextAttemptAt", 0L).put("queuedAt", System.currentTimeMillis())
        try { SkinAlertState.save(ctx, key, record) }
        catch (e: Exception) { ownedFile(ctx, photo).delete(); throw e }
        return record
    }

    /** A separate durable receipt protects a confirmed text ID even if a preferences commit then fails. */
    private fun receiptFile(ctx: Context, record: JSONObject): File =
        ownedFile(ctx, record.getString("photoFile") + ".receipt.json")

    private fun restoreReceipt(ctx: Context, key: String, record: JSONObject) {
        if (record.optLong("messageId") > 0) return
        val receipt = receiptFile(ctx, record)
        if (!receipt.exists()) return
        val saved = JSONObject(receipt.readText(Charsets.UTF_8))
        if (saved.optString("key") == key && saved.optLong("messageId") > 0) {
            record.put("messageId", saved.getLong("messageId")).put("status", "PENDING_PHOTO")
                .put("leaseUntil", 0L).put("nextAttemptAt", 0L)
            SkinAlertState.save(ctx, key, record)
        }
    }

    private fun retryDelay(attempt: Int): Long = when (attempt) { 0, 1 -> 60_000L; 2 -> 5 * 60_000L; else -> 15 * 60_000L }

    private fun retries(record: JSONObject): Int = record.optInt("retryCount",
        (record.optInt("textAttempts") - 1).coerceAtLeast(0) + (record.optInt("photoAttempts") - 1).coerceAtLeast(0))

    private fun fail(ctx: Context, key: String, record: JSONObject, stage: String, reason: String): Result {
        record.put("status", "FAILED").put("failedStage", stage).put("reason", reason)
            .put("retryCount", retries(record)).put("maxRetries", MAX_RETRIES)
            .put("leaseUntil", 0L).put("nextAttemptAt", 0L).put("failedAt", System.currentTimeMillis())
        SkinAlertState.save(ctx, key, record)
        return Result.FAILED
    }

    /** Commit each actual request and its shared retry budget before entering the network. */
    private fun claimAttempt(ctx: Context, key: String, record: JSONObject, photo: Boolean): Boolean {
        val field = if (photo) "photoAttempts" else "textAttempts"
        val attempts = record.optInt(field)
        val used = retries(record)
        if (attempts > 0 && used >= MAX_RETRIES) {
            fail(ctx, key, record, if (photo) "PHOTO" else "TEXT", "retry_limit_exhausted_after_interruption")
            return false
        }
        record.put("status", if (photo) "SENDING_PHOTO" else "SENDING_TEXT")
            .put(field, attempts + 1).put("retryCount", used + if (attempts > 0) 1 else 0)
            .put("maxRetries", MAX_RETRIES).put("leaseUntil", System.currentTimeMillis() + LEASE_MS)
            .put("startedAt", System.currentTimeMillis())
        SkinAlertState.save(ctx, key, record)
        return true
    }

    private fun retry(ctx: Context, key: String, record: JSONObject, result: Telegram.SendResult, photo: Boolean): Result {
        val permanent = result.reason == "invalid_configuration" || result.reason?.startsWith("telegram_rejected") == true
        record.put("lastOutcome", result.outcome.name)
        if (permanent || retries(record) >= MAX_RETRIES) {
            return fail(ctx, key, record, if (photo) "PHOTO" else "TEXT",
                result.reason ?: if (permanent) "permanent_rejection" else "retry_limit_exhausted")
        }
        val now = System.currentTimeMillis()
        val serverDelayMs = (result.retryAfterSeconds ?: 0L).coerceIn(0L, (Long.MAX_VALUE - now) / 1000L) * 1000L
        record.put("status", if (photo) "PENDING_PHOTO" else "PENDING_TEXT")
            .put("lastOutcome", result.outcome.name).put("reason", result.reason ?: JSONObject.NULL)
            .put("leaseUntil", 0L).put("nextAttemptAt", now + maxOf(serverDelayMs,
                retryDelay(retries(record) + 1)))
        SkinAlertState.save(ctx, key, record)
        return Result.QUEUED
    }

    private fun deliver(ctx: Context, key: String, record: JSONObject): Result {
        if (record.optString("status") == "SENT") return Result.ALREADY_SENT
        if (record.optString("status") == "FAILED") return Result.FAILED
        restoreReceipt(ctx, key, record)
        val now = System.currentTimeMillis()
        if (record.optLong("leaseUntil") > now || record.optLong("nextAttemptAt") > now) return Result.QUEUED
        if (record.optLong("messageId") <= 0) {
            if (!claimAttempt(ctx, key, record, false)) return Result.FAILED
            val text = try { Telegram.sendTextDetailed(ctx, caption(record), maxAttempts = 1) }
                catch (e: Exception) { Telegram.SendResult(Telegram.Outcome.UNCERTAIN, reason = "unexpected_text_exception") }
            if (text.outcome != Telegram.Outcome.SENT || (text.messageId ?: 0L) <= 0) {
                return retry(ctx, key, record, if (text.outcome == Telegram.Outcome.SENT)
                    Telegram.SendResult(Telegram.Outcome.UNCERTAIN, reason = "missing_message_id") else text, false)
            }
            val receipt = JSONObject().put("key", key).put("messageId", text.messageId)
            atomicFile(receiptFile(ctx, record), receipt.toString().toByteArray(Charsets.UTF_8))
            record.put("messageId", text.messageId).put("status", "PENDING_PHOTO")
                .put("leaseUntil", 0L).put("nextAttemptAt", 0L).put("reason", JSONObject.NULL)
            SkinAlertState.save(ctx, key, record)
        }
        val image = ownedFile(ctx, record.getString("photoFile"))
        if (!image.isFile || image.length() !in 1..MAX_IMAGE_BYTES.toLong()) {
            return fail(ctx, key, record, "PHOTO", "outbox_image_missing_or_invalid")
        }
        val id = record.getLong("messageId")
        if (!claimAttempt(ctx, key, record, true)) return Result.FAILED
        val photo = try { Telegram.editPhotoDetailed(ctx, id, image.readBytes(), caption(record)) }
            catch (e: Exception) { Telegram.SendResult(Telegram.Outcome.UNCERTAIN, reason = "unexpected_photo_exception") }
        if (photo.outcome != Telegram.Outcome.SENT) return retry(ctx, key, record, photo, true)
        record.put("status", "SENT").put("leaseUntil", 0L).put("nextAttemptAt", 0L)
            .put("reason", JSONObject.NULL).put("lastOutcome", "SENT").put("sentAt", System.currentTimeMillis())
        SkinAlertState.save(ctx, key, record)
        image.delete()
        receiptFile(ctx, record).delete()
        return Result.SENT
    }

    /** Persist an occurrence and wake the sender; the scan thread never performs or waits for HTTP. */
    fun send(ctx: Context, candidate: Candidate, imageBytes: ByteArray): Result {
        if (candidate.grade !in listOf("S", "A", "B", "C") || candidate.price >= candidate.alertLimit) return Result.NOT_ELIGIBLE
        val key = key(candidate)
        val result = synchronized(enqueueLock) {
            try {
                val existing = SkinAlertState.lookup(ctx, key)?.second
                if (existing != null) {
                    when (existing.optString("status")) {
                        "SENT" -> Result.ALREADY_SENT
                        "FAILED" -> Result.FAILED
                        else -> Result.ALREADY_ATTEMPTED
                    }
                } else {
                    val record = toJson(candidate)
                    if (!candidateValid(record)) fail(ctx, key, record, "QUEUE", "invalid_candidate")
                    else {
                        enqueue(ctx, key, record, imageBytes, false)
                        Result.QUEUED
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("FBOT", "Cannot queue skin alert occurrence", e)
                if (SkinAlertState.lookup(ctx, key) != null) Result.QUEUED else {
                    try { fail(ctx, key, toJson(candidate), "QUEUE", "outbox_enqueue_failed") }
                    catch (_: Exception) { Result.FAILED }
                }
            }
        }
        if (result == Result.QUEUED || result == Result.ALREADY_ATTEMPTED) TelegramOutboxWorker.kick(ctx)
        return result
    }

    /** Find only the exact captured candidate recorded by its scan manifest, never a look-alike photo. */
    private fun legacyImage(ctx: Context, record: JSONObject): File? {
        val name = record.optString("imageFile")
        if (name.isBlank() || File(name).name != name || name.contains('\\')) return null
        val base = File(ctx.getExternalFilesDir(null), "skin_scan")
        val matches = mutableListOf<File>()
        for (run in base.listFiles().orEmpty()) {
            if (!run.isDirectory || !run.name.all { it.isDigit() }) continue
            val manifest = File(run, "summary.json")
            if (!manifest.isFile) continue
            try {
                val candidates = JSONObject(manifest.readText(Charsets.UTF_8)).optJSONArray("candidates") ?: continue
                for (i in 0 until candidates.length()) {
                    val saved = candidates.optJSONObject(i) ?: continue
                    if (saved.optString("code") == record.optString("code") &&
                        saved.optString("grade") == record.optString("grade") &&
                        saved.optString("account") == record.optString("account") &&
                        saved.optInt("price") == record.optInt("price") &&
                        saved.optLong("capturedAt") == record.optLong("capturedAt") && saved.optString("imageFile") == name) {
                        val image = File(run, name)
                        if (image.isFile && image.length() in 1..MAX_IMAGE_BYTES.toLong()) matches.add(image)
                    }
                }
            } catch (e: Exception) { android.util.Log.w("FBOT", "Cannot inspect old alert scan ${run.name}") }
        }
        return matches.distinctBy { it.absolutePath }.singleOrNull()
    }

    /** Convert old unresolved reservations to durable pending alerts without sending them here. */
    @Synchronized
    fun recoverLegacy(ctx: Context): Int {
        var recovered = 0
        for ((key, record) in SkinAlertState.snapshot(ctx)) {
            if (record.optInt("outboxVersion") >= 1 || record.optString("status") in listOf("SENT", "FAILED")) continue
            if (record.optString("status") == "IN_FLIGHT" &&
                record.optLong("startedAt") + LEASE_MS > System.currentTimeMillis()) continue
            try {
                val image = if (candidateValid(record)) legacyImage(ctx, record) else null
                if (image == null) {
                    record.put("status", "FAILED").put("reason", "legacy_alert_evidence_missing_or_ambiguous")
                    SkinAlertState.save(ctx, key, record)
                    continue
                }
                enqueue(ctx, key, record, image.readBytes(), true)
                recovered++
            } catch (e: Exception) { android.util.Log.e("FBOT", "Cannot recover old skin alert", e) }
        }
        return recovered
    }

    /** Flush a bounded number of due alerts; callers run this on a worker thread, never the UI thread. */
    fun flushPending(ctx: Context, maxItems: Int = 2): Int {
        if (!draining.compareAndSet(false, true)) return 0
        try {
        recoverLegacy(ctx)
        var sent = 0
        var attempted = 0
        for ((key, record) in SkinAlertState.snapshot(ctx).sortedBy { it.second.optLong("nextAttemptAt") }) {
            if (attempted >= maxItems.coerceAtLeast(0)) break
            if (record.optInt("outboxVersion") !in 1..2 || record.optString("status") in listOf("SENT", "FAILED") ||
                record.optLong("leaseUntil") > System.currentTimeMillis() ||
                record.optLong("nextAttemptAt") > System.currentTimeMillis()) continue
            attempted++
            try { if (deliver(ctx, key, record) == Result.SENT) sent++ }
            catch (e: Exception) { android.util.Log.e("FBOT", "Skin alert remains pending after worker exception", e) }
        }
        return sent
        } finally { draining.set(false) }
    }

    /** These read-only status calls intentionally do not acquire the network worker's monitor. */
    fun pendingCount(ctx: Context): Int = SkinAlertState.snapshot(ctx).count {
        it.second.optString("status") !in listOf("SENT", "FAILED")
    }

    fun statusSummary(ctx: Context): String {
        val records = SkinAlertState.snapshot(ctx).map { it.second }
        val photos = records.count { it.optString("status") !in listOf("SENT", "FAILED") && it.optLong("messageId") > 0 }
        val texts = records.count { it.optString("status") !in listOf("SENT", "FAILED") && it.optLong("messageId") <= 0 }
        val failed = records.count { it.optString("status") == "FAILED" }
        return "Telegram: $texts cho thong bao, $photos cho anh, $failed loi"
    }
}
