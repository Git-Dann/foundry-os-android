package uk.co.gitwork.foundry.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// Agent relay contract v1 (docs/api/foundry-os-agent-v1.md). The device only ever picks a named
// action a host has declared and fills its declared parameters. It never sends commands.

@Serializable data class AgentParam(val name: String, val maxLength: Int = 0)
@Serializable data class AgentAction(val id: String, val description: String = "", val risk: String = "SENSITIVE", val params: List<AgentParam> = emptyList())
@Serializable data class AgentHost(val hostId: String, val name: String, val actions: List<AgentAction> = emptyList(), val lastSeenAt: Long = 0, val online: Boolean = false)
@Serializable data class AgentHosts(val hosts: List<AgentHost> = emptyList())
@Serializable data class AgentEvent(val at: Long, val type: String, val message: String? = null)
@Serializable data class AgentResult(val exitCode: Int? = null, val output: String = "", val truncated: Boolean = false)
@Serializable data class AgentApproval(
    val id: String, val sessionId: String, val summary: String,
    /** Exact command the host will run. Shown verbatim on the device. */
    val detail: String,
    val risk: String = "SENSITIVE", val decision: String = "PENDING",
    val requestedAt: Long = 0, val expiresAt: Long = 0,
)
@Serializable data class AgentSession(
    val id: String, val hostId: String, val action: String, val args: Map<String, String> = emptyMap(),
    val state: String, val createdAt: Long = 0, val updatedAt: Long = 0,
    val events: List<AgentEvent> = emptyList(), val pendingApproval: AgentApproval? = null, val result: AgentResult? = null,
) {
    val isFinished get() = state in setOf("COMPLETED", "FAILED", "CANCELLED")
    val awaitingDecision get() = state == "WAITING_FOR_APPROVAL" && pendingApproval?.decision == "PENDING"
}
@Serializable data class CreateAgentSession(val idempotencyKey: String, val hostId: String, val action: String, val args: Map<String, String> = emptyMap())
@Serializable private data class Decision(val decision: String)

class AgentApi(
    private val baseUrl: () -> String,
    private val token: () -> String?,
    private val client: OkHttpClient = HttpIngestApi.defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    private val jsonType = "application/json".toMediaType()

    suspend fun hosts(): List<AgentHost> = get(url("hosts")) { json.decodeFromString(AgentHosts.serializer(), it).hosts }
    suspend fun session(id: String): AgentSession = get(url("sessions", id)) { json.decodeFromString(AgentSession.serializer(), it) }
    suspend fun create(req: CreateAgentSession): AgentSession =
        post(url("sessions"), json.encodeToString(CreateAgentSession.serializer(), req)) { json.decodeFromString(AgentSession.serializer(), it) }
    suspend fun cancel(id: String): AgentSession = post(url("sessions", id, "cancel"), "{}") { json.decodeFromString(AgentSession.serializer(), it) }
    suspend fun decide(approvalId: String, approve: Boolean): AgentApproval =
        post(url("approvals", approvalId), json.encodeToString(Decision.serializer(), Decision(if (approve) "APPROVE" else "DENY"))) {
            json.decodeFromString(AgentApproval.serializer(), it)
        }

    private fun url(vararg s: String): HttpUrl {
        val b = baseUrl().trimEnd('/').toHttpUrl().newBuilder().addPathSegments("api/os/v1/agent")
        s.forEach { b.addPathSegment(it) }
        return b.build()
    }
    private fun req(url: HttpUrl) = Request.Builder().url(url).header("Accept", "application/json")
    private suspend fun <T> get(url: HttpUrl, parse: (String) -> T) = exec(req(url).get().build(), parse)
    private suspend fun <T> post(url: HttpUrl, body: String, parse: (String) -> T) = exec(req(url).post(body.toRequestBody(jsonType)).build(), parse)
    private suspend fun <T> exec(r: Request, parse: (String) -> T): T = withContext(Dispatchers.IO) {
        // Bearer added here, on IO: fetching it may refresh over the network.
        val signed = token()?.let { r.newBuilder().header("Authorization", "Bearer $it").build() } ?: r
        client.newCall(signed).execute().use { res ->
            val body = res.body.string()
            if (!res.isSuccessful) throw IngestHttpException(res.code, body.take(200))
            parse(body)
        }
    }
}
