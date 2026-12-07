package uk.co.gitwork.foundry.core.model.capture

import uk.co.gitwork.foundry.core.model.sync.SyncState

/** Why the user is capturing. Drives templates and later processing, never device behaviour. */
enum class CaptureMode(val label: String) {
    VOICE_NOTE("Voice note"),
    MEETING("Meeting"),
    INTERVIEW("Interview"),
    BRAIN_DUMP("Brain dump"),
    PRODUCT_IDEA("Product idea"),
    JOURNAL("Journal"),
    DEV_INSTRUCTION("Development instruction"),
    RESEARCH_QUESTION("Research question"),
    GENERAL("General recording"),
}

/** Local capture lifecycle. Separate from [SyncState], which is about leaving the device. */
enum class CaptureState {
    RECORDING,
    PAUSED,
    /** Process died or device restarted mid-recording. Segments were recovered on next launch. */
    RECOVERED,
    SAVED,
}

data class Recording(
    val id: String,
    val title: String,
    val mode: CaptureMode,
    val workspaceId: String?,
    val projectId: String?,
    val startedAtEpochMs: Long,
    val durationMs: Long,
    val captureState: CaptureState,
    val syncState: SyncState,
    val format: AudioFormatSpec,
    val segmentCount: Int,
    val totalBytes: Long,
)

data class AudioSegment(
    val recordingId: String,
    val index: Int,
    val relativePath: String,
    val bytes: Long,
    val durationMs: Long,
    /** Lowercase hex SHA-256 of the file as it exists on disk, computed when the segment is closed. */
    val sha256: String?,
    val complete: Boolean,
)

data class Bookmark(val recordingId: String, val offsetMs: Long, val label: String?)

/** Describes the encoded audio. v1 is PCM WAV (ADR-0005). */
data class AudioFormatSpec(
    val container: String,
    val codec: String,
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
) {
    val bytesPerSecond: Int get() = sampleRateHz * channels * bitsPerSample / 8

    companion object {
        val PCM_16K_MONO = AudioFormatSpec("wav", "pcm_s16le", 16_000, 1, 16)
    }
}
