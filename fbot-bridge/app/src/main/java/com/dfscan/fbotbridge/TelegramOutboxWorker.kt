package com.dfscan.fbotbridge

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.PowerManager
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/** Retries durable Telegram deliveries independently of the game and the USB bridge. */
object TelegramOutboxWorker {
    private const val JOB_ID = 2407
    private const val MIN_DELAY_MS = 60_000L
    private const val MAX_ITEMS_PER_VISIT = 20
    private const val VISIT_BUDGET_MS = 4 * 60_000L
    private const val PLANNED_AT = "planned_at"
    private val running = AtomicBoolean(false)
    private val kickRequested = AtomicBoolean(false)

    /** Persist a network-constrained retry without postponing an already earlier scheduled visit. */
    @Synchronized
    fun schedule(ctx: Context) {
        try {
            val scheduler = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val pending = SkinAlertState.snapshot(ctx).map { it.second }.filter {
                it.optString("status") !in listOf("SENT", "FAILED")
            }
            if (pending.isEmpty()) {
                scheduler.cancel(JOB_ID)
                return
            }
            val now = System.currentTimeMillis()
            val due = pending.minOf { maxOf(it.optLong("nextAttemptAt"), it.optLong("leaseUntil")) }
            val plannedAt = maxOf(now + MIN_DELAY_MS, due)
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null && existing.extras.getLong(PLANNED_AT, Long.MAX_VALUE) <= plannedAt) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, TelegramOutboxJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(plannedAt - now)
                .setPersisted(true)
                .setExtras(PersistableBundle().apply { putLong(PLANNED_AT, plannedAt) })
                .build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) Log.w("FBOT", "Cannot schedule Telegram outbox retry")
        } catch (e: Exception) {
            Log.e("FBOT", "Cannot plan Telegram outbox retry", e)
        }
    }

    /** Start one bounded worker after service/UI recovery; no game navigation is performed. */
    fun kick(ctx: Context) {
        kickRequested.set(true)
        schedule(ctx)
        start(ctx.applicationContext) { finishVisit(ctx.applicationContext) }
    }

    /** A completed visit replaces its former job, including an earlier lease/backoff reservation. */
    @Synchronized
    internal fun reschedule(ctx: Context) {
        try {
            (ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(JOB_ID)
        } catch (e: Exception) { Log.w("FBOT", "Cannot replace Telegram outbox retry", e) }
        schedule(ctx)
    }

    /** A candidate queued while a visit finishes receives a fresh immediate visit. */
    internal fun finishVisit(ctx: Context) {
        reschedule(ctx)
        if (kickRequested.getAndSet(false)) kick(ctx)
    }

    private fun hasDuePending(ctx: Context): Boolean {
        val now = System.currentTimeMillis()
        return SkinAlertState.snapshot(ctx).any {
            it.second.optString("status") !in listOf("SENT", "FAILED") &&
                maxOf(it.second.optLong("nextAttemptAt"), it.second.optLong("leaseUntil")) <= now
        }
    }

    /** Returns whether a worker was started; completion always runs on the main thread. */
    internal fun start(ctx: Context, completed: () -> Unit): Boolean {
        if (!running.compareAndSet(false, true)) return false
        Thread({
            var wakeLock: PowerManager.WakeLock? = null
            try {
                kickRequested.set(false)
                val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FBOT:telegram-outbox")
                    .apply { acquire(10 * 60_000L) }
                val started = System.nanoTime()
                var visited = 0
                var sent = 0
                while (visited < MAX_ITEMS_PER_VISIT &&
                    (System.nanoTime() - started) / 1_000_000L < VISIT_BUDGET_MS && hasDuePending(ctx)) {
                    sent += SkinAlertDelivery.flushPending(ctx, maxItems = 1)
                    visited++
                }
                Log.i("FBOT", "Telegram outbox visit completed=$sent visited=$visited pending=${SkinAlertDelivery.pendingCount(ctx)}")
            } catch (e: Exception) {
                Log.e("FBOT", "Telegram outbox visit failed; durable entries retained", e)
            } finally {
                try { if (wakeLock?.isHeld == true) wakeLock.release() } catch (_: Exception) {}
                running.set(false)
                Handler(Looper.getMainLooper()).post(completed)
            }
        }, "telegram-outbox").start()
        return true
    }
}

/** Android restarts this persisted, network-constrained job after process death or reboot. */
class TelegramOutboxJobService : JobService() {
    private var generation = 0

    override fun onStartJob(params: JobParameters): Boolean {
        val startedGeneration = ++generation
        val started = TelegramOutboxWorker.start(applicationContext) {
            if (startedGeneration == generation) jobFinished(params, false)
            TelegramOutboxWorker.finishVisit(applicationContext)
        }
        if (!started) {
            // Finish asynchronously so Android applies its job backoff after this callback returns.
            Handler(Looper.getMainLooper()).post { jobFinished(params, true) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        generation++
        // An interrupted HTTP request keeps its persisted lease; the next visit resumes after it expires.
        return true
    }
}
