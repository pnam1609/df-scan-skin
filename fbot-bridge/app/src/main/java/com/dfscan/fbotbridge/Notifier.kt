package com.dfscan.fbotbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * Status notifications. The important one is [serviceOff]: MIUI can kill the
 * accessibility service while the app itself keeps receiving alarms, which makes
 * the bot look "alive" but unable to touch the screen (observed 2026-11-05:
 * 5 hours idle, only "service OFF" retries in the log). A notification is the
 * only channel that reaches the user in that state.
 */
object Notifier {

    private const val CH_ID = "fbot_status"
    private const val ID_SERVICE_OFF = 4101

    private fun channel(ctx: Context): NotificationManager {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(CH_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CH_ID, "Fbot status", NotificationManager.IMPORTANCE_HIGH)
                        .apply { description = "Bot paused / needs attention" }
                )
            }
        }
        return nm
    }

    /** Persistent-looking alert: accessibility off, bot cannot act. */
    fun serviceOff(ctx: Context) {
        try {
            val nm = channel(ctx)
            val open = PendingIntent.getActivity(
                ctx, 11,
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(ctx, CH_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(ctx)
            }
            val builder = n
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Fbot đang DỪNG: Accessibility bị tắt")
                .setContentText("Bật lại Accessibility cho Fbot Bridge để bot đúc đồ / quét skin tiếp tục.")
                .setStyle(Notification.BigTextStyle().bigText(
                    "Android/MIUI đã tắt hoặc kill AccessibilityService. " +
                        "Bấm vào để mở Cài đặt trợ năng và bật lại 'Fbot Bridge'. " +
                        "Bot vẫn giữ báo thức nên sẽ tự chạy tiếp ngay khi service được bật."
                ))
                .setPriority(Notification.PRIORITY_HIGH)
                .setOngoing(true)
                .setContentIntent(open)
            nm.notify(ID_SERVICE_OFF, builder.build())
        } catch (e: Exception) {
            android.util.Log.e("FBOT", "notify fail", e)
        }
    }

    fun clearServiceOff(ctx: Context) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(ID_SERVICE_OFF)
        } catch (e: Exception) {
        }
    }

    /** Short info notification (e.g. skin alert sent while the screen is off). */
    fun info(ctx: Context, title: String, text: String) {
        try {
            val nm = channel(ctx)
            val n = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(ctx, CH_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(ctx)
            }
            nm.notify(
                (System.currentTimeMillis() % 100000).toInt(),
                n.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title).setContentText(text)
                    .setAutoCancel(true).build()
            )
        } catch (e: Exception) {
        }
    }
}
