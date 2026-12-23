package uk.co.gitwork.foundry.os

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * Notifications without Google: UnifiedPush through whatever distributor is installed (ntfy, a
 * self-hosted one…). Foundry encrypts each message for this app (WebPush); the connector
 * decrypts it. Messages carry a type, an id and a title, never transcript text.
 */
object FoundryPush {
    private const val PREFS = "push"
    private const val ON = "on"
    private const val ENDPOINT = "endpoint"

    fun isOn(context: Context) = prefs(context).getBoolean(ON, false)
    fun distributors(context: Context): List<String> = UnifiedPush.getDistributors(context)

    /** Picks the current or default distributor and registers. False when none is installed. */
    suspend fun enable(context: Context, container: AppContainer, onResult: (Boolean) -> Unit) {
        val vapid = runCatching { container.osApi.pushConfig().vapidPublicKey }.getOrNull()
        UnifiedPush.tryUseCurrentOrDefaultDistributor(context) { ok ->
            if (ok) {
                prefs(context).edit().putBoolean(ON, true).apply()
                UnifiedPush.register(context, messageForDistributor = "Foundry", vapid = vapid)
            }
            onResult(ok)
        }
    }

    suspend fun disable(context: Context, container: AppContainer) {
        prefs(context).getString(ENDPOINT, null)?.let { runCatching { container.osApi.unregisterPush(it) } }
        UnifiedPush.unregister(context)
        prefs(context).edit().clear().apply()
    }

    internal fun saveEndpoint(context: Context, url: String?) = prefs(context).edit().putString(ENDPOINT, url).apply()
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class Message(val type: String, val id: String, val title: String = "")

    /** Pure: what to show for a message, or null to ignore it. Unit-tested. */
    fun parse(bytes: ByteArray): Message? = runCatching {
        val o = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        Message(str("type") ?: return null, str("id") ?: return null, str("title").orEmpty())
    }.getOrNull()?.takeIf { it.type == "meeting_ready" || it.type == "approval_needed" }

    fun show(context: Context, m: Message) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Foundry updates", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val (title, action) = when (m.type) {
            "approval_needed" -> "A machine is waiting for your OK" to MainActivity.ACTION_OPEN_AGENTS
            TRANSCRIPT_READY -> "Transcript ready" to MainActivity.ACTION_OPEN_RECORDING
            else -> "Meeting notes are ready" to MainActivity.ACTION_OPEN_MEETING
        }
        val open = PendingIntent.getActivity(
            context, m.id.hashCode(),
            Intent(context, MainActivity::class.java).setAction(action).putExtra(MainActivity.EXTRA_ID, m.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(m.title.take(120))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(m.id.hashCode(), n) } // no permission: silently skipped
    }

    /** For news from the phone itself. Someone already looking at the app doesn't need telling. */
    fun showIfAway(context: Context, m: Message) {
        val me = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        if (me.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) show(context, m)
    }

    /** Only ever made here: [parse] doesn't take it from a server. */
    const val TRANSCRIPT_READY = "transcript_ready"
    private const val CHANNEL = "foundry-updates"
}

class FoundryPushService : PushService() {
    private val app get() = application as FoundryApplication

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet ?: return // WebPush keys are required: Foundry only sends encrypted
        FoundryPush.saveEndpoint(this, endpoint.url)
        app.appScope.launch { runCatching { app.container.osApi.registerPush(endpoint.url, keys.pubKey, keys.auth) } }
    }

    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted) return
        FoundryPush.parse(message.content)?.let { FoundryPush.show(this, it) }
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) = FoundryPush.saveEndpoint(this, null)
    override fun onUnregistered(instance: String) = FoundryPush.saveEndpoint(this, null)
}
