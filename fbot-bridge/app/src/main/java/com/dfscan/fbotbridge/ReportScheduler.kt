package com.dfscan.fbotbridge

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

/**
 * Fires the daily skin report every day at 21:00 local time (Asia/Saigon on the
 * user's phone). Independent of the forge/skin wake alarms: a report must go out
 * even when nothing is due to craft.
 */
object ReportScheduler {

    const val ACTION_REPORT = "com.dfscan.fbotbridge.DAILY_REPORT"
    const val HOUR = 21

    /** Epoch ms of the next 21:00 (today if still ahead, otherwise tomorrow). */
    fun nextReportAt(now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, HOUR)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    fun scheduleNext(ctx: Context) {
        if (!AccountsStore.skinEnabled(ctx)) {
            cancel(ctx)
            return
        }
        val whenAt = nextReportAt()
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, 2001, Intent(ctx, ReportReceiver::class.java).setAction(ACTION_REPORT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val exact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else true
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, pi)
        val fmt = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US)
        android.util.Log.i("FBOT", "daily skin report scheduled at ${fmt.format(java.util.Date(whenAt))}")
    }

    fun cancel(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, 2001, Intent(ctx, ReportReceiver::class.java).setAction(ACTION_REPORT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }
}

/** Sends the daily report and re-arms itself for the next day. */
class ReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReportScheduler.ACTION_REPORT) return
        if (!AccountsStore.skinEnabled(context)) {
            ReportScheduler.cancel(context)
            return
        }
        android.util.Log.i("FBOT", "daily skin report fired")
        Thread {
            try {
                val text = SkinData.sendReport(context)
                android.util.Log.i("FBOT", "report sent:\n$text")
            } catch (t: Throwable) {
                android.util.Log.e("FBOT", "report failed", t)
            } finally {
                ReportScheduler.scheduleNext(context)
            }
        }.start()
    }
}
