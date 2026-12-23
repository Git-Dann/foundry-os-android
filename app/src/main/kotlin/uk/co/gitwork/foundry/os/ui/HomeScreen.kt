package uk.co.gitwork.foundry.os.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.core.sync.AgentHost
import uk.co.gitwork.foundry.core.sync.DayFeed
import uk.co.gitwork.foundry.core.sync.DayView
import uk.co.gitwork.foundry.core.sync.OsDay
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.SyncStateBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.CaptureRequest
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.components.Appear

class HomeActions(
    val openCapture: () -> Unit, val record: (CaptureRequest) -> Unit, val talk: () -> Unit, val search: () -> Unit,
    val openRecording: (String) -> Unit, val openMeeting: (String) -> Unit, val inbox: () -> Unit, val agents: () -> Unit, val settings: () -> Unit, val recordings: () -> Unit = {},
    val tasks: () -> Unit = {}, val calendar: () -> Unit = {},
)

/**
 * The phone's front page (spec §18): the time, talk and record, today, what needs you, then recent
 * work, with your apps along the bottom when Foundry is the home screen. Every line is real data;
 * a card with nothing to say isn't shown, but for tasks, which is also the way to the rest of them.
 */
@Composable
fun HomeScreen(container: AppContainer, launcher: Boolean, go: HomeActions) {
    val recordings by container.database.recordings().observeAll().collectAsStateWithLifecycle(emptyList())
    val transcripts by container.database.transcripts().observeAll().collectAsStateWithLifecycle(emptyList())
    val unread by container.database.inbox().observeUnread().collectAsStateWithLifecycle(0)
    val status by container.captureEngine.status.collectAsStateWithLifecycle()
    val feed by container.dayFeed.state.collectAsStateWithLifecycle()
    val chat by container.conversation.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val c = FoundryTheme.colors
    val hours24 = DateFormat.is24HourFormat(LocalContext.current)
    var hosts by remember { mutableStateOf<List<AgentHost>>(emptyList()) }
    var signIn by remember { mutableStateOf(false) }
    val now by produceState(Instant.now()) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { value = Instant.now(); delay(60_000 - System.currentTimeMillis() % 60_000) } }
    }
    LaunchedEffect(Unit) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            container.refreshSyncConfigCache()
            signIn = container.needsSignIn
            while (container.foundryReady) {
                container.dayFeed.refresh()
                runCatching { container.agentApi.hosts() }.onSuccess { hosts = it }
                signIn = container.needsSignIn
                delay(5 * 60_000)
            }
        }
    }
    val active = status as? CaptureStatus.Active
    val day = (feed as? DayFeed.State.Loaded)
    val byRecording = remember(transcripts) { transcripts.associateBy { it.recordingId } }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = rememberLazyListState(),
            contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm),
        ) {
            item(key = "clock") { Clock(now) }
            item(key = "do") {
                Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    val big = Modifier.weight(1f).heightIn(min = 56.dp)
                    FoundryButton("Talk", go.talk, big, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Spark)
                    FoundryButton(if (active != null) RecordingService.formatElapsed(active.elapsedMs) else "Record", if (active != null) go.openCapture else ({ go.record(CaptureRequest(CaptureMode.VOICE_NOTE)) }), big,
                        variant = if (active != null) ButtonVariant.DANGER else ButtonVariant.SECONDARY, icon = if (active != null) FoundryIcons.Stop else FoundryIcons.Mic)
                }
            }
            item(key = "search") { SearchButton(if (launcher) "Search apps and recordings" else "Search recordings and apps", go.search) }

            day?.let { d ->
                val view = DayView.of(d.day, now, ZoneId.systemDefault(), hours24)
                item(key = "today") { Appear(0) { Today(d, view, now, recording = active != null, go) } }
                item(key = "tasks") { Appear(1) { Tasks(d.day, view, go.tasks) } }
                if (d.day.actionItems.isNotEmpty()) item(key = "actions") {
                    Appear(2) { ActionItems(d.day, go.openMeeting) { id -> scope.launch { runCatching { container.osApi.setDone(id, true) }.onSuccess { container.dayFeed.refresh(force = true) } } } }
                }
            }

            val failed = recordings.count { it.syncState == SyncState.FAILED }
            val online = hosts.count { it.online }
            val needs = listOfNotNull(
                if (signIn) Need("Sign in to Foundry again. Recordings wait here until you do.", Tone.WARNING, "Sign in", go.settings) else null,
                chat.pending?.let { Need("Approve: ${it.summary}", Tone.WARNING, "Waiting", go.talk) },
                if (failed > 0) Need(plural(failed, "recording") + " didn't sync", Tone.DANGER, "Failed") { recordings.first { it.syncState == SyncState.FAILED }.let { go.openRecording(it.id) } } else null,
                if (unread > 0) Need(plural(unread, "new result") + " in your inbox", Tone.INFO, "New", go.inbox) else null,
                if (hosts.isNotEmpty()) Need(if (online > 0) "Agents: ${plural(online, "machine")} ready" else "Agents: no machine online", if (online > 0) Tone.SUCCESS else Tone.NEUTRAL, if (online > 0) "Online" else "Offline", go.agents) else null,
            )
            if (needs.isNotEmpty()) item(key = "needs") {
                WidgetCard(0, "Needs you", contentPadding = PaddingValues(0.dp)) {
                    Column { needs.forEachIndexed { i, n -> if (i > 0) HorizontalDivider(color = c.border3); Line(n.text, null, { StatusBadge(n.badge, n.tone) }, n.open) } }
                }
            }

            item(key = "setup") { SetupCard(container, go.settings) }

            item(key = "recent") {
                Appear(3) { WidgetCard(0, "Recent recordings", contentPadding = PaddingValues(0.dp), trailing = { if (recordings.isNotEmpty()) FoundryButton("See all", go.recordings, variant = ButtonVariant.TERTIARY) }) {
                    Column {
                        if (recordings.isEmpty()) Text("Nothing yet. Your recordings appear here, with where each one is up to.",
                            style = FoundryType.bodySm, color = c.text3, modifier = Modifier.padding(FoundrySpacing.md))
                        recordings.take(5).forEachIndexed { i, r ->
                            if (i > 0) HorizontalDivider(color = c.border3)
                            RecordingRow(r, byRecording[r.id]) { go.openRecording(r.id) }
                        }
                    }
                } }
            }
        }
        if (launcher) Dock(container, go.search)
    }
}

