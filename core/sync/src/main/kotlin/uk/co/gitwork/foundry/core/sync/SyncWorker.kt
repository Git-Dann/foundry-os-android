package uk.co.gitwork.foundry.core.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** The Application implements this so WorkManager's default factory can reach dependencies. */
interface SyncDependencies {
    val outboxProcessor: OutboxProcessor
    val syncSettings: SyncSettings
}

/**
 * Background sync. Runs only with network (unmetered if Wi-Fi-only), battery not low and
 * storage not low. Each run drains what is due, then schedules itself for the next due
 * time (backoff or poll interval). Manual "Sync now" enqueues the same unique work.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val deps = applicationContext as SyncDependencies
        val config = deps.syncSettings.current()
        if (!config.isConfigured) return Result.success() // stays QUEUED; UI explains why
        var rounds = 0
        while (rounds++ < MAX_ROUNDS_PER_RUN && deps.outboxProcessor.runOnce() > 0) { /* drain */ }
        deps.outboxProcessor.fileClients()
        deps.outboxProcessor.nextDueAt()?.let { next ->
            val delay = (next - System.currentTimeMillis()).coerceAtLeast(0)
            // APPEND_OR_REPLACE: chain after this run. REPLACE here would cancel the worker that is running it.
            SyncScheduler.schedule(applicationContext, config.wifiOnly, delay, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        return Result.success()
    }

    private companion object { const val MAX_ROUNDS_PER_RUN = 20 }
}

object SyncScheduler {
    private const val UNIQUE = "foundry-sync"

    /** [policy]: KEEP for opportunistic triggers, REPLACE for an explicit "Sync now". */
    fun schedule(context: Context, wifiOnly: Boolean, delayMs: Long = 0, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE,
            policy,
            request,
        )
    }
}
