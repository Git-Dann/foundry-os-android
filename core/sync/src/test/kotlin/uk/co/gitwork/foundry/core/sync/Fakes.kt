package uk.co.gitwork.foundry.core.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import uk.co.gitwork.foundry.core.database.*
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import java.io.File
import java.io.IOException

class FakeRecordingDao : RecordingDao {
    val recs = MutableStateFlow(mapOf<String, RecordingEntity>())
    val segs = mutableMapOf<Pair<String, Int>, AudioSegmentEntity>()
    override suspend fun upsert(recording: RecordingEntity) { recs.value = recs.value + (recording.id to recording) }
    override suspend fun upsertSegment(segment: AudioSegmentEntity) { segs[segment.recordingId to segment.segmentIndex] = segment }
    override suspend fun insertBookmark(bookmark: BookmarkEntity) {}
    override fun observeAll(): Flow<List<RecordingEntity>> = recs.map { it.values.toList() }
    override fun observe(id: String): Flow<RecordingEntity?> = recs.map { it[id] }
    override suspend fun get(id: String) = recs.value[id]
    override suspend fun byCaptureState(states: List<CaptureState>) = recs.value.values.filter { it.captureState in states }
    override suspend fun segments(id: String) = segs.values.filter { it.recordingId == id }.sortedBy { it.segmentIndex }
    override fun observeSegments(id: String): Flow<List<AudioSegmentEntity>> = MutableStateFlow(emptyList())
    override fun observeBookmarks(id: String): Flow<List<BookmarkEntity>> = MutableStateFlow(emptyList())
    override suspend fun setSyncState(id: String, state: SyncState, now: Long) { recs.value[id]?.let { upsert(it.copy(syncState = state)) } }
    override suspend fun setRemoteId(id: String, remoteId: String, now: Long) { recs.value[id]?.let { upsert(it.copy(remoteId = remoteId)) } }
    override suspend fun markSegmentUploaded(id: String, index: Int) { segs[id to index]?.let { segs[id to index] = it.copy(uploaded = true) } }
    override suspend fun resetUploaded(id: String) { segs.replaceAll { k, v -> if (k.first == id) v.copy(uploaded = false) else v } }
    override suspend fun clearRemote(id: String, now: Long) { recs.value[id]?.let { upsert(it.copy(remoteId = null, meetingId = null, syncState = SyncState.LOCAL, clientSent = it.clientId == null)) } }
    override suspend fun deleteSegment(id: String, index: Int) { segs.remove(id to index) }
    override suspend fun delete(id: String) { recs.value = recs.value - id }
    override suspend fun setLocalOnly(id: String, localOnly: Boolean, now: Long) { recs.value[id]?.let { upsert(it.copy(localOnly = localOnly)) } }
    override suspend fun setClient(id: String, clientId: String?, clientName: String?, now: Long) {
        recs.value[id]?.let { upsert(it.copy(clientId = clientId, clientName = clientName, clientSent = false, clientError = null)) }
    }
    override suspend fun markClientSent(id: String, clientId: String?, error: String?) {
        recs.value[id]?.takeIf { it.clientId == clientId }?.let { upsert(it.copy(clientSent = true, clientError = error)) }
    }
    override suspend fun matchFoundry(remoteId: String, meetingId: String, title: String, clientId: String?, clientName: String?) = Unit
    override suspend fun setMeeting(remoteId: String, meetingId: String) { recs.value.values.filter { it.remoteId == remoteId }.forEach { upsert(it.copy(meetingId = meetingId)) } }
    override suspend fun byRemoteId(remoteId: String) = recs.value.values.firstOrNull { it.remoteId == remoteId }
    override suspend fun setTitle(id: String, title: String, now: Long) { recs.value[id]?.let { upsert(it.copy(title = title)) } }
    override suspend fun toFile() = recs.value.values.filter { !it.clientSent && !it.localOnly && it.syncState in setOf(SyncState.PROCESSING, SyncState.COMPLETED) }
}

class FakeOutboxDao(private val now: () -> Long) : OutboxDao {
    val ops = linkedMapOf<String, OutboxEntity>()
    override suspend fun enqueue(op: OutboxEntity): Long {
        if (ops.values.any { it.idempotencyKey == op.idempotencyKey }) return -1
        ops[op.id] = op; return 1
    }
    override suspend fun update(op: OutboxEntity) { ops[op.id] = op }
    override suspend fun due(now: Long, limit: Int) = ops.values
        .filter { it.state in setOf(SyncState.QUEUED, SyncState.UPLOADING, SyncState.PROCESSING) && it.nextAttemptAtEpochMs <= now }
        .take(limit)
    override suspend fun nextDueAt() = ops.values
        .filter { it.state in setOf(SyncState.QUEUED, SyncState.UPLOADING, SyncState.PROCESSING) }
        .minOfOrNull { it.nextAttemptAtEpochMs }
    override fun observeAll(): Flow<List<OutboxEntity>> = MutableStateFlow(ops.values.toList())
    override suspend fun latestFor(subjectId: String, type: String) =
        ops.values.lastOrNull { it.subjectId == subjectId && it.type.name == type }
    override suspend fun failedWith(pattern: String) = ops.values.filter { it.state == SyncState.FAILED && it.lastError?.startsWith(pattern.removeSuffix("%")) == true }
    override suspend fun deleteFor(subjectId: String) { ops.values.removeAll { it.subjectId == subjectId } }
    override fun observePendingCount(): Flow<Int> = MutableStateFlow(0)
    override suspend fun makeDue(subjectId: String, now: Long) {
        ops.replaceAll { _, o -> if (o.subjectId == subjectId && !o.state.isTerminal) o.copy(nextAttemptAtEpochMs = now) else o }
    }
}

