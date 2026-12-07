package uk.co.gitwork.foundry.core.model.intelligence

/**
 * Pure routing decision engine. No I/O: it is given the catalogue and the current
 * context and returns a decision with a user-facing reason. That keeps every routing
 * rule unit-testable and identical across runtimes.
 *
 * Invariants (tested):
 *  - A policy never widens. LocalOnly never yields a non-ON_DEVICE destination, even offline.
 *  - Sensitivity is a hard ceiling, from both the destination and the workspace.
 *  - Unreachable-but-permitted destinations produce Queue, not a fallback elsewhere.
 */
class IntelligenceRouter(private val catalogue: List<DestinationDescriptor>) {

    fun decide(request: IntelligenceRequest, policy: RoutingPolicy, context: RoutingContext): RoutingDecision {
        val permitted = catalogue
            .filter { request.task in it.supportedTasks }
            .filter { it.supportedTools.containsAll(request.requiredTools) }
            .filter { request.sensitivity <= it.maxSensitivity }
            .filter { d ->
                val ceiling = context.workspaceLocalityCeiling[d.locality]
                ceiling == null || request.sensitivity <= ceiling
            }
            .filter { policyAllows(policy, it) }
            .sortedWith(compareBy({ localityRank(it.locality) }, { it.preference }))

        if (permitted.isEmpty()) {
            return RoutingDecision.Refuse(refusalReason(policy, request))
        }

        if (policy is RoutingPolicy.AskBeforeProcessing) {
            return RoutingDecision.AskUser(permitted, "You asked to approve where this is processed.")
        }

        val reachable = permitted.filter { isReachable(it, context) }
        if (policy is RoutingPolicy.QueueUntilConnected && !context.isOnline) {
            return RoutingDecision.Queue(permitted.first(), "Waiting for a connection, as set in your policy.")
        }
        val chosen = reachable.firstOrNull()
            ?: return RoutingDecision.Queue(
                permitted.first(),
                "${permitted.first().displayName} isn't reachable right now. Queued until it is.",
            )
        return RoutingDecision.Route(chosen, "Processed by ${chosen.displayName} (${describe(chosen.locality)}).")
    }

    private fun isReachable(d: DestinationDescriptor, context: RoutingContext): Boolean {
        if (d.id !in context.availableDestinationIds) return false
        return d.locality == Locality.ON_DEVICE || context.isOnline
    }

    private fun policyAllows(policy: RoutingPolicy, d: DestinationDescriptor): Boolean = when (policy) {
        RoutingPolicy.Automatic, RoutingPolicy.AskBeforeProcessing, RoutingPolicy.QueueUntilConnected -> true
        RoutingPolicy.LocalOnly -> d.locality == Locality.ON_DEVICE
        RoutingPolicy.FoundryOnly -> d.locality == Locality.FOUNDRY
        RoutingPolicy.PrivateInfrastructureOnly ->
            d.locality == Locality.ON_DEVICE || d.locality == Locality.PRIVATE_INFRASTRUCTURE
        is RoutingPolicy.SpecificDestination -> d.id == policy.destinationId
    }

    /** Under Automatic, prefer the most private place that can do the job. */
    private fun localityRank(l: Locality): Int = when (l) {
        Locality.ON_DEVICE -> 0
        Locality.PRIVATE_INFRASTRUCTURE -> 1
        Locality.FOUNDRY -> 2
        Locality.THIRD_PARTY -> 3
    }

    private fun refusalReason(policy: RoutingPolicy, request: IntelligenceRequest): String = when (policy) {
        RoutingPolicy.LocalOnly -> "Local-only is on, and nothing on this device can ${request.task.verb()} yet."
        RoutingPolicy.FoundryOnly -> "Foundry-only is on, and Foundry can't ${request.task.verb()} for this data."
        RoutingPolicy.PrivateInfrastructureOnly -> "Private-only is on, and none of your devices can ${request.task.verb()}."
        is RoutingPolicy.SpecificDestination -> "The chosen destination can't ${request.task.verb()} for this data."
        else -> "No permitted destination can ${request.task.verb()} for ${request.sensitivity.name.lowercase()} data."
    }

    private fun describe(l: Locality): String = when (l) {
        Locality.ON_DEVICE -> "on this device"
        Locality.PRIVATE_INFRASTRUCTURE -> "on your own infrastructure"
        Locality.FOUNDRY -> "on Gitwork Foundry"
        Locality.THIRD_PARTY -> "by a third-party provider"
    }

    private fun Task.verb(): String = when (this) {
        Task.TRANSCRIBE -> "transcribe"
        Task.SUMMARISE -> "summarise"
        Task.ANSWER -> "answer"
        Task.EXTRACT_ACTIONS -> "extract actions"
        Task.EMBED -> "index"
        Task.CLASSIFY_INTENT -> "classify"
        Task.RUN_AGENT -> "run an agent"
    }
}
