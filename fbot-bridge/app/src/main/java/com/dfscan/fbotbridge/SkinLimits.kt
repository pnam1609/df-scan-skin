package com.dfscan.fbotbridge

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Price thresholds come only from skin_limits.json, keyed by stable weapon code. */
object SkinLimits {
    private const val FILE_NAME = "skin_limits.json"
    private val grades = listOf("S", "A", "B", "C")

    data class Limit(val alert: Map<String, Int>, val report: Int) {
        fun alertFor(grade: String): Int? = alert[grade.trim().uppercase(Locale.ROOT)]
        val maxAlert: Int get() = alert.values.max()
        val readLimit: Int get() = maxOf(report, maxAlert)
        fun isAlertEligible(price: Int, grade: String): Boolean = alertFor(grade)?.let { price < it } ?: false
    }

    data class TierIvLimit(val alert: Map<String, Int>, val report: Map<String, Int>) {
        fun alertFor(grade: String): Int? = alert[grade.trim().uppercase(Locale.ROOT)]
        fun reportFor(grade: String): Int? = report[grade.trim().uppercase(Locale.ROOT)]
        val maxReadPrice: Int get() = maxOf(alert.values.maxOrNull() ?: 0, report.values.maxOrNull() ?: 0)
    }

    private val defaultTierIvLimit = TierIvLimit(
        mapOf("S" to 300, "A" to 280, "B" to 250),
        grades.associateWith { 400 }
    )

    class Snapshot internal constructor(
        val defaults: Limit,
        val skins: Map<String, Limit>,
        val tierIvDefaults: TierIvLimit,
        val tierIvSkins: Map<String, TierIvLimit>
    ) {
        /** Numeric template ids use their existing name; stable codes identify themselves. */
        fun forSkin(key: String, legacyName: String? = null): Limit {
            val name = if (key.toIntOrNull() != null) legacyName ?: key else key
            return skins[SkinLimits.normalize(name)] ?: defaults
        }

        fun forTierIvSkin(key: String): TierIvLimit =
            tierIvSkins[key.trim().lowercase(Locale.ROOT)] ?: tierIvDefaults
    }

    private fun normalize(name: String): String = when (val code = name.trim().uppercase(Locale.ROOT).replace(" ", "").replace("-", "")) {
        "QBZ", "QBZ951" -> "QBZ95"
        else -> code
    }

    private fun configFile(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, FILE_NAME)

