package uk.co.gitwork.foundry.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * HTTPS implementation of [IngestApi]. The bearer token is fetched per request so a
 * rotated or revoked token takes effect immediately. Response bodies are parsed leniently
 * (unknown fields ignored) so the server can add fields without breaking old clients.
 */
class HttpIngestApi(
    private val baseUrl: () -> String,
    private val token: () -> String?,
    private val client: OkHttpClient = defaultClient(),
) : IngestApi {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    /** Foundry writes the notes before it answers a transcript, which can take minutes. */
    private val slowClient by lazy { client.newBuilder().readTimeout(5, TimeUnit.MINUTES).build() }
    private val jsonType = "application/json".toMediaType()

    override suspend fun createUpload(request: CreateUploadRequest): UploadSession =
        call(post(url("uploads"), json.encodeToString(CreateUploadRequest.serializer(), request))) {
            json.decodeFromString(UploadSession.serializer(), it)
        }

    override suspend fun putSegment(uploadId: String, index: Int, file: File, sha256: String) {
        val req = authed(url("uploads", uploadId, "segments", index.toString()))
            .header("X-Content-SHA256", sha256)
            .put(file.asRequestBody("audio/wav".toMediaType()))
            .build()
        call(req) { }
    }

    override suspend fun complete(uploadId: String): CompleteResponse =
        call(post(url("uploads", uploadId, "complete"), "{}")) { json.decodeFromString(CompleteResponse.serializer(), it) }

    override suspend fun job(jobId: String): JobStatus =
        call(authed(url("jobs", jobId)).get().build()) { json.decodeFromString(JobStatus.serializer(), it) }

    override suspend fun submitTranscript(uploadId: String, transcript: TranscriptDto) =
        call(post(url("uploads", uploadId, "transcript"), json.encodeToString(TranscriptDto.serializer(), transcript)), slowClient) { }

    // Built by hand: this Json leaves nulls out, and here null means "no client".
    override suspend fun fileUnder(uploadId: String, clientId: String?) =
        call(authed(url("uploads", uploadId, "client")).put(clientBody(clientId).toRequestBody(jsonType)).build()) { }

    override suspend fun rename(uploadId: String, title: String) =
        call(authed(url("uploads", uploadId)).patch(titleBody(title).toRequestBody(jsonType)).build()) { }

    override suspend fun nameSpeakers(uploadId: String, names: Map<String, String>) =
        call(authed(url("uploads", uploadId)).patch(speakersBody(names).toRequestBody(jsonType)).build()) { }

    override suspend fun delete(uploadId: String): Boolean =
        call(authed(url("uploads", uploadId)).delete().build()) { json.decodeFromString(Deleted.serializer(), it).deleted }

    @kotlinx.serialization.Serializable private data class Deleted(val deleted: Boolean)

    private fun url(vararg segments: String): HttpUrl {
        val b = baseUrl().trimEnd('/').toHttpUrl().newBuilder().addPathSegments("api/os/v1")
        segments.forEach { b.addPathSegment(it) }
        return b.build()
    }

    private fun authed(url: HttpUrl): Request.Builder {
        // The bearer is added in call(), on the IO dispatcher: fetching it may refresh over the network.
        return Request.Builder().url(url).header("Accept", "application/json")
    }

    private fun post(url: HttpUrl, body: String) = authed(url).post(body.toRequestBody(jsonType)).build()

    private suspend fun <T> call(request: Request, http: OkHttpClient = client, parse: (String) -> T): T = withContext(Dispatchers.IO) {
        val signed = token()?.let { request.newBuilder().header("Authorization", "Bearer $it").build() } ?: request
        http.newCall(signed).execute().use { res: Response ->
            val body = res.body.string()
            if (!res.isSuccessful) throw IngestHttpException(res.code, errorMessage(body))
            // A proxy or captive portal can answer 200 with a page of its own: as good as unreachable.
            try { parse(body) } catch (_: IllegalArgumentException) { throw java.io.IOException("Foundry's answer couldn't be read") }
        }
    }

    private fun errorMessage(body: String): String =
        runCatching { json.parseToJsonElement(body).let { (it as kotlinx.serialization.json.JsonObject)["error"].toString().trim('"') } }
            .getOrNull()?.takeIf { it != "null" } ?: body.take(200)

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false) // retries are the outbox's job, with backoff
            // Servers hang up on a quiet connection (Node after 5 seconds). With no retry, reusing one would
            // tell someone they're offline when they aren't, so let go of it first.
            .connectionPool(ConnectionPool(5, 3, TimeUnit.SECONDS))
            .build()
    }
}
