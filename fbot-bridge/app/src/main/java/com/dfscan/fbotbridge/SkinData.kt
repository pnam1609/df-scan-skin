package com.dfscan.fbotbridge

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Daily ledger for Tier V and Tier IV skin findings + the 21:00 Telegram report.
 *
 * Current JSON thresholds partition each observed listing into Alert or Reporting.
 * Tier IV findings are grouped by gun and collection so repeated skin names stay distinct.
 */
object SkinData {

    private const val PREFS = "fbot_accounts"
    private const val LEDGER = "skin_ledger.jsonl"
    private const val TIER_IV_LEDGER = "skin_tier_iv_ledger.jsonl"
    private val tierIvReportLimits = mapOf("S" to 400, "A" to 400, "B" to 400, "C" to 400)
    private val tierIvAlertLimits = mapOf("S" to 300, "A" to 280, "B" to 250)
    const val ALERT_PRICE = 4000
    const val REPORT_PRICE = 8000

    data class Entry(val ts: Long, val acc: String, val key: String, val name: String, val price: Int, val grade: String, val occurrenceId: String = "")

    private fun ledgerFile(ctx: Context) = File(ctx.filesDir, LEDGER)

    private fun nameOf(ctx: Context, key: String): String {
        val fallback = if (key.toIntOrNull() == null) key else "Skin #$key"
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("skin_names", "{}") ?: "{}"
        return try {
            JSONObject(raw).optString(key, fallback)
        } catch (e: Exception) {
            fallback
        }
    }

