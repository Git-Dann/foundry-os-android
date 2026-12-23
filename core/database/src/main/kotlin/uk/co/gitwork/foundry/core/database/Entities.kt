package uk.co.gitwork.foundry.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.capture.CaptureState
import uk.co.gitwork.foundry.core.model.sync.ApprovalState
import uk.co.gitwork.foundry.core.model.sync.OperationType
import uk.co.gitwork.foundry.core.model.sync.SyncState

/**
 * Ownership (docs/architecture/data-model.md): recordings and segments are LOCAL CANONICAL —
 * the device is the source of truth until Foundry acknowledges them. Remote ids are stored
 * alongside, never replacing the local id.
 */
@Entity(tableName = "recordings", indices = [Index("syncState"), Index("startedAtEpochMs")])
data class RecordingEntity(
    @PrimaryKey val id: String,
    val title: String,
    val mode: CaptureMode,
    val workspaceId: String?,
    val projectId: String?,
    val startedAtEpochMs: Long,
    val durationMs: Long,
    val captureState: CaptureState,
    val syncState: SyncState,
    val container: String,
    val codec: String,
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    /** Id assigned by the processing destination after upload. */
    val remoteId: String?,
    val updatedAtEpochMs: Long,
    /** Never leaves the phone. Enforced by the outbox, both when queuing and when sending. */
    @ColumnInfo(defaultValue = "0") val localOnly: Boolean = false,
    /** The Foundry client it's filed under, if any. [clientName] is only for showing. */
    val clientId: String? = null,
    val clientName: String? = null,
    /** Foundry knows where it's filed (or there has been nothing to tell it). */
    @ColumnInfo(defaultValue = "1") val clientSent: Boolean = true,
    /** Why Foundry wouldn't file it there. */
    val clientError: String? = null,
    /** The meeting Foundry made of it, where its notes are. */
    val meetingId: String? = null,
)

@Entity(
    tableName = "audio_segments",
    primaryKeys = ["recordingId", "segmentIndex"],
    foreignKeys = [ForeignKey(RecordingEntity::class, ["id"], ["recordingId"], onDelete = ForeignKey.CASCADE)],
)
data class AudioSegmentEntity(
    val recordingId: String,
    val segmentIndex: Int,
    val relativePath: String,
    val bytes: Long,
    val durationMs: Long,
    val sha256: String?,
    val complete: Boolean,
    /** Set once the destination has verified this segment's hash. Enables resumable upload. */
    val uploaded: Boolean,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [ForeignKey(RecordingEntity::class, ["id"], ["recordingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recordingId")],
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val recordingId: String,
    val offsetMs: Long,
    val label: String?,
)

@Entity(
    tableName = "outbox",
    indices = [Index("state", "nextAttemptAtEpochMs"), Index(value = ["idempotencyKey"], unique = true), Index("subjectId")],
)
data class OutboxEntity(
    @PrimaryKey val id: String,
    val createdAtEpochMs: Long,
    val workspaceId: String?,
    val type: OperationType,
    /** Local id of the thing this operation acts on (e.g. a recording id). */
    val subjectId: String?,
    val payloadJson: String,
    val destination: String,
    val state: SyncState,
    val retryCount: Int,
    val idempotencyKey: String,
    val lastError: String?,
    val nextAttemptAtEpochMs: Long,
    /** Comma-separated permission names. */
    val requiredPermissions: String,
    val approval: ApprovalState,
    /** Opaque per-destination progress (upload session id, job id) so work resumes after a restart. */
    val remoteCursorJson: String?,
)

@Entity(tableName = "inbox", indices = [Index("receivedAtEpochMs")])
data class InboxEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val title: String,
    val body: String,
    val sourceRecordingId: String?,
    val destinationName: String,
    val receivedAtEpochMs: Long,
    val read: Boolean,
)

enum class TranscriptState { QUEUED, RUNNING, READY, FAILED }

/** The transcript this phone made itself, and how far it has got. Its text is in [TranscriptLineEntity]. */
@Entity(
    tableName = "transcripts",
    foreignKeys = [ForeignKey(RecordingEntity::class, ["id"], ["recordingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("state")],
)
data class TranscriptEntity(
    @PrimaryKey val recordingId: String,
    val state: TranscriptState,
    /** Audio transcribed so far. A restart carries on from here. */
    val progressMs: Long,
    /** Time spent working, for the "took" line. */
    val workMs: Long,
    val attempts: Int,
    val error: String?,
    /** Foundry has it (or no longer needs it). */
    val sent: Boolean,
    val updatedAtEpochMs: Long,
    /** Who each speaker is, as [SpeakerNames] writes it. */
    val speakerNames: String? = null,
    /** Foundry's transcript is this one, so its speakers are the same people. Not so if it had already made its own. */
    @ColumnInfo(defaultValue = "0") val taken: Boolean = false,
)

@Entity(
    tableName = "transcript_lines",
    primaryKeys = ["recordingId", "lineIndex"],
    foreignKeys = [ForeignKey(RecordingEntity::class, ["id"], ["recordingId"], onDelete = ForeignKey.CASCADE)],
)
data class TranscriptLineEntity(
    val recordingId: String,
    val lineIndex: Int,
    val startMs: Long,
    val endMs: Long,
    /** 1-based, or null when speakers weren't worked out. */
    val speaker: Int?,
    val text: String,
)
