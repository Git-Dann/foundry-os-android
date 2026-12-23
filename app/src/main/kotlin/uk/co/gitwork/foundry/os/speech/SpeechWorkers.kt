package uk.co.gitwork.foundry.os.speech

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.core.sync.SyncScheduler
import uk.co.gitwork.foundry.os.FoundryApplication
import uk.co.gitwork.foundry.os.FoundryPush
import uk.co.gitwork.foundry.os.MainActivity

/** The real models behind [Transcriber]. */
class PhoneSpeechModels(private val packs: PackStore, private val hub: SpeechHub) : SpeechModels {
    private val dir get() = packs.dir(SpeechPack.TRANSCRIPTION)
    override suspend fun <T> detecting(block: suspend ((FloatArray) -> Boolean) -> T): T = SpeechDetector(dir).use { block(it::isSpeech) }
    override suspend fun transcribe(chunk: Chunker.Chunk) = hub.transcribe(chunk)
    override fun speakers(audio: RecordingAudio) = Diariser(dir).use { it.turns(audio) }
}

/**
 * Transcribes queued recordings, one after another. Shows a notification while it works; if
 * Android won't allow that from the background it still runs, in shorter goes that pick up where
 * they left off. It steps aside while a recording is being made.
 */
class TranscriptionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as FoundryApplication).container
        if (!c.packs.has(SpeechPack.TRANSCRIPTION)) return Result.success()
        val capturing = { c.captureEngine.status.value is CaptureStatus.Active }
        val dao = c.database.transcripts()
        while (!capturing()) {
            val next = dao.next() ?: break
            val title = c.database.recordings().get(next.recordingId)?.title ?: "Recording"
            orNull { setForeground(SpeechNotice.info(applicationContext, SpeechNotice.TRANSCRIBING, "Transcribing on this phone", title)) }
            val finished = try {
                c.transcriber.run(next) { !capturing() && !isStopped }
            } catch (e: Exception) {
                // Deleted while it was being written out: carry on with the rest.
                if (e is CancellationException || c.database.recordings().get(next.recordingId) != null) throw e
                continue
            }
            if (finished) {
                // Unless it's going to Foundry, whose notes are the better thing to be told about.
                val rec = c.database.recordings().get(next.recordingId)
                if (rec != null && (rec.localOnly || rec.syncState == SyncState.LOCAL) && c.database.transcripts().lines(rec.id).isNotEmpty()) {
                    FoundryPush.showIfAway(applicationContext, FoundryPush.Message(FoundryPush.TRANSCRIPT_READY, rec.id, title))
                }
                // If the audio is already with Foundry, the words can follow it now.
                c.database.outbox().makeDue(next.recordingId, System.currentTimeMillis())
                val cfg = c.syncSettings.current()
                if (cfg.isConfigured) SyncScheduler.schedule(applicationContext, cfg.wifiOnly, policy = ExistingWorkPolicy.REPLACE)
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK = "foundry-transcribe"

        /** Safe to call any time. [ExistingWorkPolicy.APPEND_OR_REPLACE] so a request made as a run ends isn't lost. */
        fun start(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK, ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<TranscriptionWorker>()
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                    .build(),
            )
        }
    }
}

/** Downloads one [SpeechPack], over Wi-Fi unless told otherwise. Started only by a tap. */
class PackDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as FoundryApplication).container
        val pack = SpeechPack.valueOf(inputData.getString(PACK) ?: return Result.failure())
        orNull { setForeground(SpeechNotice.info(applicationContext, SpeechNotice.DOWNLOADING, "Downloading on-phone speech", "${pack.bytes / 1_000_000} MB")) }
        var shown = -1
        try {
            c.packs.download(pack) { held ->
                val percent = (held * 100 / pack.bytes).toInt()
                if (percent != shown) { shown = percent; setProgress(workDataOf(PERCENT to percent)) }
            }
        } catch (e: SpeechException) {
            return Result.failure(workDataOf(ERROR to e.message))
        } catch (e: IOException) {
            // Kept so far; the next try carries on from there.
            return if (runAttemptCount < 5) Result.retry() else Result.failure(workDataOf(ERROR to "The download kept failing: ${e.message}"))
        }
        if (pack == SpeechPack.TRANSCRIPTION) c.onTranscriptionReady()
        return Result.success()
    }

    companion object {
        private const val PACK = "pack"
        private const val PERCENT = "percent"
        private const val ERROR = "error"
        private fun name(pack: SpeechPack) = "speech-pack-${pack.name}"

        fun start(context: Context, pack: SpeechPack, mobileData: Boolean) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                name(pack), ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<PackDownloadWorker>()
                    .setInputData(workDataOf(PACK to pack.name))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(if (mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED).setRequiresStorageNotLow(true).build())
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                    .build(),
            )
        }

        fun cancel(context: Context, pack: SpeechPack) { WorkManager.getInstance(context).cancelUniqueWork(name(pack)) }

        sealed interface State {
            data object Idle : State
            data object Waiting : State
            data class Downloading(val percent: Int) : State
            data class Failed(val why: String) : State
        }

        fun observe(context: Context, pack: SpeechPack): Flow<State> =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name(pack)).map { infos ->
                val i = infos.lastOrNull()
                when (i?.state) {
                    WorkInfo.State.RUNNING -> State.Downloading(i.progress.getInt(PERCENT, 0))
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> State.Waiting
                    WorkInfo.State.FAILED -> State.Failed(i.outputData.getString(ERROR) ?: "The download failed.")
                    else -> State.Idle
                }
            }
    }
}

private object SpeechNotice {
    const val TRANSCRIBING = 3001
    const val DOWNLOADING = 3002
    private const val CHANNEL = "speech"

    fun info(context: Context, id: Int, title: String, text: String): ForegroundInfo {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "On-phone speech", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title).setContentText(text)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setSilent(true).setProgress(0, 0, true)
            .build()
        return ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }
}
