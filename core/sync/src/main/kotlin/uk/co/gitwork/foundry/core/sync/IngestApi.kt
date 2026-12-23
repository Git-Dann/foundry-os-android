package uk.co.gitwork.foundry.core.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Foundry OS ingest contract v1 (docs/api/foundry-os-ingest-v1.openapi.yaml).
 *
 * Resumable at segment granularity: the server reports which segments it already holds,
 * so an interrupted upload resumes from the first missing one. Every segment carries its
 * SHA-256, which the server verifies before acknowledging. The whole upload is keyed by
 * an idempotency key, so retries never create a second recording.
 */
interface IngestApi {
    suspend fun createUpload(request: CreateUploadRequest): UploadSession
    suspend fun putSegment(uploadId: String, index: Int, file: File, sha256: String)
    suspend fun complete(uploadId: String): CompleteResponse
    suspend fun job(jobId: String): JobStatus
    /** The transcript this phone made, so the destination needn't. 409 when it already has one. */
    suspend fun submitTranscript(uploadId: String, transcript: TranscriptDto)
    /** Files an upload under a client, or under none. 409 until the upload is complete, 403 if they can't use that client. */
    suspend fun fileUnder(uploadId: String, clientId: String?)
    suspend fun rename(uploadId: String, title: String)
    /** Says who the voices in its transcript are. An empty name puts the number back. */
    suspend fun nameSpeakers(uploadId: String, names: Map<String, String>)
    /** Deletes it at the destination for good. False when this account has no such upload; 404 is a destination that can't delete yet. */
    suspend fun delete(uploadId: String): Boolean
}

/** Times in seconds, as the ingest contract has them. */
@Serializable
data class TranscriptDto(val language: String, val segments: List<TextSpanDto>, val turns: List<SpeakerSpanDto>, val names: Map<String, String>? = null)

@Serializable
data class TextSpanDto(val start: Double, val end: Double, val text: String)

@Serializable
data class SpeakerSpanDto(val start: Double, val end: Double, val speaker: String)

@Serializable
data class CreateUploadRequest(
    val idempotencyKey: String,
    val clientRecordingId: String,
    val title: String,
    val mode: String,
    val workspaceId: String? = null,
    val capturedAt: Long,
    val durationMs: Long,
    val format: FormatDto,
    val segments: List<SegmentManifest>,
)

@Serializable
data class FormatDto(val container: String, val codec: String, val sampleRateHz: Int, val channels: Int, val bitsPerSample: Int)

@Serializable
data class SegmentManifest(val index: Int, val bytes: Long, val sha256: String, val durationMs: Long)

@Serializable
data class UploadSession(
    val uploadId: String,
    val recordingId: String,
    /** Segment indexes the server already holds and has verified. */
    val receivedSegments: List<Int> = emptyList(),
)

@Serializable
data class CompleteResponse(val jobId: String)

@Serializable
data class JobStatus(
    val jobId: String,
    val state: JobState,
    val result: ProcessingResult? = null,
    val error: String? = null,
    /** Server hint for the next poll, in milliseconds. */
    val retryAfterMs: Long? = null,
)

@Serializable
enum class JobState {
    @SerialName("queued") QUEUED,
    @SerialName("processing") PROCESSING,
    @SerialName("completed") COMPLETED,
    @SerialName("failed") FAILED,
}

/**
 * The processing result. Every generated field is optional: a destination that cannot
 * transcribe returns a receipt only, and the client must not invent the rest (spec §11).
 */
@Serializable
data class ProcessingResult(
    val title: String,
    val summary: String,
    val processedBy: String,
    val verifiedSegments: Int,
    val totalBytes: Long,
    val transcript: String? = null,
    val actionItems: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val meetingId: String? = null,
)

/** Thrown for HTTP responses. [retryable] separates transient faults from permanent ones. */
class IngestHttpException(val status: Int, message: String) : Exception("HTTP $status: $message") {
    val retryable: Boolean get() = status == 408 || status == 425 || status == 429 || status >= 500
}
