package uk.co.gitwork.foundry.core.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.StatFs
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.core.database.AudioSegmentEntity
import uk.co.gitwork.foundry.core.database.BookmarkEntity
import uk.co.gitwork.foundry.core.database.RecordingDao
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.model.FoundryIds
import uk.co.gitwork.foundry.core.model.capture.AudioFormatSpec
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.log10
import kotlin.math.sqrt

/** Live state of the one active capture session, or Idle. Observed by the UI and the notification. */
sealed interface CaptureStatus {
    data object Idle : CaptureStatus
    data class Active(
        val recordingId: String,
        val title: String,
        val paused: Boolean,
        val elapsedMs: Long,
        /** Input level in dBFS, roughly -90..0. */
        val levelDb: Float,
        /** True while the platform is silencing our input (e.g. a phone call took the microphone). */
        val silencedBySystem: Boolean,
    ) : CaptureStatus
    data class Stopped(val recordingId: String, val reason: StopReason) : CaptureStatus
}

enum class StopReason { USER, STORAGE_LOW, MICROPHONE_ERROR, PERMISSION_REVOKED }

sealed class StartResult {
    data class Started(val recordingId: String) : StartResult()
    data object AlreadyRecording : StartResult()
    data object NoPermission : StartResult()
    data class InsufficientStorage(val freeBytes: Long) : StartResult()
    data class MicrophoneUnavailable(val detail: String) : StartResult()
}

/**
 * Owns AudioRecord and writes PCM into fixed-length WAV segments under app-private,
 * credential-encrypted storage. Never buffers a whole recording in memory (spec §10).
 *
 * Threading: the read loop runs on a dedicated IO coroutine, never the main thread.
 * Each closed segment is persisted (path, size, SHA-256) before the next one opens, so the
 * database never claims a segment that is not on disk.
 */
