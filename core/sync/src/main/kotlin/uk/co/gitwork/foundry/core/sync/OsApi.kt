package uk.co.gitwork.foundry.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// Foundry's /api/os/v1 beyond ingest: the processed meetings, the assistant, memory, briefings,
// and registering an agent host. See docs/api/foundry-integration.md. Parsing is lenient so
// Foundry can add fields without breaking older phones.

@Serializable data class OsMeetingSummary(
    val id: String, val title: String, val startedAt: String? = null, val durationMs: Long? = null,
    val status: String, val summary: String? = null, val client: OsClient? = null,
    val osUpload: OsUploadRef? = null,
)
/** The upload it was made from, which is how a phone recognises its own recording. */
@Serializable data class OsUploadRef(val id: String)
@Serializable data class OsClient(val id: String, val name: String)
@Serializable data class OsClients(val clients: List<OsClient> = emptyList())
@Serializable data class OsMeetingList(val meetings: List<OsMeetingSummary> = emptyList())
@Serializable data class OsActionItem(
    val id: String, val title: String? = null, val text: String, val owner: String? = null,
    val dueDate: String? = null, val done: Boolean = false,
)
@Serializable data class OsTranscriptLine(val speaker: String, val text: String, val startTime: Double = 0.0, val voice: String? = null)
@Serializable data class OsPerson(val name: String, val speakerLabel: String? = null, val role: String? = null, val evidence: String = "")
@Serializable data class OsDate(val date: String? = null, val text: String, val what: String = "")
@Serializable data class OsText(val text: String)
@Serializable data class OsAnalysis(
    val people: List<OsPerson> = emptyList(), val dates: List<OsDate> = emptyList(),
    val followUps: List<OsText> = emptyList(), val openQuestions: List<OsText> = emptyList(),
)
@Serializable data class OsMeeting(
    val id: String, val title: String, val startedAt: String? = null, val durationMs: Long? = null,
    val status: String, val summary: String? = null, val decisions: List<String>? = null,
    val analysis: OsAnalysis? = null, val transcriptData: List<OsTranscriptLine>? = null,
    val summaryError: String? = null, val actionItems: List<OsActionItem> = emptyList(),
    val client: OsClient? = null, val osUpload: OsUploadRef? = null,
)

/** One of the person's own open tasks. [status] is Foundry's column: BACKLOG, TODO, DOING, IN_REVIEW. */
@Serializable data class OsTask(
    val id: String, val title: String, val client: String? = null, val status: String = "TODO", val priority: String? = null,
    val blocked: Boolean = false, val dueDate: String? = null, val url: String? = null,
)
/** [more]: there are others beyond these, which Foundry on the web shows. */
@Serializable data class OsTasks(val tasks: List<OsTask> = emptyList(), val more: Boolean = false)
/** [was]: where it came from, so Undo can put it back there. */
@Serializable data class OsTaskMoved(val id: String, val status: String, val was: String)
@Serializable private data class StatusBody(val status: String)

@Serializable data class ChatTurn(val role: String, val text: String)
@Serializable data class PendingAction(val id: String, val tool: String, val summary: String, val expiresAt: String)
@Serializable data class PhoneAction(val type: String, val text: String? = null, val at: String? = null, val mode: String? = null, val title: String? = null)
@Serializable data class AssistantReply(
    val text: String = "", val pendingAction: PendingAction? = null,
    val phoneActions: List<PhoneAction> = emptyList(), val outcome: String = "answered",
)
@Serializable data class Memory(val id: String, val text: String, val createdAt: String? = null)
@Serializable data class Memories(val memories: List<Memory> = emptyList())
@Serializable data class IssuedHost(val hostId: String, val name: String, val token: String)

@Serializable data class PushConfig(val vapidPublicKey: String? = null)
@Serializable private data class PushBody(val endpoint: String, val p256dh: String, val auth: String)
@Serializable private data class EndpointBody(val endpoint: String)
@Serializable private data class ChatBody(val messages: List<ChatTurn>)
@Serializable private data class ApproveBody(val approve: Boolean)
@Serializable private data class DoneBody(val done: Boolean)
@Serializable private data class TextBody(val text: String)
@Serializable private data class NameBody(val name: String)

internal fun clientBody(clientId: String?): String =
    kotlinx.serialization.json.JsonObject(mapOf("clientId" to kotlinx.serialization.json.JsonPrimitive(clientId))).toString()

internal fun speakersBody(names: Map<String, String>): String =
    buildJsonObject { put("speakers", buildJsonObject { names.forEach { (voice, name) -> put(voice, name) } }) }.toString()
internal fun titleBody(title: String): String =
    kotlinx.serialization.json.JsonObject(mapOf("title" to kotlinx.serialization.json.JsonPrimitive(title))).toString()

