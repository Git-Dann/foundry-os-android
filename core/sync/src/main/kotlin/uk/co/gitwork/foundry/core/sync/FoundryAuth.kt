package uk.co.gitwork.foundry.core.sync

import android.net.Uri
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * "Sign in with Foundry": OAuth 2.1 authorisation code with PKCE (S256), public client, no secret
 * in the app. The browser opens Foundry's consent page; Foundry redirects back to the app's own
 * scheme; the code is exchanged for a 1-hour access token and a 30-day rotating refresh token.
 * Both live in the Keystore-backed [SecretStore]. Nothing here is logged.
 *
 * Contract: docs/api/foundry-integration.md (client foundry-os-android, scope os).
 */
class FoundryAuth(
    private val secrets: Secrets,
    private val redirectUri: String,
    private val client: OkHttpClient = HttpIngestApi.defaultClient(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class TokenResponse(
        val access_token: String,
        val refresh_token: String? = null,
        val expires_in: Long = 3600,
    )

    @Serializable private data class Refusal(val error: String? = null)

    class AuthException(message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    val isSignedIn: Boolean get() = secrets.get(REFRESH) != null

    /** Step 1: the URL to open in the browser. Keeps the verifier and state until the redirect. */
    fun beginSignIn(baseUrl: String): String {
        val verifier = randomUrlSafe(48)
        val state = randomUrlSafe(16)
        secrets.put(VERIFIER, verifier)
        secrets.put(STATE, state)
        secrets.put(BASE, baseUrl.trimEnd('/'))
        return baseUrl.trimEnd('/').toHttpUrl().newBuilder()
            .addPathSegments("api/oauth/authorize")
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("scope", "os")
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", challengeOf(verifier))
            .addQueryParameter("code_challenge_method", "S256")
            .build().toString()
    }

    /** Step 2: the redirect came back. Blocking network call: call it off the main thread. */
    fun completeSignIn(redirect: Uri) {
        redirect.getQueryParameter("error")?.let { throw AuthException(redirect.getQueryParameter("error_description") ?: it) }
        val code = redirect.getQueryParameter("code") ?: throw AuthException("Foundry sent no code.")
        val expected = secrets.get(STATE)
        if (expected == null || redirect.getQueryParameter("state") != expected) throw AuthException("Sign-in didn't match. Try again.")
        val verifier = secrets.get(VERIFIER) ?: throw AuthException("Sign-in expired. Try again.")
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("client_id", CLIENT_ID)
            .add("code_verifier", verifier)
            .build()
        store(tokenCall(form))
        secrets.put(VERIFIER, null)
        secrets.put(STATE, null)
    }

    /** Foundry's base URL from the last sign-in, or null. */
    fun baseUrl(): String? = secrets.get(BASE)

    /**
     * A live access token, refreshed when it has under a minute left. Blocking: only call from a
     * background thread (the HTTP clients call it inside Dispatchers.IO). Null when signed out or
     * the refresh token was revoked. Throws [IOException] when Foundry couldn't be asked, or was
     * restarting: that says nothing about the sign-in, so it is kept, and the request that wanted
     * the token fails as an unreachable server would, to be tried again.
     */
    fun accessToken(): String? = synchronized(lock) {
        val access = secrets.get(ACCESS)
        val expires = secrets.get(EXPIRES)?.toLongOrNull() ?: 0
        if (access != null && clock() < expires - 60_000) return access
        val refresh = secrets.get(REFRESH) ?: return null
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .add("client_id", CLIENT_ID)
            .build()
        return try {
            store(tokenCall(form))
            secrets.get(ACCESS)
        } catch (e: AuthException) {
            clear() // revoked, expired or the person lost access: sign in again
            null
        }
    }

    /** Sign out: revoke on Foundry (best effort) and forget everything locally. */
    fun signOut() {
        val base = baseUrl()
        val refresh = secrets.get(REFRESH)
        if (base != null && refresh != null) {
            runCatching {
                val req = Request.Builder().url("$base/api/oauth/revoke")
                    .post(FormBody.Builder().add("token", refresh).add("client_id", CLIENT_ID).build()).build()
                client.newCall(req).execute().close()
            }
        }
        clear()
    }

    private fun tokenCall(form: FormBody): TokenResponse {
        val base = baseUrl() ?: throw AuthException("Not signed in.")
        val req = Request.Builder().url("$base/api/oauth/token").post(form).build()
        client.newCall(req).execute().use { res ->
            val body = res.body.string()
            // Only Foundry itself saying no is a no. A deploy, a proxy's page or a captive portal isn't.
            if (!res.isSuccessful) {
                val said = runCatching { json.decodeFromString(Refusal.serializer(), body).error }.getOrNull()
                throw if (res.code in 400..499 && said in REFUSED) AuthException("Foundry refused the sign-in.") else IOException("Foundry is unavailable (${res.code}).")
            }
            return try { json.decodeFromString(TokenResponse.serializer(), body) } catch (_: IllegalArgumentException) { throw IOException("Foundry's answer couldn't be read.") }
        }
    }

    private fun store(t: TokenResponse) {
        secrets.put(ACCESS, t.access_token)
        secrets.put(EXPIRES, (clock() + t.expires_in * 1000).toString())
        t.refresh_token?.let { secrets.put(REFRESH, it) }
    }

    private fun clear() {
        listOf(ACCESS, REFRESH, EXPIRES, VERIFIER, STATE).forEach { secrets.put(it, null) }
    }

    companion object {
        const val CLIENT_ID = "foundry-os-android"
        private val REFUSED = setOf("invalid_grant", "invalid_client", "unauthorized_client", "access_denied")
        private const val ACCESS = "foundry_access"
        private const val REFRESH = "foundry_refresh"
        private const val EXPIRES = "foundry_expires"
        private const val VERIFIER = "foundry_pkce_verifier"
        private const val STATE = "foundry_pkce_state"
        private const val BASE = "foundry_base"

        private val random = SecureRandom()

        fun randomUrlSafe(bytes: Int): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))

        /** RFC 7636 S256. */
        fun challengeOf(verifier: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }
}
