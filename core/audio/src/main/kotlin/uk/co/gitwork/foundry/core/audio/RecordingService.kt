package uk.co.gitwork.foundry.core.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The app's Application implements this so the service can reach the single engine. */
interface CaptureEngineProvider {
    val captureEngine: CaptureEngine
    /** Activity the notification opens. */
    val captureActivityIntent: Intent
}

/**
 * Microphone foreground service (spec §10). Keeps capture running with the screen off
 * and the app in the background. Android shows its own privacy indicator; this service
 * adds an ongoing notification with Pause/Resume and Stop. It cannot be started covertly:
 * Android 14+ only allows a microphone FGS to start while the app is visible, and we only
 * start it from an explicit user action.
 */
class RecordingService : LifecycleService() {

    private val engine get() = (application as CaptureEngineProvider).captureEngine

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> lifecycleScope.launch { engine.stop(StopReason.USER) }
            ACTION_PAUSE -> engine.pause()
            ACTION_RESUME -> engine.resume()
            ACTION_BOOKMARK -> lifecycleScope.launch { engine.addBookmark() }
            else -> beginForeground()
        }
        return START_NOT_STICKY // never restart capture without the user
    }

    private fun beginForeground() {
        ensureChannel()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, build(null), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        lifecycleScope.launch {
            engine.status.collectLatest { s ->
                when (s) {
                    is CaptureStatus.Active -> {
                        val second = s.elapsedMs / 1000
                        val key = second * 4 + (if (s.paused) 1 else 0) + (if (s.silencedBySystem) 2 else 0)
                        if (key != lastNotifiedKey) { lastNotifiedKey = key; notify(build(s)) }
                    }
                    is CaptureStatus.Stopped, CaptureStatus.Idle -> {
                        ServiceCompat.stopForeground(this@RecordingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private var lastNotifiedKey = -1L
    private fun notify(n: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
    }

    private fun build(s: CaptureStatus.Active?): Notification {
        val provider = application as CaptureEngineProvider
        val open = PendingIntent.getActivity(this, 0, provider.captureActivityIntent, PendingIntent.FLAG_IMMUTABLE)
        val text = when {
            s == null -> "Starting…"
            s.silencedBySystem -> "Microphone in use by another app. Capturing silence."
            s.paused -> "Paused · ${formatElapsed(s.elapsedMs)}"
            else -> "Recording · ${formatElapsed(s.elapsedMs)}"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(s?.title ?: "Foundry capture")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, if (s?.paused == true) "Resume" else "Pause", action(if (s?.paused == true) ACTION_RESUME else ACTION_PAUSE, 1))
            .addAction(0, "Bookmark", action(ACTION_BOOKMARK, 3))
            .addAction(0, "Stop", action(ACTION_STOP, 2))
            .build()
    }

    private fun action(a: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, RecordingService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Foundry is recording"
                    setShowBadge(false)
                },
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "capture"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "uk.co.gitwork.foundry.capture.STOP"
        const val ACTION_PAUSE = "uk.co.gitwork.foundry.capture.PAUSE"
        const val ACTION_RESUME = "uk.co.gitwork.foundry.capture.RESUME"
        const val ACTION_BOOKMARK = "uk.co.gitwork.foundry.capture.BOOKMARK"

        /** Call only after [CaptureEngine.start] returned Started, from a user action. */
        fun startForeground(context: Context) {
            context.startForegroundService(Intent(context, RecordingService::class.java))
        }

        fun formatElapsed(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
    }
}
