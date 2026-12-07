package uk.co.gitwork.foundry.core.model

/** A result that arrived for the user: a processing receipt, an agent result, an approval request. */
data class InboxItem(
    val id: String,
    val kind: InboxKind,
    val title: String,
    val body: String,
    val sourceRecordingId: String?,
    val destinationName: String,
    val receivedAtEpochMs: Long,
    val read: Boolean,
)

enum class InboxKind { PROCESSING_RESULT, AGENT_RESULT, APPROVAL_REQUEST, SYSTEM }