    fun setName(ctx: Context, key: String, name: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val o = try { JSONObject(p.getString("skin_names", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        o.put(key, name)
        p.edit().putString("skin_names", o.toString()).commit()
    }

    fun names(ctx: Context): Map<String, String> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("skin_names", "{}") ?: "{}"
        val out = mutableMapOf<String, String>()
        try {
            val o = JSONObject(raw)
            for (k in o.keys()) out[k] = o.optString(k, k)
        } catch (e: Exception) {
        }
        return out
    }

    /** Append each observed listing; only an explicitly repeated scan/cell occurrence is suppressed. */
    @Synchronized
    fun append(
        ctx: Context, acc: String, key: String, price: Int, grade: String = "?",
        limit: Int = SkinLimits.report(ctx, key), occurrenceId: String = ""
    ) {
        if (price >= limit || price <= 0) return
        appendEntry(ledgerFile(ctx), acc, key, price, grade, occurrenceId)
    }

    fun tierIvReportLimit(grade: String): Int? = tierIvReportLimits[grade]

    fun tierIvAlertLimit(grade: String): Int? = tierIvAlertLimits[grade]

    /** Record Tier IV observations below the caller's recording cap (report or alert threshold). */
    @Synchronized
    fun appendTierIv(ctx: Context, acc: String, name: String, price: Int, grade: String, occurrenceId: String,
        identity: String = name, reportLimit: Int? = tierIvReportLimit(grade)) {
        val limit = reportLimit ?: return
        if (price <= 0 || price >= limit || name.isBlank() || identity.isBlank()) return
        appendEntry(File(ctx.filesDir, TIER_IV_LEDGER), acc, identity.trim(), price, grade, occurrenceId, name.trim())
    }

    private fun appendEntry(file: File, acc: String, key: String, price: Int, grade: String, occurrenceId: String,
        displayName: String? = null) {
        try {
            if (occurrenceId.isNotBlank() && file.exists() && file.useLines { lines -> lines.any { line ->
                try { JSONObject(line).optString("occurrenceId") == occurrenceId } catch (e: Exception) { false }
            } }) return
            val o = JSONObject().put("ts", System.currentTimeMillis()).put("acc", acc)
                .put("key", key).put("price", price).put("grade", grade).put("occurrenceId", occurrenceId)
            if (displayName != null) o.put("displayName", displayName)
            file.appendText(o.toString() + "\n")
        } catch (e: Exception) {
            android.util.Log.e("FBOT", "ledger append", e)
        }
    }

    /** Entries whose local date == the day of [dayMs]. */
    fun entriesForDay(ctx: Context, dayMs: Long): List<Entry> =
        entriesForDay(ledgerFile(ctx), dayMs) { nameOf(ctx, it) }

    private fun entriesForDay(file: File, dayMs: Long, displayName: (String) -> String): List<Entry> {
        if (!file.exists()) return emptyList()
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val want = fmt.format(Date(dayMs))
        val out = mutableListOf<Entry>()
        try {
            file.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                try {
                    val o = JSONObject(line)
                    val ts = o.optLong("ts")
                    if (fmt.format(Date(ts)) != want) return@forEachLine
                    val key = o.optString("key")
                    out.add(Entry(ts, o.optString("acc"), key, displayName(o.optString("displayName", key)), o.optInt("price"),
                        o.optString("grade", "?"), o.optString("occurrenceId", "")))
                } catch (e: Exception) {
                }
            }
        } catch (e: Exception) {
        }
        return out
    }

    /** Delivery failures are independent of the normal report-price threshold and keep exact prices. */
    private fun appendDeliveryStatus(dayMs: Long, cutoffMs: Long, report: StringBuilder,
        states: List<Pair<String, JSONObject>>) {
        val start = Calendar.getInstance().apply {
            timeInMillis = dayMs
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dayStart = start.timeInMillis
        val dayEnd = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
        val previousReport = (start.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, -1); set(Calendar.HOUR_OF_DAY, 21)
        }.timeInMillis
        val time = SimpleDateFormat("HH:mm:ss dd/MM", Locale.US)
        val records = states.map { it.second }.filter {
            val captured = it.optLong("capturedAt")
            val failedAt = it.optLong("failedAt").takeIf { value -> value > 0 }
                ?: it.optLong("updatedAt").takeIf { value -> value > 0 } ?: captured
            captured > 0 && captured <= cutoffMs && captured < dayEnd && it.optString("status") != "SENT" &&
                (it.optString("status") != "FAILED" || captured >= dayStart || failedAt in previousReport until dayEnd)
        }.sortedWith(compareBy<JSONObject> { if (it.optString("status") == "FAILED") 0 else 1 }
            .thenBy { it.optLong("capturedAt") })
        if (records.isEmpty()) return
        report.append("Alert delivery (pending + recent failures): ").append(records.count { it.optString("status") == "FAILED" })
            .append(" failed, ").append(records.count { it.optString("status") != "FAILED" }).append(" pending\n")
        for (record in records) {
            val failed = record.optString("status") == "FAILED"
            val photo = record.optLong("messageId") > 0
            val unconfirmed = failed && !photo && record.optString("lastOutcome") == "UNCERTAIN"
            val line = buildString {
                append(if (failed) "❌ " else "⏳ ")
                append(if (photo) "PHOTO" else "ALERT")
                append(if (unconfirmed) " UNCONFIRMED " else if (failed) " FAILED " else " PENDING ")
                append(record.optString("displayName", record.optString("code", "?"))); append(" · ")
                append(record.optString("gradeLabel", "Elite")); append(' ')
                append(record.optString("grade", "?")); append(" · gia ")
                append(record.optInt("price")); append(" · acc=")
                append(record.optString("account", "?")); append(" · ")
                append(time.format(Date(record.optLong("capturedAt")))); append("\n")
                if (record.optInt("outboxVersion") > 0) {
                    append("retry="); append(record.optInt("retryCount")); append("/5 text=")
                    append(record.optInt("textAttempts")); append(" photo=")
                    append(record.optInt("photoAttempts"))
                } else {
                    append("legacy attempts="); append(record.optInt("attempts"))
                }
                if (photo) append(" · text delivered")
                append(" · reason=")
                append(record.optString("reason", record.optString("status"))
                    .replace('\n', ' ').replace('\r', ' ').take(120))
                append("\n")
            }
            report.append(line)
        }
        report.append("\n")
    }

    private data class ReportListing(val entry: Entry, val tierIv: Boolean)

    private fun reportListings(ctx: Context, dayMs: Long, cutoffMs: Long,
        states: List<Pair<String, JSONObject>>): List<ReportListing> {
        val listings = entriesForDay(ctx, dayMs).map { ReportListing(it, false) }.toMutableList()
        listings.addAll(entriesForDay(File(ctx.filesDir, TIER_IV_LEDGER), dayMs) { it }
            .map { ReportListing(it, true) })
        listings.removeAll { it.entry.ts > cutoffMs }
        val occurrences = mutableSetOf<String>()
        listings.removeAll { it.entry.occurrenceId.isNotBlank() && !occurrences.add(it.entry.occurrenceId) }
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val wantedDay = date.format(Date(dayMs))
        // Older ledgers recorded only report-eligible listings. Retained alert candidates
        // fill that gap using the exact scan/cell identity, never a gun/grade/price match.
        for ((alertKey, record) in states) {
            val captured = record.optLong("capturedAt")
            val code = record.optString("code")
            val price = record.optInt("price")
            if (captured <= 0 || captured > cutoffMs || date.format(Date(captured)) != wantedDay ||
                code.isBlank() || price <= 0) continue
            val tierIv = record.optString("gradeLabel") == "Condition"
            val runId = record.optLong("runId")
            val cellId = record.optString("cellId")
            val occurrence = if (tierIv && runId > 0 && cellId.isNotBlank()) "$runId|IV|$code|$cellId" else alertKey
            if (!occurrences.add(occurrence)) continue
            listings.add(ReportListing(Entry(captured, record.optString("account"), code,
                if (tierIv) record.optString("displayName", code) else nameOf(ctx, code), price,
                record.optString("grade", "?"), occurrence), tierIv))
        }
        return listings
    }

    private fun appendReportSection(report: StringBuilder, title: String, listings: List<ReportListing>) {
        report.append(title).append(" — ").append(listings.size).append(" listing\n")
        if (listings.isEmpty()) {
            report.append("Khong co listing.\n\n")
            return
        }
        val userOrder = listOf("k437", "mk4", "akm", "kc17", "mp7", "m250", "as val", "m7", "ci-19",
            "aug", "k416", "qbz95", "scar-h", "vector", "m4a1")
        val gradeOrder = listOf("S", "A", "B", "C", "D")
        var number = 0
        for (tierIv in listOf(false, true)) {
            val entries = listings.filter { it.tierIv == tierIv }.map { it.entry }
            if (entries.isEmpty()) continue
            report.append(if (tierIv) "SKIN BAC IV" else "SKIN ELITE BAC V")
                .append(" — ").append(entries.size).append(" listing\n")
            // Tier V legacy template aliases share a name; Tier IV uses gun+collection identity.
            val groups = entries.groupBy { if (tierIv) it.key else it.name.trim().uppercase(Locale.ROOT) }.values.toList()
            val ordered = if (tierIv) groups else groups.sortedBy { group ->
                userOrder.indexOf(group.first().name.trim().lowercase(Locale.ROOT)).takeIf { it >= 0 } ?: 99
            }
            for (group in ordered) {
                number++
                report.append("\n").append(number).append(". ").append(group.first().name)
                    .append(" - ").append(group.size).append(" listing\n")
                val grades = group.groupBy { it.grade.trim().uppercase(Locale.ROOT) }.entries.sortedBy {
                    gradeOrder.indexOf(it.key).takeIf { index -> index >= 0 } ?: 99
                }
                for ((grade, observations) in grades) {
                    val prices = observations.groupingBy { it.price }.eachCount().toSortedMap().entries.joinToString(", ") {
                        val price = if (tierIv) it.key.toString() else kfmt(it.key)
                        if (it.value == 1) price else "$price ×${it.value}"
                    }
                    val label = when {
                        grade == "?" || grade.startsWith("#") || grade.toIntOrNull() != null -> ""
                        tierIv -> "Condition $grade: "
                        else -> "Elite $grade: "
                    }
                    report.append("   • ").append(label).append(prices).append("\n")
                }
            }
            report.append("\n")
        }
    }

    /** Full report using current JSON thresholds, restricted to observations at or before [cutoffMs]. */
    fun buildReport(ctx: Context, dayMs: Long = System.currentTimeMillis(), cutoffMs: Long = System.currentTimeMillis()): String {
        val config = try { SkinLimits.snapshot(ctx) } catch (e: Exception) {
            return "Loi cau hinh skin_limits.json: ${e.message}"
        }
        var stateError: String? = null
        val states = try { SkinAlertState.snapshot(ctx) } catch (e: Exception) {
            stateError = e.javaClass.simpleName
            emptyList()
        }
        val listings = reportListings(ctx, dayMs, cutoffMs, states).filter { it.entry.price > 0 }
        fun isAlert(listing: ReportListing): Boolean = listing.entry.let { entry ->
            val threshold = if (listing.tierIv) config.forTierIvSkin(entry.key).alertFor(entry.grade)
                else config.forSkin(entry.key, entry.name).alertFor(entry.grade)
            threshold?.let { entry.price < it } == true
        }
        fun isReport(listing: ReportListing): Boolean = listing.entry.let { entry ->
            val threshold = if (listing.tierIv) config.forTierIvSkin(entry.key).reportFor(entry.grade)
                else config.forSkin(entry.key, entry.name).report
            threshold?.let { entry.price < it } == true
        }
        val (alerts, remaining) = listings.partition { isAlert(it) }
        val reporting = remaining.filter { isReport(it) }
        val sb = StringBuilder("DAILY SKIN — ${SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date(dayMs))}\n")
        sb.append("Du lieu den ").append(SimpleDateFormat("HH:mm:ss dd/MM", Locale.US).format(Date(cutoffMs))).append("\n")
        sb.append("Tong: ").append(alerts.size + reporting.size).append(" listing\n\n")
        if (stateError != null) sb.append("❌ ALERT STATUS UNAVAILABLE: ").append(stateError).append("\n\n")
        appendDeliveryStatus(dayMs, cutoffMs, sb, states)
        appendReportSection(sb, "ALERT", alerts)
        appendReportSection(sb, "REPORTING", reporting)
        return sb.toString().trimEnd()
    }

    /** 7000 -> "7k", 5200 -> "5.2k" */
    fun kfmt(v: Int): String {
        if (v < 1000) return v.toString()
        val k = v / 1000.0
        val s = if (k == k.toInt().toDouble()) k.toInt().toString() else "%.1f".format(k)
        return s + "k"
    }

    /** 7500 -> "7,500" (thresholds read better with separators) */
    fun money(v: Int): String = num(v)

    private fun num(v: Int): String {
        val s = v.toString()
        val sb = StringBuilder()
        for ((i, c) in s.withIndex()) {
            if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
            sb.append(c)
        }
        return sb.toString()
    }

    private fun reportParts(text: String): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + 3850, text.length)
            if (end < text.length) {
                val groupEnd = text.lastIndexOf("\n\n", end - 1)
                val lineEnd = text.lastIndexOf('\n', end - 1)
                end = when {
                    groupEnd > start -> groupEnd + 2
                    lineEnd > start -> lineEnd + 1
                    Character.isHighSurrogate(text[end - 1]) -> end - 1
                    else -> end
                }
            }
            parts.add(text.substring(start, end))
            start = end
        }
        return parts
    }

    /** Send every part in order, preserving the full text and the failed part number on failure. */
    fun sendReport(ctx: Context, dayMs: Long = System.currentTimeMillis(), cutoffMs: Long = System.currentTimeMillis()): String {
        val text = buildReport(ctx, dayMs, cutoffMs)
        val parts = reportParts(text)
        for ((index, part) in parts.withIndex()) {
            val message = if (parts.size == 1) part else "DAILY SKIN ${index + 1}/${parts.size}\n\n$part"
            if (!Telegram.sendMessage(ctx, message)) return "gui that bai phan ${index + 1}/${parts.size}; da gui $index phan\n$text"
        }
        return text
    }
}
