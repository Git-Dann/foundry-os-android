package uk.co.gitwork.foundry.core.model.sync

/**
 * A durable unit of work waiting to leave the device (spec §09).
 *
 * Every field in the spec's outbox list is represented. [payloadJson] holds a small,
 * typed JSON payload; large binaries (audio) are referenced by id, never inlined.
 */
data class OutboxOperation(
    val id: String,
    val createdAtEpochMs: Long,
    val workspaceId: String?,
    val type: OperationType,
    val payloadJson: String,
    val destination: ProcessingDestinationId,
    val state: SyncState,
    val retryCount: Int,
    /** Sent to the server on every attempt so retries never create duplicates. */
    val idempotencyKey: String,
    val lastError: String?,
    val nextAttemptAtEpochMs: Long,
    val requiredPermissions: Set<String>,
    val approval: ApprovalState,
)

enum class OperationType {
    UPLOAD_RECORDING,
    CREATE_NOTE,
    CREATE_TASK,
    ASK_QUESTION,
    AGENT_INSTRUCTION,
}

enum class ApprovalState { NOT_REQUIRED, PENDING, APPROVED, REJECTED }

/** Stable string id of a processing destination, e.g. "dev-ingest" or "foundry". */
@JvmInline
value class ProcessingDestinationId(val value: String)
