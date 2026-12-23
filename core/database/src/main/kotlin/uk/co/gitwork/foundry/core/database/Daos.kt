package uk.co.gitwork.foundry.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.SyncState

@Dao
interface RecordingDao {
    @Upsert suspend fun upsert(recording: RecordingEntity)
    @Upsert suspend fun upsertSegment(segment: AudioSegmentEntity)
    @Insert suspend fun insertBookmark(bookmark: BookmarkEntity)

    @Query("SELECT * FROM recordings ORDER BY startedAtEpochMs DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE id = :id")
    fun observe(id: String): Flow<RecordingEntity?>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun get(id: String): RecordingEntity?

    @Query("SELECT * FROM recordings WHERE captureState IN (:states)")
    suspend fun byCaptureState(states: List<CaptureState>): List<RecordingEntity>

    @Query("SELECT * FROM audio_segments WHERE recordingId = :id ORDER BY segmentIndex")
    suspend fun segments(id: String): List<AudioSegmentEntity>

    @Query("SELECT * FROM audio_segments WHERE recordingId = :id ORDER BY segmentIndex")
    fun observeSegments(id: String): Flow<List<AudioSegmentEntity>>

    @Query("SELECT * FROM bookmarks WHERE recordingId = :id ORDER BY offsetMs")
    fun observeBookmarks(id: String): Flow<List<BookmarkEntity>>

    @Query("UPDATE recordings SET syncState = :state, updatedAtEpochMs = :now WHERE id = :id")
    suspend fun setSyncState(id: String, state: SyncState, now: Long)

    @Query("UPDATE recordings SET remoteId = :remoteId, updatedAtEpochMs = :now WHERE id = :id")
    suspend fun setRemoteId(id: String, remoteId: String, now: Long)

    @Query("UPDATE audio_segments SET uploaded = 1 WHERE recordingId = :id AND segmentIndex = :index")
    suspend fun markSegmentUploaded(id: String, index: Int)

    /** As if it had never been sent. Its client stays, to be told again if it is. */
    @Query("UPDATE recordings SET remoteId = NULL, meetingId = NULL, syncState = 'LOCAL', clientSent = (clientId IS NULL), updatedAtEpochMs = :now WHERE id = :id")
    suspend fun clearRemote(id: String, now: Long)

    @Query("UPDATE audio_segments SET uploaded = 0 WHERE recordingId = :id")
    suspend fun resetUploaded(id: String)

    @Query("DELETE FROM audio_segments WHERE recordingId = :id AND segmentIndex = :index")
    suspend fun deleteSegment(id: String, index: Int)

    @Query("UPDATE recordings SET localOnly = :localOnly, updatedAtEpochMs = :now WHERE id = :id")
    suspend fun setLocalOnly(id: String, localOnly: Boolean, now: Long)

    @Query("UPDATE recordings SET clientId = :clientId, clientName = :clientName, clientSent = 0, clientError = NULL, updatedAtEpochMs = :now WHERE id = :id")
    suspend fun setClient(id: String, clientId: String?, clientName: String?, now: Long)

    /** Only if it is still [clientId]: a choice made while the last one was being sent is left to send. */
    @Query("UPDATE recordings SET clientSent = 1, clientError = :error WHERE id = :id AND clientId IS :clientId")
    suspend fun markClientSent(id: String, clientId: String?, error: String?)

    /** Already with Foundry, but it hasn't been told where to file them. */
    @Query("SELECT * FROM recordings WHERE clientSent = 0 AND localOnly = 0 AND syncState IN ('PROCESSING','COMPLETED')")
    suspend fun toFile(): List<RecordingEntity>

    @Query("UPDATE recordings SET meetingId = :meetingId WHERE remoteId = :remoteId AND meetingId IS NOT :meetingId")
    suspend fun setMeeting(remoteId: String, meetingId: String)

    /** What Foundry now has for a recording, so a change made on the web shows here. A choice still to be sent wins. */
    @Query("UPDATE recordings SET meetingId = :meetingId, title = :title, clientId = :clientId, clientName = :clientName, clientError = NULL WHERE remoteId = :remoteId AND clientSent = 1 AND syncState = 'COMPLETED'")
    suspend fun matchFoundry(remoteId: String, meetingId: String, title: String, clientId: String?, clientName: String?)

    @Query("SELECT * FROM recordings WHERE remoteId = :remoteId LIMIT 1")
    suspend fun byRemoteId(remoteId: String): RecordingEntity?

    @Query("UPDATE recordings SET title = :title, updatedAtEpochMs = :now WHERE id = :id")
    suspend fun setTitle(id: String, title: String, now: Long)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(op: OutboxEntity): Long

    @Upsert suspend fun update(op: OutboxEntity)

    @Query("SELECT * FROM outbox WHERE state IN ('QUEUED','UPLOADING','PROCESSING') AND nextAttemptAtEpochMs <= :now ORDER BY createdAtEpochMs LIMIT :limit")
    suspend fun due(now: Long, limit: Int = 10): List<OutboxEntity>

