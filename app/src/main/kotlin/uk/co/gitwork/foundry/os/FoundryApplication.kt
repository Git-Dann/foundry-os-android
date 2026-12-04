package uk.co.gitwork.foundry.os

import android.app.Application
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.audio.CaptureEngine
import uk.co.gitwork.foundry.core.audio.CaptureEngineProvider
import uk.co.gitwork.foundry.core.database.FoundryDatabase
import uk.co.gitwork.foundry.core.device.AndroidDeviceProfiler
import uk.co.gitwork.foundry.core.sync.AgentApi
import uk.co.gitwork.foundry.core.sync.HttpIngestApi
import uk.co.gitwork.foundry.core.sync.OutboxProcessor
import uk.co.gitwork.foundry.core.sync.OutboxRepository
import uk.co.gitwork.foundry.core.sync.SecretStore
import uk.co.gitwork.foundry.core.sync.SyncDependencies
import uk.co.gitwork.foundry.core.sync.SyncScheduler
import uk.co.gitwork.foundry.core.sync.SyncSettings

/**
 * Composition root. Manual constructor injection (ADR-0007): the graph is small, has no
 * scoping beyond "one per process", and must stay portable to a future system-service
 * host. Every dependency is created here and nowhere else.
 */
class AppContainer(app: Application) {
    val database = FoundryDatabase.create(app)
    val captureEngine = CaptureEngine(app, database.recordings())
    val secrets = SecretStore(app)
    val syncSettings = SyncSettings(app, secrets)
    @Volatile private var cachedEndpoint = ""
    @Volatile private var cachedName = "Dev ingest server"
    val ingestApi = HttpIngestApi(baseUrl = { cachedEndpoint }, token = { syncSettings.token() })
    /** Same relay address and device token as ingest; the relay gives host machines a separate token. */
    val agentApi = AgentApi(baseUrl = { cachedEndpoint }, token = { syncSettings.token() })
    val outboxRepository = OutboxRepository(database.outbox(), database.recordings())
    val outboxProcessor = OutboxProcessor(
        outbox = database.outbox(),
        recordings = database.recordings(),
        inbox = database.inbox(),
        api = ingestApi,
        filesRoot = app.filesDir,
        destinationName = { cachedName },
    )
    val deviceProfiler = AndroidDeviceProfiler(app)

    suspend fun refreshSyncConfigCache() {
        val c = syncSettings.current()
        cachedEndpoint = c.endpoint
        cachedName = c.destinationName
    }

    companion object { const val DEFAULT_DESTINATION_ID = "dev-ingest" }
}

class FoundryApplication : Application(), CaptureEngineProvider, SyncDependencies {
    lateinit var container: AppContainer
        private set
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val captureEngine get() = container.captureEngine
    override val captureActivityIntent: Intent
        get() = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CAPTURE)
    override val outboxProcessor get() = container.outboxProcessor
    override val syncSettings get() = container.syncSettings

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            // Recover anything a crash, kill or reboot interrupted, before the UI lists recordings.
            container.captureEngine.recoverInterrupted()
            container.syncSettings.config.collect { c ->
                container.refreshSyncConfigCache()
                if (c.isConfigured) SyncScheduler.schedule(this@FoundryApplication, c.wifiOnly)
            }
        }
    }
}