private class Need(val text: String, val tone: Tone, val badge: String, val open: () -> Unit)

private fun plural(n: Int, what: String) = "$n $what${if (n == 1) "" else "s"}"
private val dateFmt = DateTimeFormatter.ofPattern("EEEE d MMMM")

@Composable
private fun Clock(now: Instant) {
    val c = FoundryTheme.colors
    val local = now.atZone(ZoneId.systemDefault())
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm"
    Column(Modifier.padding(vertical = FoundrySpacing.xs)) {
        Text(DateTimeFormatter.ofPattern(pattern).format(local), style = FoundryType.statLarge, color = c.text1, modifier = Modifier.semantics { heading() })
        Text(dateFmt.format(local), style = FoundryType.bodyMd, color = c.text3)
    }
}

@Composable
fun SearchButton(label: String, onClick: () -> Unit) {
    val c = FoundryTheme.colors
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(c.surface0, shape).border(1.dp, c.border1, shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = FoundrySpacing.sm, vertical = FoundrySpacing.xs),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            Icon(FoundryIcons.Search, null, Modifier.size(18.dp), c.text4)
            Text(label, style = FoundryType.bodySm, color = c.text4)
        }
    }
}

@Composable
private fun Today(d: DayFeed.State.Loaded, view: DayView, now: Instant, recording: Boolean, go: HomeActions) {
    val c = FoundryTheme.colors
    val context = LocalContext.current
    WidgetCard(0, if (view.tomorrow) "Tomorrow" else "Today", trailing = {
        if (d.offline) StatusBadge("As of ${formatWhen(d.fetchedAt)}", Tone.NEUTRAL)
        else if (d.day.calendar == "connected") FoundryButton("Calendar", go.calendar, variant = ButtonVariant.TERTIARY)
    }, contentPadding = PaddingValues(0.dp)) {
        Column {
            if (view.events.isEmpty()) Text(
                when (d.day.calendar) {
                    "connected" -> "Nothing left in your calendar today or tomorrow."
                    "not_connected" -> "Connect Google Calendar in Foundry on the web to see your meetings here."
                    else -> "Foundry couldn't read your calendar just now. If it keeps happening, reconnect Google on the web."
                },
                style = FoundryType.bodySm, color = c.text3, modifier = Modifier.padding(FoundrySpacing.md),
            )
            view.events.take(5).forEachIndexed { i, item ->
                if (i > 0) HorizontalDivider(color = c.border3)
                Column(Modifier.fillMaxWidth().padding(horizontal = FoundrySpacing.md, vertical = FoundrySpacing.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                        Text(item.time, style = FoundryType.timestamp, color = if (item.now) c.brand else c.text4, modifier = Modifier.widthIn(min = 48.dp))
                        Text(item.event.title, style = FoundryType.bodyMdMedium, color = c.text1, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (item.now && !item.event.allDay) StatusBadge("Now", Tone.INFO)
                    }
                    val soon = !item.event.allDay && !item.event.outOfOffice && !view.tomorrow && (item.now || startsWithin(item, now, minutes = 15))
                    if (soon) Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs), modifier = Modifier.padding(top = FoundrySpacing.xxs)) {
                        item.event.joinUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                            FoundryButton("Join", { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } })
                        }
                        if (!recording) FoundryButton("Record this", { go.record(CaptureRequest(CaptureMode.MEETING, item.event.title)) })
                    }
                }
            }
        }
    }
}

