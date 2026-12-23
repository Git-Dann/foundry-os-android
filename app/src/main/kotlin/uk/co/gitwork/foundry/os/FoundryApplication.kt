package uk.co.gitwork.foundry.os

import android.app.Application
import uk.co.gitwork.foundry.core.audio.ImportException
import uk.co.gitwork.foundry.core.audio.AudioImporter
import kotlinx.coroutines.Job
import android.net.Uri
import android.content.Intent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.core.audio.CaptureEngine
import uk.co.gitwork.foundry.core.audio.CaptureEngineProvider
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.database.FoundryDatabase
import uk.co.gitwork.foundry.core.database.SpeakerNames
import uk.co.gitwork.foundry.core.device.AndroidDeviceProfiler
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.sync.AgentApi
import uk.co.gitwork.foundry.core.sync.DayFeed
import uk.co.gitwork.foundry.core.sync.EnqueueResult
import uk.co.gitwork.foundry.core.sync.FoundryAuth
import uk.co.gitwork.foundry.core.sync.OsApi
import uk.co.gitwork.foundry.core.sync.HttpIngestApi
import uk.co.gitwork.foundry.core.sync.OutboxProcessor
import uk.co.gitwork.foundry.core.sync.OutboxRepository
import uk.co.gitwork.foundry.core.sync.SecretStore
import uk.co.gitwork.foundry.core.sync.SyncDependencies
import uk.co.gitwork.foundry.core.sync.SyncScheduler
import uk.co.gitwork.foundry.core.sync.SyncSettings
import uk.co.gitwork.foundry.os.assistant.Conversation
import uk.co.gitwork.foundry.os.launcher.Apps
import uk.co.gitwork.foundry.os.speech.PackStore
import uk.co.gitwork.foundry.os.speech.PhoneSpeechModels
import uk.co.gitwork.foundry.os.speech.SpeechHub
import uk.co.gitwork.foundry.os.speech.SpeechPack
import uk.co.gitwork.foundry.os.speech.SpeechSettings
import uk.co.gitwork.foundry.os.speech.Transcriber
import uk.co.gitwork.foundry.os.speech.TranscriptionWorker
import uk.co.gitwork.foundry.os.speech.VoiceInput
import uk.co.gitwork.foundry.os.speech.VoiceOutput
import uk.co.gitwork.foundry.core.sync.OsClient
import uk.co.gitwork.foundry.core.sync.OsTranscriptLine
import uk.co.gitwork.foundry.core.sync.IngestHttpException
import uk.co.gitwork.foundry.core.model.sync.SyncState
import androidx.work.ExistingWorkPolicy

/**
 * Composition root. Manual constructor injection (ADR-0007): the graph is small, has no
 * scoping beyond "one per process", and must stay portable to a future system-service
 * host. Every dependency is created here and nowhere else.
 */
class AppContainer(private val app: Application, private val scope: CoroutineScope) {
    val database = FoundryDatabase.create(app)
    val captureEngine = CaptureEngine(app, database.recordings())
    private val importer = AudioImporter(app, database.recordings(), { captureEngine.recordingsDir }, captureEngine::freeBytes)
    /** Audio being brought in from another app, or why the last one couldn't be. */
    val bringingIn = MutableStateFlow<BringingIn?>(null)
    private var importing: Job? = null
    val secrets = SecretStore(app)
    val syncSettings = SyncSettings(app, secrets)
    /** "Sign in with Foundry". The redirect is this build's own scheme, so debug and release differ. */
    val foundryAuth = FoundryAuth(secrets, redirectUri = "${app.packageName}:/oauth/callback")
    @Volatile private var cachedEndpoint = ""
    @Volatile private var cachedName = "Dev ingest server"
    @Volatile private var cachedFoundry = false
    /** Signed in with Foundry → a live OAuth token (refreshed as needed); otherwise the dev token. */
    private val bearer: () -> String? = { if (cachedFoundry) foundryAuth.accessToken() else syncSettings.token() }
    val ingestApi = HttpIngestApi(baseUrl = { cachedEndpoint }, token = bearer)
    /** Same address and device token as ingest; Foundry gives host machines their own tokens. */
    val agentApi = AgentApi(baseUrl = { cachedEndpoint }, token = bearer)
    /** Meetings, assistant, memory, briefings: Foundry only. */
    val osApi = OsApi(baseUrl = { cachedEndpoint }, token = bearer)
    val outboxRepository = OutboxRepository(database.outbox(), database.recordings())
    val outboxProcessor = OutboxProcessor(
        outbox = database.outbox(),
        recordings = database.recordings(),
        inbox = database.inbox(),
        transcripts = database.transcripts(),
        api = ingestApi,
        filesRoot = app.filesDir,
        destinationName = { cachedName },
        onProcessed = { id ->
            // With push on, Foundry says so itself.
            val rec = database.recordings().get(id)
            val meeting = rec?.meetingId
            if (meeting != null && !FoundryPush.isOn(app)) FoundryPush.showIfAway(app, FoundryPush.Message("meeting_ready", meeting, rec.title))
        },
    )
    val deviceProfiler = AndroidDeviceProfiler(app)