class OsApi(
    private val baseUrl: () -> String,
    private val token: () -> String?,
    private val client: OkHttpClient = HttpIngestApi.defaultClient().newBuilder()
        .readTimeout(5, java.util.concurrent.TimeUnit.MINUTES) // an assistant turn can run several lookups
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    private val jsonType = "application/json".toMediaType()

    suspend fun meetings(): List<OsMeetingSummary> = send("GET", url("meetings")) { json.decodeFromString(OsMeetingList.serializer(), it).meetings }
    suspend fun meeting(id: String): OsMeeting = send("GET", url("meetings", id)) { json.decodeFromString(OsMeeting.serializer(), it) }
    /** The clients this person can file a recording under. 404 on an older Foundry. */
    suspend fun clients(): List<OsClient> = send("GET", url("clients")) { json.decodeFromString(OsClients.serializer(), it).clients }
    suspend fun fileMeeting(id: String, clientId: String?) = send("PATCH", url("meetings", id), clientBody(clientId)) { }
    suspend fun renameMeeting(id: String, title: String) = send("PATCH", url("meetings", id), titleBody(title)) { }
    suspend fun nameSpeakers(id: String, names: Map<String, String>) = send("PATCH", url("meetings", id), speakersBody(names)) { }
    suspend fun deleteMeeting(id: String) = send("DELETE", url("meetings", id)) { }
    suspend fun setDone(itemId: String, done: Boolean) =
        send("PATCH", url("action-items", itemId), json.encodeToString(DoneBody.serializer(), DoneBody(done))) { }

    suspend fun chat(history: List<ChatTurn>): AssistantReply =
        send("POST", url("assistant"), json.encodeToString(ChatBody.serializer(), ChatBody(history))) { json.decodeFromString(AssistantReply.serializer(), it) }
    suspend fun resolve(actionId: String, approve: Boolean): AssistantReply =
        send("POST", url("assistant", "actions", actionId), json.encodeToString(ApproveBody.serializer(), ApproveBody(approve))) {
            json.decodeFromString(AssistantReply.serializer(), it)
        }
    suspend fun briefing(): AssistantReply = send("GET", url("briefing")) { json.decodeFromString(AssistantReply.serializer(), it) }

    /** Today's meetings, the person's tasks and open action items, for the home screen. 404 on an older Foundry. */
    suspend fun today(): OsDay = send("GET", url("today")) { json.decodeFromString(OsDay.serializer(), it) }

    /** Every open task of the person's own, soonest due first. 404 on an older Foundry. */
    suspend fun tasks(): OsTasks = send("GET", url("tasks")) { json.decodeFromString(OsTasks.serializer(), it) }
    suspend fun moveTask(id: String, status: String): OsTaskMoved =
        send("PATCH", url("tasks", id), json.encodeToString(StatusBody.serializer(), StatusBody(status))) { json.decodeFromString(OsTaskMoved.serializer(), it) }
    /** The person's calendar for the next fortnight; only the calendar half of [OsDay] is filled in. */
    suspend fun calendar(): OsDay = send("GET", url("calendar")) { json.decodeFromString(OsDay.serializer(), it) }

    suspend fun memories(): List<Memory> = send("GET", url("memories")) { json.decodeFromString(Memories.serializer(), it).memories }
    suspend fun addMemory(text: String): Memory =
        send("POST", url("memories"), json.encodeToString(TextBody.serializer(), TextBody(text))) { json.decodeFromString(Memory.serializer(), it) }
    suspend fun deleteMemory(id: String) = send("DELETE", url("memories", id)) { }

    suspend fun registerHost(name: String): IssuedHost =
        send("POST", url("agent", "hosts"), json.encodeToString(NameBody.serializer(), NameBody(name))) { json.decodeFromString(IssuedHost.serializer(), it) }
    suspend fun revokeHost(hostId: String) = send("DELETE", url("agent", "hosts", hostId)) { }

    suspend fun pushConfig(): PushConfig = send("GET", url("push")) { json.decodeFromString(PushConfig.serializer(), it) }
    suspend fun registerPush(endpoint: String, p256dh: String, auth: String) =
        send("POST", url("push"), json.encodeToString(PushBody.serializer(), PushBody(endpoint, p256dh, auth))) { }
    suspend fun unregisterPush(endpoint: String) =
        send("DELETE", url("push"), json.encodeToString(EndpointBody.serializer(), EndpointBody(endpoint))) { }

    private fun url(vararg s: String): HttpUrl {
        val b = baseUrl().trimEnd('/').toHttpUrl().newBuilder().addPathSegments("api/os/v1")
        s.forEach { b.addPathSegment(it) }
        return b.build()
    }

    private suspend fun <T> send(method: String, url: HttpUrl, body: String? = null, parse: (String) -> T): T = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url).header("Accept", "application/json")
        token()?.let { b.header("Authorization", "Bearer $it") } // inside IO: may refresh over the network
        b.method(method, body?.toRequestBody(jsonType) ?: if (method == "GET" || method == "DELETE") null else "{}".toRequestBody(jsonType))
        client.newCall(b.build()).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) throw IngestHttpException(res.code, errorOf(text))
            try { parse(text) } catch (_: IllegalArgumentException) { throw java.io.IOException("Foundry's answer couldn't be read") }
        }
    }

    private fun errorOf(body: String): String = runCatching {
        (json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject)["error"]?.let { (it as JsonElement).toString().trim('"') }
    }.getOrNull() ?: body.take(200)
}
