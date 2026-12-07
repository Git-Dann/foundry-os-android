package uk.co.gitwork.foundry.core.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uk.co.gitwork.foundry.core.database.InboxDao
import uk.co.gitwork.foundry.core.database.InboxEntity
import uk.co.gitwork.foundry.core.database.OutboxDao
import uk.co.gitwork.foundry.core.database.OutboxEntity
import uk.co.gitwork.foundry.core.database.RecordingDao
import uk.co.gitwork.foundry.core.model.FoundryIds
import uk.co.gitwork.foundry.core.model.InboxKind
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.ApprovalState
import uk.co.gitwork.foundry.core.model.sync.Backoff
import uk.co.gitwork.foundry.core.model.sync.OperationType
import uk.co.gitwork.foundry.core.model.sync.SyncState
import java.io.File
import java.io.IOException

@Serializable
internal data class UploadCursor(val uploadId: String? = null, val jobId: String? = null)

private val cursorJson = Json { ignoreUnknownKeys = true }

/** Queues work. Never performs network I/O itself, so it is safe to call offline. */
class OutboxRepository(
    private val outbox: OutboxDao,
    private val recordings: RecordingDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * Queues a recording for upload. Idempotent: queuing the same recording twice reuses the
     * existing operation (unique idempotency key), and a failed or cancelled one is re-queued.
     */
    suspend fun enqueueRecording(recordingId: String, destination: String): EnqueueResult {
        val rec = recordings.get(recordingId) ?: return EnqueueResult.NotFound
        if (rec.captureState == CaptureState.RECORDING || rec.captureState == CaptureState.PAUSED) {
            return EnqueueResult.StillRecording
        }
        val now = clock()
        val existing = outbox.latestFor(recordingId, OperationType.UPLOAD_RECORDING.name)
        if (existing != null) {
            if (existing.state == SyncState.FAILED || existing.state == SyncState.CANCELLED) {
                outbox.update(existing.copy(state = SyncState.QUEUED, retryCount = 0, lastError = null, nextAttemptAtEpochMs = now))
                recordings.setSyncState(recordingId, SyncState.QUEUED, now)
                return EnqueueResult.Requeued
            }
            return EnqueueResult.AlreadyQueued(existing.state)
        }
        outbox.enqueue(
            OutboxEntity(
                id = FoundryIds.newId(), createdAtEpochMs = now, workspaceId = rec.workspaceId,
                type = OperationType.UPLOAD_RECORDING, subjectId = recordingId, payloadJson = "{}",
                destination = destination, state = SyncState.QUEUED, retryCount = 0,
                idempotencyKey = "recording:$recordingId", lastError = null, nextAttemptAtEpochMs = now,
                requiredPermissions = "", approval = ApprovalState.NOT_REQUIRED, remoteCursorJson = null,
            ),
        )
        recordings.setSyncState(recordingId, SyncState.QUEUED, now)
        return EnqueueResult.Queued
    }

    suspend fun cancel(recordingId: String) {
        val op = outbox.latestFor(recordingId, OperationType.UPLOAD_RECORDING.name) ?: return
        // A job already accepted for processing cannot be recalled by this contract version.
        if (op.state == SyncState.PROCESSING || op.state.isTerminal) return
        outbox.update(op.copy(state = SyncState.CANCELLED))
        recordings.setSyncState(recordingId, SyncState.CANCELLED, clock())
    }
}

sealed interface EnqueueResult {
    data object Queued : EnqueueResult
    data object Requeued : EnqueueResult
    data class AlreadyQueued(val state: SyncState) : EnqueueResult
    data object StillRecording : EnqueueResult
    data object NotFound : EnqueueResult
}

/**
 * Drives due outbox operations forward one step at a time. Each step persists its progress
 * (upload id, verified segments, job id) before the next, so a process death at any point
 * resumes from the last confirmed step rather than starting again.
 */
