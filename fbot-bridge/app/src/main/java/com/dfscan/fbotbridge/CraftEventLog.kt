package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Keeps craft transitions across engine restarts so delayed failures can be reviewed. */
object CraftEventLog {
    private const val RETENTION_MS = 84L * 24 * 60 * 60 * 1000
    private val dailyFile = Regex("\\d{4}-\\d{2}-\\d{2}\\.jsonl")
    private val dailyDirectory = Regex("\\d{4}-\\d{2}-\\d{2}")
    private var lastPrunedDay: String? = null

    /** Append operational fields only; account is the local label, never login credentials. */
    @Synchronized
    fun record(ctx: Context, event: String, account: String?, facility: String?, vararg fields: Pair<String, Any?>) {
        try {
            val now = System.currentTimeMillis()
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
            val directory = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "craft_events")
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create craft_events" }
            val details = JSONObject()
            for ((name, value) in fields) details.put(name, value ?: JSONObject.NULL)
            val entry = JSONObject()
                .put("schemaVersion", 1)
                .put("at", now)
                .put("localTime", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date(now)))
                .put("timezone", TimeZone.getDefault().id)
                .put("event", event)
                .put("account", account ?: JSONObject.NULL)
                .put("facility", facility ?: JSONObject.NULL)
                .put("details", details)
            File(directory, "$day.jsonl").appendText(entry.toString() + "\n", Charsets.UTF_8)
            prune(directory, day, now)
        } catch (e: Exception) {
            Log.w("FBOT", "Craft event log failed: $event", e)
        }
    }

    /** Save an observed frame without taking ownership of the caller's bitmap. */
    @Synchronized
    fun screenshot(ctx: Context, bitmap: Bitmap, attemptId: Long, label: String): String? {
        return try {
            val now = System.currentTimeMillis()
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
            val directory = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "craft_events")
            val imageDirectory = File(directory, day)
            check(imageDirectory.isDirectory || imageDirectory.mkdirs()) { "Cannot create craft image directory" }
            val name = "${attemptId}_${label.replace(Regex("[^A-Za-z0-9_-]"), "_")}.png"
            File(imageDirectory, name).outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Cannot encode craft screenshot" }
            }
            prune(directory, day, now)
            "craft_events/$day/$name"
        } catch (e: Exception) {
            Log.w("FBOT", "Craft screenshot failed: $label", e)
            null
        }
    }

    private fun prune(directory: File, day: String, now: Long) {
        if (lastPrunedDay == day) return
        for (file in directory.listFiles().orEmpty()) {
            val ownedLog = file.isFile && dailyFile.matches(file.name)
            val ownedImages = file.isDirectory && dailyDirectory.matches(file.name)
            if ((ownedLog || ownedImages) && file.lastModified() < now - RETENTION_MS) {
                val removed = if (ownedImages) file.deleteRecursively() else file.delete()
                if (!removed) Log.w("FBOT", "Cannot remove old craft evidence ${file.name}")
            }
        }
        lastPrunedDay = day
    }
}