    private fun readJson(ctx: Context): JSONObject {
        val file = configFile(ctx)
        return try {
            val text = if (file.exists()) file.readText(Charsets.UTF_8)
            else ctx.assets.open(FILE_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(text.removePrefix("\uFEFF"))
            if (!json.has("tierIV") && file.exists()) {
                val bundled = ctx.assets.open(FILE_NAME).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
                bundled.optJSONObject("tierIV")?.let { json.put("tierIV", it) }
            }
            json
        } catch (e: Exception) {
            throw IllegalArgumentException("Khong doc duoc $FILE_NAME: ${e.message}", e)
        }
    }

    private fun amount(number: Any?, label: String): Int {
        require(number is Int || number is Long) { "$label phai la so nguyen duong, vi du 3500" }
        val integer = (number as Number).toLong()
        require(integer in 1L..Int.MAX_VALUE.toLong()) { "$label phai tu 1 den ${Int.MAX_VALUE}" }
        return integer.toInt()
    }

    private fun readLimit(value: JSONObject, label: String, version: Int): Limit {
        val alert = if (version == 1) {
            val shared = amount(value.opt("alert"), "$label.alert")
            grades.associateWith { shared }
        } else {
            val values = value.optJSONObject("alert")
            require(values != null) { "$label.alert phai la object gom S/A/B/C" }
            require(values.keys().asSequence().all { it in grades }) { "$label.alert chi ho tro S/A/B/C" }
            grades.associateWith { grade -> amount(values.opt(grade), "$label.alert.$grade") }
        }
        return Limit(alert, amount(value.opt("report"), "$label.report"))
    }

    private fun readTierIvLimit(value: JSONObject, label: String): TierIvLimit {
        val alertValues = value.optJSONObject("alert")
            ?: throw IllegalArgumentException("$label.alert phai la object S/A/B")
        require(alertValues.keys().asSequence().all { it in grades }) { "$label.alert chi ho tro S/A/B/C" }
        val alert = alertValues.keys().asSequence().associateWith { grade ->
            amount(alertValues.opt(grade), "$label.alert.$grade")
        }
        val reportValues = value.optJSONObject("report")
            ?: throw IllegalArgumentException("$label.report phai la object S/A/B/C")
        require(reportValues.keys().asSequence().toSet() == grades.toSet()) { "$label.report phai co du S/A/B/C" }
        val report = grades.associateWith { grade -> amount(reportValues.opt(grade), "$label.report.$grade") }
        return TierIvLimit(alert, report)
    }

    private fun parse(json: JSONObject): Snapshot {
        val rawVersion = json.opt("version")
        require(rawVersion is Int || rawVersion is Long) { "$FILE_NAME: version phai bang 1 hoac 2" }
        val version = (rawVersion as Number).toLong()
        require(version == 1L || version == 2L) { "$FILE_NAME: version phai bang 1 hoac 2" }
        val defaults = readLimit(json.getJSONObject("defaults"), "defaults", version.toInt())
        val values = json.getJSONObject("skins")
        val skins = linkedMapOf<String, Limit>()
        for (name in values.keys()) {
            val code = normalize(name)
            require(code.isNotBlank() && code !in skins) { "$FILE_NAME: ma sung rong hoac trung: $name" }
            skins[code] = readLimit(values.getJSONObject(name), "skins.$name", version.toInt())
        }
        require(skins.isNotEmpty()) { "$FILE_NAME: skins khong duoc rong" }
        val tierIv = json.optJSONObject("tierIV")
        val tierIvDefaults = tierIv?.optJSONObject("defaults")?.let { readTierIvLimit(it, "tierIV.defaults") }
            ?: defaultTierIvLimit
        val tierIvValues = tierIv?.optJSONObject("skins")
        val tierIvSkins = linkedMapOf<String, TierIvLimit>()
        if (tierIvValues != null) for (name in tierIvValues.keys()) {
            val key = name.trim().lowercase(Locale.ROOT)
            require(key.matches(Regex("[a-z0-9_]+")) && key !in tierIvSkins) {
                "$FILE_NAME: Tier IV ma skin khong hop le hoac bi trung: $name"
            }
            tierIvSkins[key] = readTierIvLimit(tierIvValues.getJSONObject(name), "tierIV.skins.$name")
        }
        return Snapshot(defaults, skins, tierIvDefaults, tierIvSkins)
    }

    /** Read a complete version so edits cannot mix alert/report values within one listing or report. */
    fun snapshot(ctx: Context): Snapshot = parse(readJson(ctx))

    fun forSkin(ctx: Context, skinKey: String): Limit = snapshot(ctx).forSkin(
        skinKey, if (skinKey.toIntOrNull() != null) SkinData.names(ctx)[skinKey] else null
    )

    fun alert(ctx: Context, skinKey: String, grade: String): Int? = forSkin(ctx, skinKey).alertFor(grade)
    fun report(ctx: Context, skinKey: String): Int = forSkin(ctx, skinKey).report
    fun tierIv(ctx: Context, skinKey: String): TierIvLimit = snapshot(ctx).forTierIvSkin(skinKey)

    private fun toJson(limit: Limit): JSONObject = JSONObject()
        .put("alert", JSONObject(limit.alert)).put("report", limit.report)

    private fun toJson(limit: TierIvLimit): JSONObject = JSONObject()
        .put("alert", JSONObject(limit.alert)).put("report", JSONObject(limit.report))

    /** A grade updates only its alert; the scalar compatibility call applies the alert to every grade. */
    fun setByName(ctx: Context, name: String, alert: Int, report: Int, grade: String? = null) {
        require(alert > 0 && report > 0) { "alert/report phai la so nguyen duong" }
        val config = snapshot(ctx)
        val code = normalize(name)
        require(code.isNotBlank()) { "Can ma sung" }
        val selectedGrade = grade?.trim()?.uppercase(Locale.ROOT)
        require(selectedGrade == null || selectedGrade in grades) { "grade phai la S/A/B/C" }
        val alerts = config.forSkin(code).alert.toMutableMap()
        if (selectedGrade == null) for (item in grades) alerts[item] = alert
        else alerts[selectedGrade] = alert
        val values = JSONObject()
        for ((key, limit) in config.skins) values.put(key, toJson(limit))
        values.put(code, toJson(Limit(alerts, report)))
        val tierIvSkins = JSONObject()
        for ((key, limit) in config.tierIvSkins) tierIvSkins.put(key, toJson(limit))
        val tierIv = JSONObject().put("defaults", toJson(config.tierIvDefaults)).put("skins", tierIvSkins)
        val json = JSONObject().put("version", 2).put("defaults", toJson(config.defaults))
            .put("skins", values).put("tierIV", tierIv)
        parse(json)
        val target = configFile(ctx)
        target.parentFile?.mkdirs()
        val pending = File(target.parentFile, "$FILE_NAME.tmp")
        pending.writeText(json.toString(2), Charsets.UTF_8)
        check(pending.renameTo(target)) { "Khong luu duoc $FILE_NAME" }
    }

    fun describe(ctx: Context): String {
        val config = snapshot(ctx)
        val source = if (configFile(ctx).exists()) configFile(ctx).absolutePath else "assets/$FILE_NAME"
        fun line(limit: Limit): String = grades.joinToString(" ") { "$it=${SkinData.money(limit.alert.getValue(it))}" } +
            " report=${SkinData.money(limit.report)}"
        val sb = StringBuilder("nguong tu $source:\n")
        for ((code, limit) in config.skins) sb.append("$code alert ${line(limit)}\n")
        sb.append("-- mac dinh --\nalert ${line(config.defaults)}")
        return sb.toString()
    }
}
