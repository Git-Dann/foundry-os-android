package uk.co.gitwork.foundry.core.sync

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpIngestApiTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var api: HttpIngestApi

    @Before fun start() { server.start(); api = HttpIngestApi({ server.url("/").toString() }, { "tok" }) }
    @After fun stop() { server.close() }

    @Test fun `segment upload sends hash, token and path`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())
        val f = tmp.newFile("s.wav").apply { writeBytes(ByteArray(10)) }
        api.putSegment("up 1", 3, f, "abc")
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/api/os/v1/uploads/up%201/segments/3", req.url.encodedPath)
        assertEquals("abc", req.headers["X-Content-SHA256"])
        assertEquals("Bearer tok", req.headers["Authorization"])
        assertEquals(10L, req.bodySize)
    }

    @Test fun `job response tolerates unknown fields`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body(
            """{"jobId":"j","state":"completed","futureField":1,"result":{"title":"T","summary":"S","processedBy":"Dev","verifiedSegments":2,"totalBytes":9,"extra":true}}""",
        ).build())
        val s = api.job("j")
        assertEquals(JobState.COMPLETED, s.state)
        assertEquals("S", s.result!!.summary)
    }

    @Test fun `error body becomes a typed exception`() = runTest {
        server.enqueue(MockResponse.Builder().code(422).body("""{"error":"Hash mismatch on segment 2"}""").build())
        try {
            api.complete("u")
            fail("expected exception")
        } catch (e: IngestHttpException) {
            assertEquals(422, e.status)
            assertTrue(!e.retryable)
            assertTrue(e.message!!.contains("Hash mismatch"))
        }
    }

    @Test fun `filing, renaming and deleting say what they mean`() = runTest {
        repeat(3) { server.enqueue(MockResponse.Builder().code(200).body("{}").build()) }
        for (there in listOf(true, false)) server.enqueue(MockResponse.Builder().code(200).body("""{"deleted":$there}""").build())
        api.fileUnder("u1", "c1"); api.fileUnder("u1", null); api.rename("u1", "Kick-\"off\"")
        assertEquals(true, api.delete("u1"))
        assertEquals("not there isn't the same as deleted", false, api.delete("u1"))
        fun next() = server.takeRequest().let { "${it.method} ${it.url.encodedPath} ${it.body?.utf8().orEmpty()}".trim() }
        assertEquals("PUT /api/os/v1/uploads/u1/client {\"clientId\":\"c1\"}", next())
        assertEquals("no client is said out loud, not left out", "PUT /api/os/v1/uploads/u1/client {\"clientId\":null}", next())
        assertEquals("PATCH /api/os/v1/uploads/u1 {\"title\":\"Kick-\\\"off\\\"\"}", next())
        assertEquals("DELETE /api/os/v1/uploads/u1", next())
    }

    @Test fun `names go only when there are some`() = runTest {
        repeat(3) { server.enqueue(MockResponse.Builder().code(200).body("{}").build()) }
        api.submitTranscript("u1", TranscriptDto("en", emptyList(), emptyList()))
        api.submitTranscript("u1", TranscriptDto("en", emptyList(), emptyList(), mapOf("SPEAKER_00" to "Sam")))
        api.nameSpeakers("u1", mapOf("SPEAKER_00" to "", "SPEAKER_01" to "Alex"))
        fun next() = server.takeRequest().body!!.utf8()
        assertEquals("""{"language":"en","segments":[],"turns":[]}""", next())
        assertEquals("""{"language":"en","segments":[],"turns":[],"names":{"SPEAKER_00":"Sam"}}""", next())
        assertEquals("""{"speakers":{"SPEAKER_00":"","SPEAKER_01":"Alex"}}""", next())
    }
}
