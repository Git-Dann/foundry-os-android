package uk.co.gitwork.foundry.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.gitwork.foundry.core.model.intelligence.*

class IntelligenceRouterTest {
    private val local = DestinationDescriptor("whisper-local", "On-device Whisper", Locality.ON_DEVICE,
        setOf(Task.TRANSCRIBE), DataSensitivity.RESTRICTED)
    private val mac = DestinationDescriptor("mac-host", "Owner's Mac", Locality.PRIVATE_INFRASTRUCTURE,
        setOf(Task.TRANSCRIBE, Task.SUMMARISE, Task.RUN_AGENT), DataSensitivity.RESTRICTED, setOf("git"))
    private val foundry = DestinationDescriptor("foundry", "Gitwork Foundry", Locality.FOUNDRY,
        setOf(Task.TRANSCRIBE, Task.SUMMARISE, Task.ANSWER), DataSensitivity.CONFIDENTIAL)
    private val thirdParty = DestinationDescriptor("anthropic", "Anthropic", Locality.THIRD_PARTY,
        setOf(Task.SUMMARISE, Task.ANSWER), DataSensitivity.INTERNAL)
    private val router = IntelligenceRouter(listOf(thirdParty, foundry, mac, local))

    private fun req(task: Task, s: DataSensitivity = DataSensitivity.INTERNAL, tools: Set<String> = emptySet()) =
        IntelligenceRequest(Intent.CAPTURE, task, s, "ws", tools)

    private val allOnline = RoutingContext(true, setOf("whisper-local", "mac-host", "foundry", "anthropic"))

    @Test fun `automatic prefers the most private capable destination`() {
        val d = router.decide(req(Task.TRANSCRIBE), RoutingPolicy.Automatic, allOnline)
        assertEquals("whisper-local", (d as RoutingDecision.Route).destination.id)
        val s = router.decide(req(Task.SUMMARISE), RoutingPolicy.Automatic, allOnline)
        assertEquals("mac-host", (s as RoutingDecision.Route).destination.id)
    }

    @Test fun `local only never widens, even when local is unavailable`() {
        val ctx = RoutingContext(true, setOf("foundry", "anthropic"))
        val d = router.decide(req(Task.TRANSCRIBE), RoutingPolicy.LocalOnly, ctx)
        assertTrue(d is RoutingDecision.Queue)
        assertEquals(Locality.ON_DEVICE, (d as RoutingDecision.Queue).candidate.locality)
        val s = router.decide(req(Task.SUMMARISE), RoutingPolicy.LocalOnly, allOnline)
        assertTrue("summarise has no local destination", s is RoutingDecision.Refuse)
    }

    @Test fun `sensitivity is a hard ceiling`() {
        val d = router.decide(req(Task.ANSWER, DataSensitivity.RESTRICTED), RoutingPolicy.Automatic, allOnline)
        assertTrue(d is RoutingDecision.Refuse)
        val c = router.decide(req(Task.ANSWER, DataSensitivity.CONFIDENTIAL), RoutingPolicy.Automatic, allOnline)
        assertEquals("foundry", (c as RoutingDecision.Route).destination.id)
    }

    @Test fun `workspace ceiling blocks a locality`() {
        val ctx = allOnline.copy(workspaceLocalityCeiling = mapOf(Locality.FOUNDRY to DataSensitivity.PUBLIC))
        val d = router.decide(req(Task.ANSWER, DataSensitivity.INTERNAL), RoutingPolicy.Automatic, ctx)
        assertEquals("anthropic", (d as RoutingDecision.Route).destination.id)
    }

    @Test fun `offline queues remote work instead of failing over`() {
        val ctx = RoutingContext(false, setOf("whisper-local", "mac-host", "foundry"))
        val d = router.decide(req(Task.SUMMARISE), RoutingPolicy.Automatic, ctx)
        assertTrue(d is RoutingDecision.Queue)
        val t = router.decide(req(Task.TRANSCRIBE), RoutingPolicy.Automatic, ctx)
        assertEquals("whisper-local", (t as RoutingDecision.Route).destination.id)
    }

    @Test fun `ask before processing lists candidates and routes nothing`() {
        val d = router.decide(req(Task.SUMMARISE), RoutingPolicy.AskBeforeProcessing, allOnline)
        assertTrue(d is RoutingDecision.AskUser)
        assertEquals(3, (d as RoutingDecision.AskUser).candidates.size)
    }

    @Test fun `required tools filter destinations`() {
        val d = router.decide(req(Task.RUN_AGENT, tools = setOf("git")), RoutingPolicy.Automatic, allOnline)
        assertEquals("mac-host", (d as RoutingDecision.Route).destination.id)
        val e = router.decide(req(Task.RUN_AGENT, tools = setOf("deploy")), RoutingPolicy.Automatic, allOnline)
        assertTrue(e is RoutingDecision.Refuse)
    }
}