private fun startsWithin(item: DayView.Item, now: Instant, minutes: Long): Boolean =
    runCatching { java.time.OffsetDateTime.parse(item.event.start).toInstant() <= now.plusSeconds(minutes * 60) }.getOrDefault(false)

@Composable
private fun Tasks(day: OsDay, view: DayView, onAll: () -> Unit) {
    val c = FoundryTheme.colors
    WidgetCard(0, "Your tasks", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (day.overdue > 0) StatusBadge("${day.overdue} overdue", Tone.DANGER)
            FoundryButton("See all", onAll, variant = ButtonVariant.TERTIARY)
        }
    }, contentPadding = PaddingValues(0.dp)) {
        Column {
            if (view.tasks.isEmpty()) Text("Nothing due in the next week.", style = FoundryType.bodySm, color = c.text3, modifier = Modifier.padding(FoundrySpacing.md))
            view.tasks.take(5).forEachIndexed { i, t ->
                if (i > 0) HorizontalDivider(color = c.border3)
                Line(t.task.title, t.task.client, { Text(t.due, style = FoundryType.timestamp, color = if (t.late) c.dangerText else c.text4) }, onAll)
            }
        }
    }
}

@Composable
private fun ActionItems(day: OsDay, onOpen: (String) -> Unit, onDone: (String) -> Unit) {
    val c = FoundryTheme.colors
    WidgetCard(0, "From your recordings", contentPadding = PaddingValues(0.dp)) {
        Column {
            day.actionItems.take(4).forEachIndexed { i, a ->
                if (i > 0) HorizontalDivider(color = c.border3)
                Line(a.title, a.meetingTitle, { FoundryButton("Done", { onDone(a.id) }, variant = ButtonVariant.TERTIARY) }) { onOpen(a.meetingId) }
            }
        }
    }
}

/** A row in a card: text, a smaller line under it, and something on the right. */
@Composable
fun Line(title: String, under: String?, trailing: @Composable () -> Unit = {}, onClick: (() -> Unit)? = null) {
    val c = FoundryTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = FoundrySpacing.md, vertical = FoundrySpacing.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.sm),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = FoundryType.bodyMd, color = c.text1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!under.isNullOrBlank()) Text(under, style = FoundryType.caption, color = c.text4, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
fun RecordingRow(r: RecordingEntity, transcript: TranscriptEntity?, onClick: () -> Unit) {
    val words = when (transcript?.state) {
        TranscriptState.READY -> " · Transcript"
        TranscriptState.RUNNING -> " · Transcribing ${percent(transcript, r)}%"
        TranscriptState.QUEUED -> " · Transcript queued"
        TranscriptState.FAILED -> " · Transcript failed"
        null -> ""
    }
    Line(r.title, "${RecordingService.formatElapsed(r.durationMs)} · ${formatWhen(r.startedAtEpochMs)}${r.clientName?.let { " · $it" } ?: words}", {
        when {
            r.captureState.name == "RECOVERED" && r.syncState == SyncState.LOCAL -> StatusBadge("Recovered", Tone.WARNING)
            r.localOnly -> StatusBadge("Phone only", Tone.NEUTRAL)
            else -> SyncStateBadge(r.syncState)
        }
    }, onClick)
}

fun percent(t: TranscriptEntity, r: RecordingEntity): Int = if (r.durationMs <= 0) 0 else (t.progressMs * 100 / r.durationMs).toInt().coerceIn(0, 99)
