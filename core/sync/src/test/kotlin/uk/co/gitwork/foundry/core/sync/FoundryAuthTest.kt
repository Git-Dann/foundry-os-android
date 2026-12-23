package uk.co.gitwork.foundry.core.sync

import java.io.IOException
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundryAuthTest {
    private class Held(vararg p: Pair<String, String>) : Secrets {
        val m = mutableMapOf(*p)
        override fun put(name: String, value: String?) { if (value.isNullOrEmpty()) m.remove(name) else m[name] = value }
        override fun get(name: String) = m[name]
    }
    private val server = MockWebServer().apply { start() }
    @After fun stop() = server.close()
    private fun held() = Held("foundry_base" to server.url("/").toString(), "foundry_refresh" to "r1", "foundry_access" to "old", "foundry_expires" to "0")
    private fun answer(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test fun `Foundry being down never signs anyone out`() {
        val secrets = held(); val auth = FoundryAuth(secrets, "x:/oauth/callback")
        answer(502, "<html>Bad gateway</html>")
        answer(503, """{"error":"service_unavailable"}""")
        answer(500, """{"error":"server_error"}""")
        answer(404, "<html>Not found</html>")
        answer(429, """{"error":"Too many requests"}""")
        answer(200, "<html>Welcome to Hotel Wi-Fi</html>")
        repeat(6) { i -> assertTrue("$i", runCatching { auth.accessToken() }.exceptionOrNull() is IOException); assertTrue(auth.isSignedIn) }
        answer(200, """{"access_token":"new","refresh_token":"r2","expires_in":3600}""")
        assertEquals("new", auth.accessToken())
        assertEquals("r2", secrets.get("foundry_refresh"))
    }

    @Test fun `Foundry saying no does`() {
        val auth = FoundryAuth(held(), "x:/oauth/callback")
        answer(400, """{"error":"invalid_grant","error_description":"Refresh token revoked."}""")
        assertNull(auth.accessToken())
        assertFalse(auth.isSignedIn)
    }

    @Test fun `with no way to renew, the request isn't sent unsigned`() = runTest {
        val auth = FoundryAuth(held(), "x:/oauth/callback")
        val api = HttpIngestApi({ server.url("/").toString() }, { auth.accessToken() })
        answer(502, "")
        assertTrue(runCatching { api.job("j") }.exceptionOrNull() is IOException)
        assertEquals("only the renewal was sent", 1, server.requestCount)
        answer(200, """{"access_token":"new"}"""); answer(200, "<html>Welcome to Hotel Wi-Fi</html>")
        assertTrue("a page that isn't Foundry's is no answer", runCatching { api.job("j") }.exceptionOrNull() is IOException)
    }

    @Test fun `S256 challenge matches the RFC 7636 appendix B vector`() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", FoundryAuth.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun `random values are url safe and unpadded`() {
        val v = FoundryAuth.randomUrlSafe(48)
        assertEquals(64, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }

    @Test fun `sync readiness explains what is missing`() {
        assertEquals("Sign in with Foundry, or set a dev endpoint, first.", SyncConfig("", "", false, false).notReadyReason)
        assertEquals("Add an access token, or sign in with Foundry.", SyncConfig("https://x", "", false, false).notReadyReason)
        assertNull(SyncConfig("https://x", "", false, hasToken = false, foundry = true).notReadyReason)
        assertTrue(SyncConfig("https://x", "", false, hasToken = false, foundry = true).isConfigured)
        assertFalse(SyncConfig("https://x", "", false, false).isConfigured)
    }
}
