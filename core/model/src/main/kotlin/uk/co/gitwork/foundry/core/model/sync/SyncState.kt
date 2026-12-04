package uk.co.gitwork.foundry.core.model.sync

/**
 * The single, user-visible lifecycle of anything that leaves the device.
 *
 * The UI must render these literally. Never show [COMPLETED] for something the remote
 * side has not confirmed, and never collapse [QUEUED] into "saved" wording that implies
 * processing happened (spec §09).
 */
enum class SyncState {
    /** Exists only on this device. Not queued for upload. */
    LOCAL,
    /** In the outbox, waiting for connectivity, constraints or its retry time. */
    QUEUED,
    /** Bytes are moving. */
    UPLOADING,
    /** Remote accepted the upload and is processing it. Result not yet available. */
    PROCESSING,
    /** Remote confirmed processing and the result is stored locally. */
    COMPLETED,
    /** Gave up after retries or hit a non-retryable error. User can retry. */
    FAILED,
    /** User cancelled. Terminal unless the user re-queues. */
    CANCELLED;

    val isTerminal: Boolean get() = this == COMPLETED || this == CANCELLED

    fun canTransitionTo(next: SyncState): Boolean = next in allowed.getValue(this)

    companion object {
        private val allowed: Map<SyncState, Set<SyncState>> = mapOf(
            LOCAL to setOf(QUEUED, CANCELLED),
            QUEUED to setOf(UPLOADING, FAILED, CANCELLED),
            // UPLOADING -> QUEUED: interrupted transfer, will resume.
            UPLOADING to setOf(QUEUED, PROCESSING, FAILED, CANCELLED),
            // PROCESSING -> QUEUED: remote lost the job, re-submit with the same idempotency key.
            PROCESSING to setOf(COMPLETED, FAILED, QUEUED),
            COMPLETED to emptySet(),
            FAILED to setOf(QUEUED, CANCELLED),
            CANCELLED to setOf(QUEUED),
        )
    }
}

class IllegalSyncTransition(from: SyncState, to: SyncState) :
    IllegalStateException("Illegal sync transition $from -> $to")

fun SyncState.transition(to: SyncState): SyncState {
    if (!canTransitionTo(to)) throw IllegalSyncTransition(this, to)
    return to
}
