package uk.co.gitwork.foundry.os

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Step 15: an opt-in morning briefing. Once a day Foundry's assistant summarises what's due and
 * what changed; the phone shows it as a notification. Off by default; nothing runs until the
 * person turns it on in Settings → Assistant.
 */
class BriefingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as FoundryApplication).container
        container.refreshSyncConfigCache()
        if (!container.foundryReady) return Result.success()
        val reply = runCatching { container.osApi.briefing() }.getOrElse { return Result.retry() }
        if (reply.text.isNotBlank()) notify(applicationContext, reply.text)
        return Result.success()
    }

    companion object {
        private const val WORK = "foundry-briefing"
        private const val CHANNEL = "briefing"
        private const val PREFS = "assistant"
        private const val KEY = "briefing_on"

        fun isOn(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

        fun set(context: Context, on: Boolean, at: LocalTime = LocalTime.of(7, 30)) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
            val wm = WorkManager.getInstance(context)
            if (!on) { wm.cancelUniqueWork(WORK); return }
            val req = PeriodicWorkRequestBuilder<BriefingWorker>(Duration.ofDays(1))
                .setInitialDelay(delayUntil(at, LocalDateTime.now()))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        /** Time from [now] to the next [at]. Pure, so it is unit-tested. */
        fun delayUntil(at: LocalTime, now: LocalDateTime): Duration {
            var next = now.toLocalDate().atTime(at)
            if (!next.isAfter(now)) next = next.plusDays(1)
            return Duration.between(now, next)
        }

        private fun notify(context: Context, text: String) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                android.os.Build.VERSION.SDK_INT >= 33) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Morning briefing", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_ASSISTANT).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Your briefing")
                .setContentText(text.lineSequence().first().take(120))
                .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(2000)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(2001, n)
        }
    }
}