    // On-phone speech: models are downloaded on request and everything runs on this phone.
    val speech = SpeechSettings(app)
    val packs = PackStore(File(app.noBackupFilesDir, "speech"))
    private val speechHub = SpeechHub(packs, scope)
    val transcriber = Transcriber(database.recordings(), database.transcripts(), app.filesDir, PhoneSpeechModels(packs, speechHub))
    val voiceInput = VoiceInput(app, packs, speechHub)
    val voiceOutput = VoiceOutput(app, packs, scope)

    val apps = Apps(app, scope)
    val dayFeed = DayFeed({ osApi.today() }, File(app.noBackupFilesDir, "day.json"))
    val conversation = Conversation(app, this, scope)

    /** Result of the last "Sign in with Foundry", for Settings to show. */
    val signInResult = MutableStateFlow<String?>(null)
    /** Someone asked to record (tile, assistant, a meeting on Home). The Capture screen picks it up once. */
    val captureRequest = MutableStateFlow<CaptureRequest?>(null)

    /** Remembered while the app is open, so choosing a client is instant the second time, and works offline. */
    @Volatile var knownClients: List<OsClient>? = null

    suspend fun signOut() {
        knownClients = null
        withContext(Dispatchers.IO) { foundryAuth.signOut() }
        syncSettings.leaveFoundry()
        refreshSyncConfigCache()
        dayFeed.clear()
        conversation.clear()
    }

    /** Makes a recording of audio another app shared, one at a time, then does what's switched on for new recordings. */
    fun bringIn(uri: Uri) {
        if (importing?.isActive == true) return
        bringingIn.value = BringingIn.Working(null)
        importing = scope.launch {
            bringingIn.value = try {
                val id = importer.import(uri) { bringingIn.value = BringingIn.Working(it) }
                onRecordingSaved(id)
                BringingIn.Done(id)
            } catch (e: ImportException) {
                BringingIn.Failed(e.message!!)
            }
        }
    }

    fun cancelBringIn() { importing?.cancel(); bringingIn.value = null }

    /** A recording has ended (or was recovered after a crash): do what the person has switched on. */
    suspend fun onRecordingSaved(id: String) {
        val rec = database.recordings().get(id) ?: return
        if (rec.durationMs == 0L) return
        if (speech.autoTranscribe) transcribe(id)
        if (speech.autoSend && !rec.localOnly && syncSettings.current().foundry) send(id)
    }

    /** Queues [id] for Foundry and starts sending when the phone allows. */
    suspend fun send(id: String): EnqueueResult {
        val res = outboxRepository.enqueueRecording(id, DEFAULT_DESTINATION_ID)
        val cfg = syncSettings.current()
        // REPLACE: a run waiting out a delay mustn't hold this one up. An upload in progress picks up where it was.
        if (cfg.isConfigured) SyncScheduler.schedule(app, cfg.wifiOnly, policy = ExistingWorkPolicy.REPLACE)
        return res
    }

    /** Signed in: send what was refused, and what has been waiting. */
    suspend fun carryOn() {
        outboxRepository.retryRefused()
        val cfg = syncSettings.current()
        if (cfg.isConfigured) SyncScheduler.schedule(app, cfg.wifiOnly, policy = ExistingWorkPolicy.REPLACE)
    }

