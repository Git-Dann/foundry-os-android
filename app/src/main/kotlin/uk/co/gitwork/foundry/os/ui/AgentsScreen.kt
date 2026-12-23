package uk.co.gitwork.foundry.os.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.sync.AgentAction
import uk.co.gitwork.foundry.core.sync.AgentHost
import uk.co.gitwork.foundry.core.sync.AgentSession
import uk.co.gitwork.foundry.core.sync.CreateAgentSession
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundryRadius
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import java.util.UUID
import androidx.compose.foundation.layout.fillMaxSize
import uk.co.gitwork.foundry.designsystem.components.FoundryTopBar

/**
 * Remote agents (spec §16, ADR 0008). Lists hosts that have checked in with the relay, sends a
 * request for one of a host's declared actions, and shows the host's approval request with the
 * exact command before anything runs. Every state shown comes from the relay; nothing is simulated.
 */
@Composable
fun AgentsScreen(container: AppContainer, onBack: () -> Unit) {
    val api = container.agentApi
    val scope = rememberCoroutineScope()
    val c = FoundryTheme.colors
    var hosts by remember { mutableStateOf<List<AgentHost>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedHost by remember { mutableStateOf<String?>(null) }
    var selectedAction by remember { mutableStateOf<String?>(null) }
    val params = remember { mutableStateMapOf<String, String>() }
    val context = androidx.compose.ui.platform.LocalContext.current
    // Session ids survive leaving the screen and restarts; the sessions themselves come from the server.
    val sessionIds = remember { mutableStateListOf<String>().apply { addAll(RecentSessions.load(context)) } }
    val sessions = remember { mutableStateMapOf<String, AgentSession>() }
    var busy by remember { mutableStateOf(false) }

    suspend fun refreshHosts() {
        runCatching { api.hosts() }
            .onSuccess { hosts = it; error = null; if (selectedHost == null) selectedHost = it.firstOrNull { h -> h.online }?.hostId }
            .onFailure { error = "Relay unreachable: ${it.message?.take(120)}" }
    }

    LaunchedEffect(Unit) { container.refreshSyncConfigCache(); refreshHosts() }
    LaunchedEffect(Unit) {
        while (true) {
            sessionIds.filter { sessions[it]?.isFinished != true }.forEach { id -> runCatching { api.session(id) }.onSuccess { sessions[id] = it } }
            delay(2000)
        }
    }

    val host = hosts.firstOrNull { it.hostId == selectedHost }
    val action: AgentAction? = host?.actions?.firstOrNull { it.id == selectedAction }

    Column(Modifier.fillMaxSize()) {
    FoundryTopBar("Agents", onBack)
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        item { Text("Ask your own machines to do named jobs. Nothing runs until you approve the exact command here.", style = FoundryType.bodySm, color = c.text3) }
        error?.let { item { Text(it, style = FoundryType.bodySm, color = c.dangerText) } }
        if (container.foundryReady) item { RegisterHostCard(container) }

        item {
            WidgetCard(number = 1, title = "Hosts", trailing = { FoundryButton("Refresh", { scope.launch { refreshHosts() } }, variant = ButtonVariant.TERTIARY) }) {
                if (hosts.isEmpty()) Text("No hosts have checked in. Run tools/agent-host on your machine with the relay address from Settings.", style = FoundryType.bodySm, color = c.text3)
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    hosts.forEach { h ->
                        Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                            FoundryButton(h.name, { selectedHost = h.hostId; selectedAction = null; params.clear() },
                                variant = if (h.hostId == selectedHost) ButtonVariant.PRIMARY else ButtonVariant.SECONDARY, enabled = h.online)
                            StatusBadge(if (h.online) "Online" else "Offline", if (h.online) Tone.SUCCESS else Tone.NEUTRAL)
                        }
                    }
                }
            }
        }

        if (host != null) item {
            WidgetCard(number = 2, title = "Request") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    host.actions.forEach { a ->
                        FoundryButton("${a.id} · ${a.risk.lowercase()}", { selectedAction = a.id; params.clear() },
                            variant = if (a.id == selectedAction) ButtonVariant.PRIMARY else ButtonVariant.SECONDARY)
                    }
                    action?.let { a ->
                        if (a.description.isNotBlank()) Text(a.description, style = FoundryType.bodySm, color = c.text2)
                        a.params.forEach { p ->
                            OutlinedTextField(
                                value = params[p.name].orEmpty(),
                                onValueChange = { v -> params[p.name] = if (p.maxLength > 0) v.take(p.maxLength) else v },
                                label = { Text(p.name, style = FoundryType.caption) },
                                textStyle = FoundryType.bodyMd,
                                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                                shape = RoundedCornerShape(FoundryRadius.md),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        val ready = a.params.all { !params[it.name].isNullOrBlank() } && !busy
                        FoundryButton("Send to ${host.name}", {
                            busy = true
                            scope.launch {
                                runCatching {
                                    api.create(CreateAgentSession("agent:${UUID.randomUUID()}", host.hostId, a.id, a.params.associate { it.name to params[it.name].orEmpty() }))
                                }.onSuccess { s -> sessions[s.id] = s; sessionIds.add(0, s.id); RecentSessions.save(context, sessionIds); params.clear(); error = null }
                                    .onFailure { error = "Could not queue: ${it.message?.take(120)}" }
                                busy = false
                            }
                        }, variant = ButtonVariant.PRIMARY, enabled = ready)
                    }
                }
            }
        }

        items(sessionIds, key = { it }) { id ->
            val s = sessions[id] ?: return@items
            SessionCard(s, number = 3 + sessionIds.indexOf(id),
                onDecide = { approve -> scope.launch { s.pendingApproval?.let { a -> runCatching { api.decide(a.id, approve) }.onFailure { error = it.message } }; runCatching { api.session(id) }.onSuccess { sessions[id] = it } } },
                onCancel = { scope.launch { runCatching { api.cancel(id) }.onSuccess { sessions[id] = it } } })
        }
    }
    }
}

