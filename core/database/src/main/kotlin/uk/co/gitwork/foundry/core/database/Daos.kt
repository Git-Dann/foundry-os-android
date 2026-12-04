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

    @Query("UPDATE audio_segments SET uploaded = 0 WHERE recordingId = :id")
    suspend fun resetUploaded(id: String)

    @Query("DELETE FROM audio_segments WHERE recordingId = :id AND segmentIndex = :index")
    suspend fun deleteSegment(id: String, index: Int)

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

    @Query("UPDATE inbox SET read = 1 WHERE id = :id")
    suspend fun markRead(id: String)
}
