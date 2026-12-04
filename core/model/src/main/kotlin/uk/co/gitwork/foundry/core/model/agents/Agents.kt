package uk.co.gitwork.foundry.core.model.agents

/** Agent lifecycle (spec §16). Only ever set from events the agent host actually emitted. */
enum class AgentState {
    AVAILABLE, OFFLINE, QUEUED, THINKING, WORKING, WAITING_FOR_INPUT,
    WAITING_FOR_APPROVAL, COMPLETED, FAILED, PAUSED, CANCELLED,
}

enum class ApprovalRisk { LOW, SENSITIVE, DESTRUCTIVE }

data class ApprovalRequest(
    val id: String,
    val agentSessionId: String,
    val summary: String,
    /** Exact command or diff the agent wants to run. Shown verbatim, never paraphrased. */
    val detail: String,
    val risk: ApprovalRisk,
    val requestedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
)