class CaptureEngine(
    private val context: Context,
    private val dao: RecordingDao,
    private val format: AudioFormatSpec = AudioFormatSpec.PCM_16K_MONO,
    private val segmentMillis: Long = 60_000,
    private val minFreeBytesToStart: Long = 200L * 1024 * 1024,
    private val minFreeBytesToContinue: Long = 50L * 1024 * 1024,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<CaptureStatus>(CaptureStatus.Idle)
    val status: StateFlow<CaptureStatus> = _status.asStateFlow()

    @Volatile private var paused = false
    @Volatile private var silenced = false
    @Volatile private var stopRequested: StopReason? = null
    private var loop: Job? = null
    private var record: AudioRecord? = null
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    val recordingsDir: File get() = File(context.filesDir, "recordings").apply { mkdirs() }

    fun freeBytes(): Long = StatFs(context.filesDir.path).availableBytes

    @SuppressLint("MissingPermission") // checked explicitly below
    suspend fun start(mode: CaptureMode, workspaceId: String? = null, projectId: String? = null, title: String? = null, localOnly: Boolean = false): StartResult {
        if (_status.value is CaptureStatus.Active) return StartResult.AlreadyRecording
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return StartResult.NoPermission
        }
        val free = freeBytes()
        if (free < minFreeBytesToStart) return StartResult.InsufficientStorage(free)

        val channelMask = if (format.channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
        val minBuf = AudioRecord.getMinBufferSize(format.sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return StartResult.MicrophoneUnavailable("Unsupported audio format on this device ($minBuf)")
        val bufferBytes = maxOf(minBuf * 2, format.bytesPerSecond / 5) // >= 200 ms
        val ar = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, format.sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT, bufferBytes)
        } catch (e: Exception) {
            return StartResult.MicrophoneUnavailable(e.message ?: e.javaClass.simpleName)
        }
        if (ar.state != AudioRecord.STATE_INITIALIZED) {
            ar.release()
            return StartResult.MicrophoneUnavailable("AudioRecord failed to initialise")
        }

        val id = FoundryIds.newId()
        val now = clock()
        val name = title?.trim()?.take(120)?.ifEmpty { null } ?: "${mode.label} · ${TITLE_FMT.format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))}"
        dao.upsert(
            RecordingEntity(
                id = id, title = name, mode = mode, workspaceId = workspaceId, projectId = projectId,
                startedAtEpochMs = now, durationMs = 0, captureState = CaptureState.RECORDING,
                syncState = SyncState.LOCAL, container = format.container, codec = format.codec,
                sampleRateHz = format.sampleRateHz, channels = format.channels, bitsPerSample = format.bitsPerSample,
                remoteId = null, updatedAtEpochMs = now, localOnly = localOnly,
            ),
        )

        record = ar
        paused = false
        silenced = false
        stopRequested = null
        registerSilenceDetection(ar)
        try {
            ar.startRecording()
        } catch (e: IllegalStateException) {
            ar.release(); record = null
            dao.upsert(dao.get(id)!!.copy(captureState = CaptureState.SAVED, updatedAtEpochMs = clock()))
            return StartResult.MicrophoneUnavailable(e.message ?: "startRecording failed")
        }
        _status.value = CaptureStatus.Active(id, name, false, 0, -90f, false)
        loop = scope.launch { readLoop(id, name, ar, bufferBytes) }
        return StartResult.Started(id)
    }

    fun pause() { if (_status.value is CaptureStatus.Active) { paused = true; record?.stop() } }

    fun resume() {
        if (_status.value is CaptureStatus.Active && paused) {
            record?.startRecording(); paused = false
        }
    }

    suspend fun stop(reason: StopReason = StopReason.USER) {
        stopRequested = reason
        loop?.join()
    }

    suspend fun addBookmark(label: String? = null) {
        val active = _status.value as? CaptureStatus.Active ?: return
        dao.insertBookmark(BookmarkEntity(FoundryIds.newId(), active.recordingId, active.elapsedMs, label))
    }

    private suspend fun readLoop(id: String, title: String, ar: AudioRecord, bufferBytes: Int) {
        val dir = File(recordingsDir, id).apply { mkdirs() }
        val buf = ByteArray(bufferBytes)
        val segmentBytes = format.bytesPerSecond.toLong() * segmentMillis / 1000
        var index = 0
        var writer = openSegment(dir, id, index)
        var totalMs = 0L
        var reason: StopReason = StopReason.USER
        try {
            while (scope.isActive) {
                stopRequested?.let { reason = it; break }
                if (paused) { Thread.sleep(50); publish(id, title, totalMs + writer.durationMs, -90f); continue }
                val n = ar.read(buf, 0, buf.size)
                if (n < 0) {
                    Log.w(TAG, "AudioRecord.read error $n")
                    reason = StopReason.MICROPHONE_ERROR
                    break
                }
                if (n == 0) continue
                writer.write(buf, n)
                publish(id, title, totalMs + writer.durationMs, levelDb(buf, n))
                if (writer.dataBytes >= segmentBytes) {
                    totalMs += closeSegment(id, index, writer)
                    if (freeBytes() < minFreeBytesToContinue) { reason = StopReason.STORAGE_LOW; writer = openSegment(dir, id, ++index); break }
                    writer = openSegment(dir, id, ++index)
                }
            }
        } finally {
            totalMs += closeSegment(id, index, writer)
            runCatching { ar.stop() }
            ar.release()
            unregisterSilenceDetection()
            record = null
            withContext(Dispatchers.IO) {
                dao.get(id)?.let { dao.upsert(it.copy(durationMs = totalMs, captureState = CaptureState.SAVED, updatedAtEpochMs = clock())) }
            }
            _status.value = CaptureStatus.Stopped(id, reason)
        }
    }

    private suspend fun openSegment(dir: File, id: String, index: Int): WavSegmentWriter {
        val file = File(dir, "segment-%05d.wav".format(index))
        val w = WavSegmentWriter(file, format.sampleRateHz, format.channels, format.bitsPerSample)
        dao.upsertSegment(AudioSegmentEntity(id, index, relative(file), 0, 0, null, complete = false, uploaded = false))
        return w
    }

    /** Closes, hashes and persists a segment. Returns its duration. Empty trailing segments are removed. */
    private suspend fun closeSegment(id: String, index: Int, w: WavSegmentWriter): Long {
        w.close()
        val duration = w.durationMs
        if (w.dataBytes == 0L && index > 0) {
            w.file.delete()
            // Keep the DB honest: drop the empty row rather than leave an incomplete segment behind.
            dao.deleteSegment(id, index)
            return 0
        }
        dao.upsertSegment(AudioSegmentEntity(id, index, relative(w.file), w.file.length(), duration, Wav.sha256(w.file), complete = true, uploaded = false))
        return duration
    }

    /**
     * Repairs recordings left in RECORDING/PAUSED by a crash, kill or reboot (spec §10 "recording
     * recovery"). Every segment file is header-repaired, re-measured and re-hashed from disk;
     * nothing is trusted from the interrupted session. Returns the ids recovered.
     */
    suspend fun recoverInterrupted(): List<String> = withContext(Dispatchers.IO) {
        if (_status.value is CaptureStatus.Active) return@withContext emptyList()
        val stale = dao.byCaptureState(listOf(CaptureState.RECORDING, CaptureState.PAUSED))
        stale.map { rec ->
            var total = 0L
            for (seg in dao.segments(rec.id)) {
                val f = File(context.filesDir, seg.relativePath)
                if (!f.exists()) {
                    dao.deleteSegment(rec.id, seg.segmentIndex)
                    continue
                }
                val data = Wav.repair(f, rec.sampleRateHz, rec.channels, rec.bitsPerSample)
                val ms = data * 1000 / (rec.sampleRateHz * rec.channels * rec.bitsPerSample / 8)
                total += ms
                dao.upsertSegment(seg.copy(bytes = f.length(), durationMs = ms, sha256 = Wav.sha256(f), complete = true))
            }
            dao.upsert(rec.copy(durationMs = total, captureState = CaptureState.RECOVERED, updatedAtEpochMs = clock()))
            rec.id
        }
    }

    private fun publish(id: String, title: String, elapsed: Long, level: Float) {
        _status.value = CaptureStatus.Active(id, title, paused, elapsed, level, silenced)
    }

    private fun registerSilenceDetection(ar: AudioRecord) {
        val cb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                val mine = configs.firstOrNull { it.clientAudioSessionId == ar.audioSessionId } ?: return
                silenced = mine.isClientSilenced
            }
        }
        audioManager.registerAudioRecordingCallback(cb, null)
        recordingCallback = cb
    }

    private fun unregisterSilenceDetection() {
        recordingCallback?.let { audioManager.unregisterAudioRecordingCallback(it) }
        recordingCallback = null
    }

    private fun relative(f: File) = f.relativeTo(context.filesDir).path

    fun shutdown() = runBlocking { stop() }

    companion object {
        private const val TAG = "CaptureEngine"
        private val TITLE_FMT = DateTimeFormatter.ofPattern("d MMM HH:mm")

        /** RMS level of 16-bit little-endian PCM in dBFS. */
        fun levelDb(buf: ByteArray, n: Int): Float {
            var sum = 0.0
            var count = 0
            var i = 0
            while (i + 1 < n) {
                val s = (buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)
                sum += s.toDouble() * s
                count++
                i += 2
            }
            if (count == 0) return -90f
            val rms = sqrt(sum / count) / 32768.0
            return if (rms <= 0.0) -90f else (20 * log10(rms)).toFloat().coerceIn(-90f, 0f)
        }
    }
}