class OutboxProcessor(
    private val outbox: OutboxDao,
    private val recordings: RecordingDao,
    private val inbox: InboxDao,
    private val api: IngestApi,
    private val filesRoot: File,
    private val destinationName: () -> String,
    private val backoff: Backoff = Backoff(),
    private val pollIntervalMs: Long = 3_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Processes everything currently due. Returns the number of operations touched. */
    suspend fun runOnce(): Int {
        val due = outbox.due(clock())
        due.forEach { op -> if (op.type == OperationType.UPLOAD_RECORDING) step(op) }
        return due.size
    }

    suspend fun nextDueAt(): Long? = outbox.nextDueAt()

    private suspend fun step(initial: OutboxEntity) {
        var op = initial
        val recordingId = op.subjectId ?: return fail(op, "Operation has no recording")
        val rec = recordings.get(recordingId) ?: return fail(op, "Recording was deleted")
        var cursor = op.remoteCursorJson?.let { cursorJson.decodeFromString(UploadCursor.serializer(), it) } ?: UploadCursor()
        try {
            if (cursor.jobId == null) {
                val segments = recordings.segments(recordingId).filter { it.complete && it.bytes > 0 }
                if (segments.isEmpty()) return fail(op, "Recording has no audio")

                op = save(op.copy(state = SyncState.UPLOADING), recordingId)
                if (cursor.uploadId == null) {
                    val session = api.createUpload(
                        CreateUploadRequest(
                            idempotencyKey = op.idempotencyKey, clientRecordingId = rec.id, title = rec.title,
                            mode = rec.mode.name, workspaceId = rec.workspaceId, capturedAt = rec.startedAtEpochMs,
                            durationMs = rec.durationMs,
                            format = FormatDto(rec.container, rec.codec, rec.sampleRateHz, rec.channels, rec.bitsPerSample),
                            segments = segments.map { SegmentManifest(it.segmentIndex, it.bytes, it.sha256!!, it.durationMs) },
                        ),
                    )
                    session.receivedSegments.forEach { recordings.markSegmentUploaded(recordingId, it) }
                    recordings.setRemoteId(recordingId, session.recordingId, clock())
                    cursor = cursor.copy(uploadId = session.uploadId)
                    op = save(op.copy(remoteCursorJson = encode(cursor)), recordingId)
                }
                for (seg in recordings.segments(recordingId).filter { it.complete && it.bytes > 0 && !it.uploaded }) {
                    val file = File(filesRoot, seg.relativePath)
                    if (!file.exists()) return fail(op, "Segment ${seg.segmentIndex} is missing from storage")
                    api.putSegment(cursor.uploadId!!, seg.segmentIndex, file, seg.sha256!!)
                    recordings.markSegmentUploaded(recordingId, seg.segmentIndex)
                }
                val done = api.complete(cursor.uploadId!!)
                cursor = cursor.copy(jobId = done.jobId)
                op = save(op.copy(state = SyncState.PROCESSING, remoteCursorJson = encode(cursor), retryCount = 0), recordingId)
            }
            poll(op, recordingId, cursor.jobId!!)
        } catch (e: IngestHttpException) {
            if (e.status == 404 && cursor.uploadId != null && cursor.jobId == null) {
                // Server expired the upload session: start a fresh one; verified segments are re-sent.
                recordings.resetUploaded(recordingId)
                retry(op.copy(remoteCursorJson = encode(UploadCursor())), recordingId, "Upload session expired; restarting")
            } else if (e.retryable) {
                retry(op, recordingId, e.message ?: "Server error")
            } else {
                fail(op, if (e.status == 401 || e.status == 403) "Not authorised by ${destinationName()}. Check the access token." else e.message ?: "Rejected")
            }
        } catch (e: IOException) {
            retry(op, recordingId, "Network: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun poll(op: OutboxEntity, recordingId: String, jobId: String) {
        val status = api.job(jobId)
        when (status.state) {
            JobState.QUEUED, JobState.PROCESSING -> {
                outbox.update(op.copy(nextAttemptAtEpochMs = clock() + (status.retryAfterMs ?: pollIntervalMs)))
            }
            JobState.FAILED -> fail(op, "Processing failed: ${status.error ?: "no reason given"}")
            JobState.COMPLETED -> {
                val r = status.result
                val body = buildString {
                    append(r?.summary ?: "Completed with no result body.")
                    r?.transcript?.let { append("\n\nTranscript\n").append(it) }
                    if (r != null && r.actionItems.isNotEmpty()) append("\n\nAction items\n").append(r.actionItems.joinToString("\n") { "• $it" })
                    if (r != null && r.notes.isNotEmpty()) append("\n\n").append(r.notes.joinToString("\n"))
                }
                // Inbox id derived from the job id: polling twice can never create two items.
                inbox.insert(
                    InboxEntity(
                        id = "job:$jobId", kind = InboxKind.PROCESSING_RESULT.name, title = r?.title ?: "Recording processed",
                        body = body, sourceRecordingId = recordingId, destinationName = r?.processedBy ?: destinationName(),
                        receivedAtEpochMs = clock(), read = false,
                    ),
                )
                outbox.update(op.copy(state = SyncState.COMPLETED, lastError = null))
                recordings.setSyncState(recordingId, SyncState.COMPLETED, clock())
            }
        }
    }

    private suspend fun save(op: OutboxEntity, recordingId: String): OutboxEntity {
        outbox.update(op)
        recordings.setSyncState(recordingId, op.state, clock())
        return op
    }

    private suspend fun retry(op: OutboxEntity, recordingId: String, reason: String) {
        val count = op.retryCount + 1
        if (backoff.shouldGiveUp(count)) return fail(op.copy(retryCount = count), "Gave up after $count attempts. Last error: $reason")
        // A job already processing stays PROCESSING; anything earlier returns to QUEUED (resumable).
        val state = if (op.state == SyncState.PROCESSING) SyncState.PROCESSING else SyncState.QUEUED
        save(op.copy(state = state, retryCount = count, lastError = reason, nextAttemptAtEpochMs = clock() + backoff.delayMs(count - 1)), recordingId)
    }

    private suspend fun fail(op: OutboxEntity, reason: String) {
        outbox.update(op.copy(state = SyncState.FAILED, lastError = reason))
        op.subjectId?.let { recordings.setSyncState(it, SyncState.FAILED, clock()) }
    }

    private fun encode(c: UploadCursor) = cursorJson.encodeToString(UploadCursor.serializer(), c)
}