@Composable
private fun SessionCard(s: AgentSession, number: Int, onDecide: (Boolean) -> Unit, onCancel: () -> Unit) {
    val c = FoundryTheme.colors
    val tone = when (s.state) {
        "COMPLETED" -> Tone.SUCCESS
        "FAILED" -> Tone.DANGER
        "WAITING_FOR_APPROVAL" -> Tone.WARNING
        "CANCELLED" -> Tone.NEUTRAL
        else -> Tone.INFO
    }
    WidgetCard(number = number, title = s.action, trailing = { StatusBadge(s.state.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }, tone) }) {
        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            s.events.lastOrNull()?.let { Text("${formatWhen(it.at)}  ${it.message ?: it.type}", style = FoundryType.timestamp, color = c.text4) }
            val a = s.pendingApproval
            if (s.awaitingDecision && a != null) {
                Text(a.summary, style = FoundryType.heading5, color = c.text1)
                StatusBadge("Risk: ${a.risk.lowercase()}", if (a.risk == "LOW") Tone.INFO else if (a.risk == "DESTRUCTIVE") Tone.DANGER else Tone.WARNING)
                Text("This exact command will run:", style = FoundryType.caption, color = c.text3)
                Text(a.detail, style = FoundryType.timestamp, color = c.text1,
                    modifier = Modifier.fillMaxWidth().background(c.surface1, RoundedCornerShape(FoundryRadius.sm)).padding(FoundrySpacing.sm)
                        .semantics { contentDescription = "Command: ${a.detail}" })
                Text("Expires ${formatWhen(a.expiresAt)}", style = FoundryType.caption, color = c.text4)
                Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    FoundryButton("Approve", { onDecide(true) }, variant = ButtonVariant.PRIMARY)
                    FoundryButton("Deny", { onDecide(false) }, variant = ButtonVariant.DANGER)
                }
            }
            s.result?.let { r ->
                Text("Exit code ${r.exitCode ?: "none"}${if (r.truncated) " · output truncated to the last 8 KB" else ""}", style = FoundryType.caption, color = c.text3)
                if (r.output.isNotBlank()) Text(r.output, style = FoundryType.timestamp, color = c.text1,
                    modifier = Modifier.fillMaxWidth().background(c.surface1, RoundedCornerShape(FoundryRadius.sm)).padding(FoundrySpacing.sm))
            }
            if (!s.isFinished && !s.awaitingDecision) FoundryButton("Cancel", onCancel, variant = ButtonVariant.TERTIARY, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Foundry issues each machine its own token. It is shown once here and never stored on the phone. */
@Composable
private fun RegisterHostCard(container: AppContainer) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var issued by remember { mutableStateOf<uk.co.gitwork.foundry.core.sync.IssuedHost?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    WidgetCard(number = 0, title = "Add a machine") {
        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            val i = issued
            if (i == null) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Machine name", style = FoundryType.caption) },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                FoundryButton("Create token", variant = ButtonVariant.PRIMARY, enabled = name.isNotBlank(), onClick = {
                    scope.launch { runCatching { container.osApi.registerHost(name.trim()) }.onSuccess { issued = it; problem = null }.onFailure { problem = it.message } }
                })
            } else {
                Text("Set these on ${i.name} for tools/agent-host. The token is shown once.", style = FoundryType.bodySm, color = c.text3)
                Text("FOUNDRY_AGENT_HOST_ID=${i.hostId}\nFOUNDRY_AGENT_HOST_TOKEN=${i.token}", style = FoundryType.dataLabel, color = c.text1,
                    modifier = Modifier.background(c.surface1, RoundedCornerShape(FoundryRadius.sm)).padding(FoundrySpacing.xs))
                FoundryButton("Done", variant = ButtonVariant.SECONDARY, onClick = { issued = null; name = "" })
            }
            problem?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
        }
    }
}

/** The last few agent session ids, newest first. Only ids are kept on the phone. */
internal object RecentSessions {
    private const val KEY = "agent_sessions"
    const val MAX = 20
    fun load(context: android.content.Context): List<String> =
        decode(context.getSharedPreferences("agents", android.content.Context.MODE_PRIVATE).getString(KEY, null))
    fun save(context: android.content.Context, ids: List<String>) =
        context.getSharedPreferences("agents", android.content.Context.MODE_PRIVATE).edit().putString(KEY, encode(ids)).apply()
    fun encode(ids: List<String>) = ids.distinct().take(MAX).joinToString(",")
    fun decode(raw: String?) = raw.orEmpty().split(',').filter { it.isNotBlank() }.distinct().take(MAX)
}
