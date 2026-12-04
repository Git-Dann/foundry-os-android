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
    override suspend fun deleteSegment(id: String, index: Int) { segs.remove(id to index) }
    override suspend fun delete(id: String) { recs.value = recs.value - id }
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
    override fun observePendingCount(): Flow<Int> = MutableStateFlow(0)
}

class FakeInboxDao : InboxDao {
    val items = linkedMapOf<String, InboxEntity>()
    override suspend fun insert(item: InboxEntity) { items.putIfAbsent(item.id, item) }
    override fun observeAll(): Flow<List<InboxEntity>> = MutableStateFlow(items.values.toList())
    override fun observeUnread(): Flow<Int> = MutableStateFlow(0)
    override suspend fun markRead(id: String) {}
}

/** In-memory server honouring the contract, with fault injection. */
class FakeIngestApi : IngestApi {
    val sessions = mutableMapOf<String, String>() // idempotencyKey -> uploadId
    val received = mutableMapOf<String, MutableSet<Int>>()
    var putCalls = 0
    var failPutAtCall: Int? = null
    var httpFailure: IngestHttpException? = null
    var jobPollsBeforeDone = 1
    private var polls = 0

    override suspend fun createUpload(request: CreateUploadRequest): UploadSession {
        httpFailure?.let { throw it }
        val id = sessions.getOrPut(request.idempotencyKey) { "up-${sessions.size + 1}" }
        return UploadSession(id, "remote-${request.clientRecordingId}", received[id]?.toList() ?: emptyList())
    }
    override suspend fun putSegment(uploadId: String, index: Int, file: File, sha256: String) {
        putCalls++
        if (failPutAtCall == putCalls) throw IOException("connection reset")
        received.getOrPut(uploadId) { mutableSetOf() } += index
    }
    override suspend fun complete(uploadId: String) = CompleteResponse("job-$uploadId")
    override suspend fun job(jobId: String): JobStatus =
        if (polls++ < jobPollsBeforeDone) JobStatus(jobId, JobState.PROCESSING, retryAfterMs = 1000)
        else JobStatus(jobId, JobState.COMPLETED, ProcessingResult("Voice note", "Receipt: 3 segments verified", "Fake", 3, 300))
}