    /** Files [id] under a client, or under none with null. Foundry is told now if it has the recording, else once it does. */
    suspend fun file(id: String, client: OsClient?) {
        database.recordings().setClient(id, client?.id, client?.name, System.currentTimeMillis())
        val cfg = syncSettings.current()
        if (cfg.isConfigured) SyncScheduler.schedule(app, cfg.wifiOnly, policy = ExistingWorkPolicy.REPLACE)
    }

    /** Renames [id] here, and in Foundry if it's there. Returns what went wrong, if anything. */
    suspend fun rename(id: String, title: String): String? {
        val name = title.trim().take(200).ifEmpty { return "Give it a name." }
        outboxRepository.uploadId(id)?.takeIf { database.recordings().get(id)?.syncState in IN_FOUNDRY }?.let { upload ->
            foundry("rename", id) { ingestApi.rename(upload, name) }?.let { return it }
        }
        database.recordings().setTitle(id, name, System.currentTimeMillis())
        return null
    }

    /**
     * Says who the speakers in [id] are. Foundry is told first where its transcript is this one;
     * otherwise the names go with the transcript when it's sent. Returns what went wrong.
     */
    suspend fun nameSpeakers(id: String, names: Map<Int, String>): String? {
        val t = database.transcripts().get(id) ?: return "There's no transcript to name anyone in."
        val was = SpeakerNames.read(t.speakerNames)
        val now = SpeakerNames.read(SpeakerNames.write(names))
        val changed = (was.keys + now.keys).filter { was[it] != now[it] }.associate { SpeakerNames.voice(it) to now[it].orEmpty() }
        if (t.taken && changed.isNotEmpty()) outboxRepository.uploadId(id)?.let { upload ->
            foundry("name", id) { ingestApi.nameSpeakers(upload, changed) }?.let { return it }
        }
        database.transcripts().setSpeakerNames(id, SpeakerNames.write(now))
        return null
    }

    /** Names given in Foundry, from its copy of this phone's transcript of [id]. */
    suspend fun matchSpeakers(id: String, lines: List<OsTranscriptLine>) {
        if (database.transcripts().get(id)?.taken != true) return
        val names = lines.mapNotNull { l -> l.voice?.let(SpeakerNames::speaker)?.let { it to l.speaker } }.toMap().filter { (n, name) -> name != "Speaker $n" }
        database.transcripts().setSpeakerNames(id, SpeakerNames.write(names))
    }

    /** Is any of [id] in Foundry, so that deleting it there is worth offering? */
    suspend fun isInFoundry(id: String) = outboxRepository.uploadId(id) != null

    /**
     * Deletes [id] for good: the sound, its words and anything waiting to be sent. With [alsoFoundry]
     * Foundry's copy goes first, and if that fails nothing here is touched. Returns what went wrong.
     */
    suspend fun delete(id: String, alsoFoundry: Boolean): String? {
        if ((captureEngine.status.value as? CaptureStatus.Active)?.recordingId == id) return "Stop the recording first."
        if (alsoFoundry) outboxRepository.uploadId(id)?.let { upload ->
            var found = true
            foundry("delete", id) { found = ingestApi.delete(upload) }?.let { return it }
            if (!found) return "Foundry has no copy of this in the account you're signed in to. Switch that off to delete it from this phone."
        }
        // In the app's own scope: the screen asking closes as the recording goes, and mustn't take the job with it.
        return scope.async(Dispatchers.IO) {
            val folder = File(captureEngine.recordingsDir, id)
            if (!folder.deleteRecursively() && folder.exists()) return@async "Some of the sound couldn't be deleted. Try again."
            database.recordings().delete(id) // takes its segments, bookmarks and transcript with it
            database.inbox().deleteFor(id)
            database.outbox().deleteFor(id)
            null
        }.await()
    }

    /** Foundry's copy of [id] has been deleted there. The phone's stays, as a recording that was never sent. */
    suspend fun goneFromFoundry(id: String) {
        outboxRepository.forgetRemote(id)
        database.inbox().deleteFor(id)
        database.transcripts().markUnsent(id)
    }

    /** Foundry says there are no notes by this id. If they came from here, that recording was deleted there. */
    suspend fun notesMissing(meetingId: String) {
        val rec = database.recordings().observeAll().first().find { it.meetingId == meetingId } ?: return
        if (goneThere(rec.id)) goneFromFoundry(rec.id)
    }