    @Query("SELECT MIN(nextAttemptAtEpochMs) FROM outbox WHERE state IN ('QUEUED','UPLOADING','PROCESSING')")
    suspend fun nextDueAt(): Long?

    @Query("SELECT * FROM outbox ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE subjectId = :subjectId AND type = :type ORDER BY createdAtEpochMs DESC LIMIT 1")
    suspend fun latestFor(subjectId: String, type: String): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE state = 'FAILED' AND lastError LIKE :pattern")
    suspend fun failedWith(pattern: String): List<OutboxEntity>

    @Query("DELETE FROM outbox WHERE subjectId = :subjectId")
    suspend fun deleteFor(subjectId: String)

    /** Something changed (a transcript is ready): try this one again straight away. */
    @Query("UPDATE outbox SET nextAttemptAtEpochMs = :now WHERE subjectId = :subjectId AND state IN ('QUEUED','UPLOADING','PROCESSING')")
    suspend fun makeDue(subjectId: String, now: Long)

    @Query("SELECT COUNT(*) FROM outbox WHERE state IN ('QUEUED','UPLOADING','PROCESSING')")
    fun observePendingCount(): Flow<Int>
}

@Dao
interface InboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: InboxEntity)

    @Query("SELECT * FROM inbox ORDER BY receivedAtEpochMs DESC")
    fun observeAll(): Flow<List<InboxEntity>>

    @Query("SELECT COUNT(*) FROM inbox WHERE read = 0")
    fun observeUnread(): Flow<Int>

    @Query("UPDATE inbox SET read = 1 WHERE sourceRecordingId = :recordingId")
    suspend fun markReadFor(recordingId: String)

    @Query("DELETE FROM inbox WHERE sourceRecordingId = :recordingId")
    suspend fun deleteFor(recordingId: String)

    @Query("UPDATE inbox SET read = 1 WHERE id = :id")
    suspend fun markRead(id: String)
}

/** A place in a recording whose words matched a search. */
data class TranscriptHit(val recordingId: String, val title: String, val startedAtEpochMs: Long, val startMs: Long, val text: String)

@Dao
abstract class TranscriptDao {
    @Upsert abstract suspend fun upsert(t: TranscriptEntity)

    @Query("SELECT * FROM transcripts WHERE recordingId = :id")
    abstract suspend fun get(id: String): TranscriptEntity?

    @Query("SELECT * FROM transcripts WHERE recordingId = :id")
    abstract fun observe(id: String): Flow<TranscriptEntity?>

    @Query("SELECT * FROM transcripts")
    abstract fun observeAll(): Flow<List<TranscriptEntity>>

    /** RUNNING is included: only one worker runs, so a RUNNING row it finds was left by one that died. */
    @Query("SELECT * FROM transcripts WHERE state IN ('QUEUED','RUNNING') ORDER BY updatedAtEpochMs LIMIT 1")
    abstract suspend fun next(): TranscriptEntity?

    @Query("SELECT * FROM transcript_lines WHERE recordingId = :id ORDER BY lineIndex")
    abstract suspend fun lines(id: String): List<TranscriptLineEntity>

    @Query("SELECT * FROM transcript_lines WHERE recordingId = :id ORDER BY lineIndex")
    abstract fun observeLines(id: String): Flow<List<TranscriptLineEntity>>

    @Upsert abstract suspend fun upsertLines(lines: List<TranscriptLineEntity>)

    @Query("DELETE FROM transcript_lines WHERE recordingId = :id")
    abstract suspend fun deleteLines(id: String)

    @Query("UPDATE transcripts SET sent = 0, taken = 0 WHERE recordingId = :id")
    abstract suspend fun markUnsent(id: String)

    /** [taken]: Foundry's transcript is now this one, rather than one it had already. */
    @Query("UPDATE transcripts SET sent = 1, taken = :taken WHERE recordingId = :id")
    abstract suspend fun markSent(id: String, taken: Boolean)

    @Query("UPDATE transcripts SET speakerNames = :names WHERE recordingId = :id")
    abstract suspend fun setSpeakerNames(id: String, names: String?)

    /** Text and progress together, so a killed worker never repeats or skips a line. */
    @Transaction
    open suspend fun save(t: TranscriptEntity, lines: List<TranscriptLineEntity>) {
        upsertLines(lines)
        upsert(t)
    }

    /** [pattern] is a LIKE pattern with \ as its escape. */
    @Query(
        "SELECT r.id AS recordingId, r.title AS title, r.startedAtEpochMs AS startedAtEpochMs, l.startMs AS startMs, l.text AS text " +
            "FROM transcript_lines l JOIN recordings r ON r.id = l.recordingId " +
            "WHERE l.text LIKE :pattern ESCAPE '\\' ORDER BY r.startedAtEpochMs DESC, l.lineIndex LIMIT :limit",
    )
    abstract suspend fun search(pattern: String, limit: Int = 30): List<TranscriptHit>
}
