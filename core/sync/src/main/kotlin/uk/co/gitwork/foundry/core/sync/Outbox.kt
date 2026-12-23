package uk.co.gitwork.foundry.core.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uk.co.gitwork.foundry.core.database.InboxDao
import uk.co.gitwork.foundry.core.database.InboxEntity
import uk.co.gitwork.foundry.core.database.OutboxDao
import uk.co.gitwork.foundry.core.database.OutboxEntity
import uk.co.gitwork.foundry.core.database.RecordingDao
import uk.co.gitwork.foundry.core.database.SpeakerNames
import uk.co.gitwork.foundry.core.database.TranscriptDao
import uk.co.gitwork.foundry.core.database.TranscriptLineEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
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
internal data class UploadCursor(
    val uploadId: String? = null, val jobId: String? = null,
    /** The name Foundry was given, so a rename made while it was being sent can follow it. */
    val title: String? = null,
)

private val cursorJson = Json { ignoreUnknownKeys = true }

/** How a failure for want of a sign-in starts, here and in versions before. */
private const val NOT_AUTHORISED = "Not authorised"
private const val GAVE_UP = "Gave up after"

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
        if (rec.localOnly) return EnqueueResult.LocalOnly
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

    /**
     * Foundry's copy of [recordingId] is gone for good, so this is an unsent recording again: nothing
     * points at what was there, and sending it makes a new one.
     */
    suspend fun forgetRemote(recordingId: String) {
        outbox.deleteFor(recordingId)
        recordings.resetUploaded(recordingId)
        recordings.clearRemote(recordingId, clock())
    }

    /** Signed in again: carry on with whatever was refused for want of it. Returns how many. */
    suspend fun retryRefused(): Int = retryFailedWith(NOT_AUTHORISED)

    /** Foundry was out of reach for longer than we kept trying. It isn't the recording's fault, so have another go. */
    suspend fun retryGivenUp(): Int = retryFailedWith(GAVE_UP)

    private suspend fun retryFailedWith(start: String): Int =
        outbox.failedWith("$start%").mapNotNull { it.subjectId }.distinct().count { enqueueRecording(it, "") == EnqueueResult.Requeued }

    /** What the destination calls this recording, once some of it has been sent there. */
    suspend fun uploadId(recordingId: String): String? =
        outbox.latestFor(recordingId, OperationType.UPLOAD_RECORDING.name)?.let(::uploadIdOf)
}

private fun cursorOf(op: OutboxEntity): UploadCursor =
    op.remoteCursorJson?.let { cursorJson.decodeFromString(UploadCursor.serializer(), it) } ?: UploadCursor()

private fun uploadIdOf(op: OutboxEntity): String? = cursorOf(op).uploadId