    /** 404 can also mean an older Foundry, so ask it for something every version knows. */
    private suspend fun goneThere(id: String): Boolean {
        val upload = outboxRepository.uploadId(id) ?: return false
        return (runCatching { ingestApi.job(upload) }.exceptionOrNull() as? IngestHttpException)?.status == 404
    }

    private suspend fun foundry(what: String, id: String, call: suspend () -> Unit): String? = try {
        call(); null
    } catch (e: IngestHttpException) {
        when (e.status) {
            401 -> "Sign in to Foundry again in Settings, then try once more."
            404, 405 -> if (goneThere(id)) { goneFromFoundry(id); if (what == "rename" || what == "name") null else "It's no longer in Foundry." }
                else "Your Foundry can't $what recordings from the phone yet. Nothing has changed."
            503 -> "Foundry couldn't $what it just now. It's still here and there. Try again."
            else -> "Foundry wouldn't $what it. Nothing has changed."
        }
    } catch (_: java.io.IOException) {
        "You need to be online to $what it in Foundry too. Nothing has changed."
    }

    /** Queues [id] for transcription here. Without the speech pack it does nothing. */
    suspend fun transcribe(id: String, again: Boolean = false) {
        if (!packs.has(SpeechPack.TRANSCRIPTION)) return
        transcriber.queue(id, again)
        TranscriptionWorker.start(app)
    }

    /** The speech pack has just arrived: catch up on what was recorded before it. */
    suspend fun onTranscriptionReady() {
        if (!speech.autoTranscribe) return
        database.recordings().byCaptureState(listOf(CaptureState.SAVED, CaptureState.RECOVERED)).sortedByDescending { it.startedAtEpochMs }
            .filter { it.durationMs > 0 }.forEach { transcriber.queue(it.id) }
        TranscriptionWorker.start(app)
    }

    suspend fun refreshSyncConfigCache() {
        val c = syncSettings.current()
        cachedEndpoint = c.endpoint
        cachedName = c.destinationName
        cachedFoundry = c.foundry
    }

    /** True when the assistant and processed meetings are available (signed in with Foundry). */
    val foundryReady: Boolean get() = cachedFoundry && cachedEndpoint.isNotBlank()

    /** Foundry has ended the sign-in: nothing is sent until the person signs in again. */
    val needsSignIn: Boolean get() = cachedFoundry && !foundryAuth.isSignedIn

    companion object { const val DEFAULT_DESTINATION_ID = "dev-ingest"; private val IN_FOUNDRY = setOf(SyncState.PROCESSING, SyncState.COMPLETED) }
}

sealed interface BringingIn {
    data class Working(val done: Float?) : BringingIn
    data class Done(val recordingId: String) : BringingIn
    data class Failed(val why: String) : BringingIn
}

data class CaptureRequest(val mode: CaptureMode, val title: String? = null)

open class FoundryApplication : Application(), CaptureEngineProvider, SyncDependencies {
    lateinit var container: AppContainer
        private set
    /** Outlives screens: background work started by services (push registration). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val captureEngine get() = container.captureEngine
    override val captureActivityIntent: Intent
        get() = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CAPTURE)
    override val outboxProcessor get() = container.outboxProcessor
    override val syncSettings get() = container.syncSettings

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, appScope)
        appScope.launch {
            // A recording never picks up the assistant's own voice, or shares the microphone with it.
            container.captureEngine.status.map { it is CaptureStatus.Active }.distinctUntilChanged().filter { it }.collect {
                container.voiceOutput.stop()
                container.conversation.stopListening()
            }
        }
        appScope.launch {
            container.captureEngine.status.filterIsInstance<CaptureStatus.Stopped>().collect {
                container.onRecordingSaved(it.recordingId)
                TranscriptionWorker.start(this@FoundryApplication) // it stepped aside for the recording
            }
        }
        appScope.launch {
            // Recover anything a crash, kill or reboot interrupted, before the UI lists recordings.
            container.captureEngine.recoverInterrupted().forEach { container.onRecordingSaved(it) }
            TranscriptionWorker.start(this@FoundryApplication) // anything left part-done
            container.outboxRepository.retryGivenUp()
            container.syncSettings.config.collect { c ->
                container.refreshSyncConfigCache()
                if (c.isConfigured) SyncScheduler.schedule(this@FoundryApplication, c.wifiOnly)
            }
        }
    }
}
