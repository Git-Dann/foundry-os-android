package uk.co.gitwork.foundry.core.model.intelligence

/**
 * Provider-agnostic intelligence contracts (spec §13, ADR-0006).
 *
 * Features build an [IntelligenceRequest] and ask the router where it may go. They never
 * reference a provider SDK directly. Adapters (Foundry, local whisper.cpp, Anthropic,
 * a remote Mac host, ...) implement [IntelligenceDestination] in their own modules.
 */
enum class Intent { CAPTURE, ASK, CREATE, RESEARCH, REMEMBER, REVIEW, APPROVE, EXECUTE, AUTOMATE, COLLABORATE, LEARN }

enum class Task { TRANSCRIBE, SUMMARISE, ANSWER, EXTRACT_ACTIONS, EMBED, CLASSIFY_INTENT, RUN_AGENT }

/** How sensitive the data is. Higher sensitivity narrows where it may be processed. */
enum class DataSensitivity { PUBLIC, INTERNAL, CONFIDENTIAL, RESTRICTED }

/** Where processing physically happens. Shown to the user for every request. */
enum class Locality {
    ON_DEVICE,
    /** User's own machines: their Mac, a home server, a private workstation. */
    PRIVATE_INFRASTRUCTURE,
    /** Gitwork Foundry's own backend. */
    FOUNDRY,
    /** A third-party model provider (Anthropic, OpenAI, Google, ...). */
    THIRD_PARTY,
}

sealed interface RoutingPolicy {
    data object Automatic : RoutingPolicy
    data object LocalOnly : RoutingPolicy
    data object FoundryOnly : RoutingPolicy
    data object PrivateInfrastructureOnly : RoutingPolicy
    data class SpecificDestination(val destinationId: String) : RoutingPolicy
    data object AskBeforeProcessing : RoutingPolicy
    data object QueueUntilConnected : RoutingPolicy
}

data class IntelligenceRequest(
    val intent: Intent,
    val task: Task,
    val sensitivity: DataSensitivity,
    val workspaceId: String?,
    val requiredTools: Set<String> = emptySet(),
)

/** Static description of a destination. Availability is dynamic and supplied separately. */
data class DestinationDescriptor(
    val id: String,
    val displayName: String,
    val locality: Locality,
    val supportedTasks: Set<Task>,
    val maxSensitivity: DataSensitivity,
    val supportedTools: Set<String> = emptySet(),
    /** Lower is preferred when several destinations qualify under [RoutingPolicy.Automatic]. */
    val preference: Int = 100,
)

data class RoutingContext(
    val isOnline: Boolean,
    /** Destination ids currently reachable/loaded (model downloaded, host connected, ...). */
    val availableDestinationIds: Set<String>,
    /** Workspace administrators can cap sensitivity per locality. */
    val workspaceLocalityCeiling: Map<Locality, DataSensitivity> = emptyMap(),
)

sealed interface RoutingDecision {
    /** Process now at [destination]. [reason] is user-facing. */
    data class Route(val destination: DestinationDescriptor, val reason: String) : RoutingDecision
    /** Hold in the outbox; a destination exists but is not reachable now. */
    data class Queue(val candidate: DestinationDescriptor, val reason: String) : RoutingDecision
    /** Policy requires explicit user confirmation before any data leaves. */
    data class AskUser(val candidates: List<DestinationDescriptor>, val reason: String) : RoutingDecision
    /** No permitted destination exists. Never silently widened. */
    data class Refuse(val reason: String) : RoutingDecision
}

interface IntelligenceDestination {
    val descriptor: DestinationDescriptor
}
