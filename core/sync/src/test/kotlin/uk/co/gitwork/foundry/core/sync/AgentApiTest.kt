package uk.co.gitwork.foundry.core.sync

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentApiTest {
    private val server = MockWebServer()
    private lateinit var api: AgentApi

    @Before fun start() { server.start(); api = AgentApi({ server.url("/").toString() }, { "tok" }) }
    @After fun stop() { server.close() }

    @Test fun `session with pending approval parses and exposes exact detail`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body(
            """{"id":"s1","hostId":"h","action":"echo","state":"WAITING_FOR_APPROVAL","future":1,
               "pendingApproval":{"id":"a1","sessionId":"s1","summary":"Echo","detail":"cd /tmp && echo 'a b'","risk":"LOW","decision":"PENDING"}}""",
        ).build())
        val s = api.session("s1")
        assertTrue(s.awaitingDecision)
        assertEquals("cd /tmp && echo 'a b'", s.pendingApproval!!.detail)
        assertEquals("/api/os/v1/agent/sessions/s1", server.takeRequest().url.encodedPath)
    }

    @Test fun `decision posts approve with token`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("""{"id":"a1","sessionId":"s1","summary":"x","detail":"y","decision":"APPROVED"}""").build())
        assertEquals("APPROVED", api.decide("a1", approve = true).decision)
        val r = server.takeRequest()
        assertEquals("/api/os/v1/agent/approvals/a1", r.url.encodedPath)
        assertEquals("Bearer tok", r.headers["Authorization"])
        assertEquals("""{"decision":"APPROVE"}""", r.body!!.utf8())
    }
}