sealed interface EnqueueResult {
    data object Queued : EnqueueResult
    data object Requeued : EnqueueResult
    data class AlreadyQueued(val state: SyncState) : EnqueueResult
    data object StillRecording : EnqueueResult
    /** Marked "only on this phone": never queued, whoever asks. */
    data object LocalOnly : EnqueueResult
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
    private val transcripts: TranscriptDao,
    private val api: IngestApi,
    private val filesRoot: File,
    private val destinationName: () -> String,
    private val backoff: Backoff = Backoff(),
    private val pollIntervalMs: Long = 3_000,
    /** A recording's notes have arrived. */
    private val onProcessed: suspend (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Processes everything currently due. Returns the number of operations touched. */
    suspend fun runOnce(): Int {
        val due = outbox.due(clock())
        due.forEach { op -> if (op.type == OperationType.UPLOAD_RECORDING) step(op) }
        return due.size
    }

    /** When there is next something to do. Filing that couldn't be done is tried again hourly. */
    suspend fun nextDueAt(): Long? =
        listOfNotNull(outbox.nextDueAt(), if (recordings.toFile().isNotEmpty()) clock() + FILING_RETRY_MS else null).minOrNull()

    /**
     * Tells Foundry which client each sent recording belongs to. Separate from the upload, so
     * choosing a client late works and a refusal never costs the recording.
     */
    suspend fun fileClients() {
        for (rec in recordings.toFile()) {
            val op = outbox.latestFor(rec.id, OperationType.UPLOAD_RECORDING.name) ?: continue
            val uploadId = uploadIdOf(op) ?: continue
            try {
                api.fileUnder(uploadId, rec.clientId)
                recordings.markClientSent(rec.id, rec.clientId, null)
            } catch (e: IngestHttpException) {
                // 401 clears on signing in, 404 is a Foundry that can't file yet, 409 is one still finishing the upload.
                if (e.status == 404 && isGone(op)) forgetRemote(rec.id)
                else if (!e.retryable && e.status !in setOf(401, 404, 409)) recordings.markClientSent(rec.id, rec.clientId, "Foundry wouldn't file it there. You may no longer have access to that client.")
            } catch (_: IOException) {
                return // offline: the rest would fail too
            }
        }
    }

    /** A 404 can also be a Foundry too old for the call. Every Foundry can answer for the job. */
    private suspend fun isGone(op: OutboxEntity): Boolean {
        val job = cursorOf(op).jobId ?: return false
        return try { api.job(job); false } catch (e: IngestHttpException) { e.status == 404 } catch (_: IOException) { false }
    }

    private suspend fun step(initial: OutboxEntity) {
        var op = initial
        val recordingId = op.subjectId ?: return fail(op, "Operation has no recording")
        val rec = recordings.get(recordingId) ?: return outbox.deleteFor(recordingId)
        if (rec.localOnly) {
            // Checked again here: it may have been marked after it was queued.
            outbox.update(op.copy(state = SyncState.CANCELLED, lastError = null))
            recordings.setSyncState(recordingId, SyncState.CANCELLED, clock())
            return
        }
        var cursor = cursorOf(op)
        try {
            if (cursor.jobId == null) {
                val segments = recordings.segments(recordingId).filter { it.complete && it.bytes > 0 }
                if (segments.isEmpty()) return fail(op, "Recording has no audio")

                op = save(op.copy(state = SyncState.UPLOADING), recordingId)
                if (stopped(op, recordingId)) return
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
                    cursor = cursor.copy(uploadId = session.uploadId, title = rec.title)
                    op = save(op.copy(remoteCursorJson = encode(cursor)), recordingId)
                }
                for (seg in recordings.segments(recordingId).filter { it.complete && it.bytes > 0 && !it.uploaded }) {
                    val file = File(filesRoot, seg.relativePath)
                    if (!file.exists()) return fail(op, "Segment ${seg.segmentIndex} is missing from storage")
                    if (stopped(op, recordingId)) return
                    api.putSegment(cursor.uploadId!!, seg.segmentIndex, file, seg.sha256!!)
                    recordings.markSegmentUploaded(recordingId, seg.segmentIndex)
                    // It's getting through: a long recording on a poor line isn't a failing one.
                    if (op.retryCount > 0) op = save(op.copy(retryCount = 0), recordingId)
                }
                if (stopped(op, recordingId)) return
                val done = api.complete(cursor.uploadId!!)
                cursor = cursor.copy(jobId = done.jobId)
                op = save(op.copy(state = SyncState.PROCESSING, remoteCursorJson = encode(cursor), retryCount = 0), recordingId, evenIfCancelled = true) // it has it now
            }
            val name = recordings.get(recordingId)?.title ?: return
            if (cursor.title != null && name != cursor.title) {
                sendName(cursor.uploadId!!, name)
                cursor = cursor.copy(title = name)
                op = save(op.copy(remoteCursorJson = encode(cursor)), recordingId)
            }
            val sent = sendTranscript(recordingId, cursor.uploadId)
            poll(op, recordingId, cursor.jobId!!, sent)
        } catch (e: IngestHttpException) {
            if (e.status == 404 && cursor.uploadId != null && cursor.jobId == null) {
                // Server expired the upload session: start a fresh one; verified segments are re-sent.
                recordings.resetUploaded(recordingId)
                retry(op.copy(remoteCursorJson = encode(UploadCursor())), recordingId, "Upload session expired; restarting")
            } else if (e.status == 404 && cursor.jobId != null) {
                forgetRemote(recordingId) // deleted in Foundry while it was being worked on
            } else if (e.retryable) {
                retry(op, recordingId, e.message ?: "Server error")
            } else {
                fail(op, if (e.status == 401 || e.status == 403) "$NOT_AUTHORISED by ${destinationName()}. Sign in again in Settings and it carries on from here." else e.message ?: "Rejected")
            }
        } catch (e: IOException) {
            retry(op, recordingId, "Network: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Someone pressed Cancel, kept it on this phone or deleted it since. Asked before every send, not just the first. */
    private suspend fun stopped(op: OutboxEntity, recordingId: String): Boolean {
        val rec = recordings.get(recordingId) ?: return true
        return rec.localOnly || outbox.latestFor(recordingId, op.type.name)?.state == SyncState.CANCELLED
    }

    private suspend fun forgetRemote(recordingId: String) {
        OutboxRepository(outbox, recordings, clock).forgetRemote(recordingId)
        inbox.deleteFor(recordingId)
        transcripts.markUnsent(recordingId)
    }

    /** A name Foundry won't take is left as it is there: it isn't worth failing a recording for. */
    private suspend fun sendName(uploadId: String, name: String) {
        try { api.rename(uploadId, name) } catch (e: IngestHttpException) { if (e.retryable) throw e }
    }

    /**
     * Hands over the transcript this phone made, once, so the notes don't wait for the server to
     * transcribe. Never fails the upload: if it is refused, the server's own transcript is used.
     */
    private suspend fun sendTranscript(recordingId: String, uploadId: String?): Handed {
        if (uploadId == null) return Handed.NOTHING
        if (recordings.get(recordingId)?.localOnly != false) return Handed.NOTHING
        val t = transcripts.get(recordingId)?.takeIf { it.state == TranscriptState.READY && !it.sent } ?: return Handed.NOTHING
        val lines = transcripts.lines(recordingId)
        if (lines.isEmpty()) { transcripts.markSent(t.recordingId, taken = false); return Handed.NOTHING }
        try {
            api.submitTranscript(uploadId, transcriptOf(lines, SpeakerNames.read(t.speakerNames)))
        } catch (e: IngestHttpException) {
            // 409: it already has one. Anything else that won't change by trying again is left alone too,
            // except 404, which is a Foundry that can't take transcripts yet.
            if (!e.retryable && e.status != 404 && e.status != 401) transcripts.markSent(recordingId, taken = false)
            return if (e.retryable) Handed.LATER else Handed.NOTHING
        } catch (_: IOException) {
            return Handed.LATER // still unsent, so the next poll tries again; if it did arrive, that gets a 409
        }
        transcripts.markSent(recordingId, taken = true)
        // Named while it was on its way: send the names after it.
        val now = SpeakerNames.read(transcripts.get(recordingId)?.speakerNames)
        val was = SpeakerNames.read(t.speakerNames)
        if (now != was) try {
            api.nameSpeakers(uploadId, (was.keys + now.keys).associate { SpeakerNames.voice(it) to now[it].orEmpty() })
        } catch (_: IOException) { } // the transcript is there, and they can be named again
        return Handed.OVER
    }

    /**
     * Foundry may have this phone's transcript though its answer never got here: a dropped line, or a
     * proxy that gave up while the notes were being written. Go by the words, so names still follow.
     */
    private suspend fun recognise(recordingId: String, theirs: String?) {
        val t = transcripts.get(recordingId)?.takeIf { it.state == TranscriptState.READY && !it.taken } ?: return
        val text = theirs?.replace(SPACE, " ") ?: return
        val lines = transcripts.lines(recordingId).map { it.text.trim().replace(SPACE, " ") }.filter { it.isNotEmpty() }
        if (lines.isNotEmpty() && lines.all { it in text }) transcripts.markSent(t.recordingId, taken = true)
    }

    /** How offering the phone's transcript went. [LATER]: it couldn't be sent just now, so don't wait as long as Foundry suggests. */
    private enum class Handed { NOTHING, OVER, LATER }

    private suspend fun poll(op: OutboxEntity, recordingId: String, jobId: String, transcript: Handed) {
        val status = api.job(jobId)
        when (status.state) {
            JobState.QUEUED, JobState.PROCESSING -> {
                val wait = when (transcript) {
                    Handed.OVER -> pollIntervalMs
                    Handed.LATER -> pollIntervalMs * 5
                    Handed.NOTHING -> status.retryAfterMs ?: pollIntervalMs
                }
                outbox.update(op.copy(retryCount = 0, lastError = null, nextAttemptAtEpochMs = clock() + wait))
            }
            JobState.FAILED -> fail(op, "Processing failed: ${status.error ?: "no reason given"}")
            JobState.COMPLETED -> {
                if (recordings.get(recordingId) == null) return // deleted while we asked
                val r = status.result
                recognise(recordingId, r?.transcript)
                r?.meetingId?.let { m -> recordings.get(recordingId)?.remoteId?.let { recordings.setMeeting(it, m) } }
                val body = buildString {
                    append(r?.summary?.ifBlank { null } ?: "The notes aren't written yet. Open it to see how far they've got.")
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
                // Deleting takes the recording first, then this. Gone by now means it may have missed this one.
                if (recordings.get(recordingId) == null) return inbox.deleteFor(recordingId)
                outbox.update(op.copy(state = SyncState.COMPLETED, lastError = null))
                recordings.setSyncState(recordingId, SyncState.COMPLETED, clock())
                if (!r?.summary.isNullOrBlank()) onProcessed(recordingId)
            }
        }
    }

    /** Keeps how far it got. Never puts back a send that has been cancelled, unless Foundry already has it all. */
    private suspend fun save(op: OutboxEntity, recordingId: String, evenIfCancelled: Boolean = false): OutboxEntity {
        if (!evenIfCancelled && stopped(op, recordingId)) return op.copy(state = SyncState.CANCELLED).also { if (recordings.get(recordingId) != null) outbox.update(it) }
        if (recordings.get(recordingId) == null) return op
        outbox.update(op)
        recordings.setSyncState(recordingId, op.state, clock())
        return op
    }

    private suspend fun retry(op: OutboxEntity, recordingId: String, reason: String) {
        val count = op.retryCount + 1
        if (backoff.shouldGiveUp(count)) return fail(op.copy(retryCount = count), "$GAVE_UP $count attempts. Last error: $reason")
        // A job already processing stays PROCESSING; anything earlier returns to QUEUED (resumable).
        val state = if (op.state == SyncState.PROCESSING) SyncState.PROCESSING else SyncState.QUEUED
        save(op.copy(state = state, retryCount = count, lastError = reason, nextAttemptAtEpochMs = clock() + backoff.delayMs(count - 1)), recordingId)
    }

    private suspend fun fail(op: OutboxEntity, reason: String) {
        // Deleted while it was being sent: there is nothing left to fail.
        if (op.subjectId?.let { recordings.get(it) } == null) return
        if (op.state != SyncState.PROCESSING && stopped(op, op.subjectId!!)) return
        outbox.update(op.copy(state = SyncState.FAILED, lastError = reason))
        op.subjectId?.let { recordings.setSyncState(it, SyncState.FAILED, clock()) }
    }

    private fun encode(c: UploadCursor) = cursorJson.encodeToString(UploadCursor.serializer(), c)

    private companion object { const val FILING_RETRY_MS = 60 * 60_000L; val SPACE = Regex("\\s+") }
}

/** Lines as the contract wants them: timed text, and one turn per run of the same speaker. */
internal fun transcriptOf(lines: List<TranscriptLineEntity>, names: Map<Int, String> = emptyMap()): TranscriptDto {
    val turns = ArrayList<SpeakerSpanDto>()
    for (l in lines) {
        val who = SpeakerNames.voice(l.speaker ?: continue)
        val last = turns.lastOrNull()
        if (last?.speaker == who) turns[turns.lastIndex] = last.copy(end = l.endMs / 1000.0)
        else turns += SpeakerSpanDto(l.startMs / 1000.0, l.endMs / 1000.0, who)
    }
    return TranscriptDto("en", lines.map { TextSpanDto(it.startMs / 1000.0, it.endMs / 1000.0, it.text) }, turns, names.mapKeys { SpeakerNames.voice(it.key) }.ifEmpty { null })
}