class FakeTranscriptDao : TranscriptDao() {
    val rows = linkedMapOf<String, TranscriptEntity>()
    val text = mutableMapOf<Pair<String, Int>, TranscriptLineEntity>()
    override suspend fun upsert(t: TranscriptEntity) { rows[t.recordingId] = t }
    override suspend fun get(id: String) = rows[id]
    override fun observe(id: String): Flow<TranscriptEntity?> = MutableStateFlow(rows[id])
    override fun observeAll(): Flow<List<TranscriptEntity>> = MutableStateFlow(rows.values.toList())
    override suspend fun next() = rows.values.firstOrNull { it.state == TranscriptState.QUEUED || it.state == TranscriptState.RUNNING }
    override suspend fun lines(id: String) = text.values.filter { it.recordingId == id }.sortedBy { it.lineIndex }
    override fun observeLines(id: String): Flow<List<TranscriptLineEntity>> = MutableStateFlow(emptyList())
    override suspend fun upsertLines(lines: List<TranscriptLineEntity>) { lines.forEach { text[it.recordingId to it.lineIndex] = it } }
    override suspend fun deleteLines(id: String) { text.keys.removeAll { it.first == id } }
    override suspend fun markUnsent(id: String) { rows[id]?.let { rows[id] = it.copy(sent = false, taken = false) } }
    override suspend fun markSent(id: String, taken: Boolean) { rows[id]?.let { rows[id] = it.copy(sent = true, taken = taken) } }
    override suspend fun setSpeakerNames(id: String, names: String?) { rows[id]?.let { rows[id] = it.copy(speakerNames = names) } }
    override suspend fun search(pattern: String, limit: Int) = emptyList<TranscriptHit>()
}

class FakeInboxDao : InboxDao {
    val items = linkedMapOf<String, InboxEntity>()
    override suspend fun insert(item: InboxEntity) { items.putIfAbsent(item.id, item) }
    override fun observeAll(): Flow<List<InboxEntity>> = MutableStateFlow(items.values.toList())
    override fun observeUnread(): Flow<Int> = MutableStateFlow(0)
    override suspend fun markRead(id: String) {}
    override suspend fun markReadFor(recordingId: String) {}
    override suspend fun deleteFor(recordingId: String) { items.values.removeAll { it.sourceRecordingId == recordingId } }
}

/** In-memory server honouring the contract, with fault injection. */
class FakeIngestApi : IngestApi {
    val sessions = mutableMapOf<String, String>() // idempotencyKey -> uploadId
    val received = mutableMapOf<String, MutableSet<Int>>()
    var putCalls = 0
    var afterPut: suspend () -> Unit = {}
    var completed = 0
    var jobFailure: IngestHttpException? = null
    val renamed = mutableListOf<String>()
    var duringJob: suspend () -> Unit = {}
    var failPutAtCall: Int? = null
    var httpFailure: IngestHttpException? = null
    var jobPollsBeforeDone = 1
    private var polls = 0
    var suggestMs = 1_000L
    var theirTranscript: String? = null

    override suspend fun createUpload(request: CreateUploadRequest): UploadSession {
        httpFailure?.let { throw it }
        val id = sessions.getOrPut(request.idempotencyKey) { "up-${sessions.size + 1}" }
        return UploadSession(id, "remote-${request.clientRecordingId}", received[id]?.toList() ?: emptyList())
    }
    override suspend fun putSegment(uploadId: String, index: Int, file: File, sha256: String) {
        putCalls++
        if (failPutAtCall == putCalls) throw IOException("connection reset")
        received.getOrPut(uploadId) { mutableSetOf() } += index
        afterPut()
    }
    val transcripts = mutableListOf<TranscriptDto>()
    var transcriptFailure: Exception? = null
    override suspend fun submitTranscript(uploadId: String, transcript: TranscriptDto) {
        transcriptFailure?.let { throw it }
        transcripts += transcript
        duringTranscript()
    }
    var duringTranscript: suspend () -> Unit = {}
    val named = mutableListOf<Map<String, String>>()
    override suspend fun nameSpeakers(uploadId: String, names: Map<String, String>) { named += names }
    val filed = mutableListOf<Pair<String, String?>>()
    var filingFailure: Exception? = null
    override suspend fun fileUnder(uploadId: String, clientId: String?) {
        filingFailure?.let { throw it }
        filed += uploadId to clientId
    }
    val deleted = mutableListOf<String>()
    override suspend fun rename(uploadId: String, title: String) { renamed += title }
    override suspend fun delete(uploadId: String): Boolean { deleted += uploadId; return true }
    override suspend fun complete(uploadId: String) = CompleteResponse("job-$uploadId").also { completed++ }
    override suspend fun job(jobId: String): JobStatus {
        jobFailure?.let { throw it }
        duringJob()
        return if (polls++ < jobPollsBeforeDone) JobStatus(jobId, JobState.PROCESSING, retryAfterMs = suggestMs)
        else JobStatus(jobId, JobState.COMPLETED, ProcessingResult("Voice note", "Receipt: 3 segments verified", "Fake", 3, 300, transcript = theirTranscript, meetingId = "m1"))
    }
}
