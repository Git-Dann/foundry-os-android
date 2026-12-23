package uk.co.gitwork.foundry.os.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.database.InboxEntity
import uk.co.gitwork.foundry.core.sync.OsMeetingSummary
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.Appear
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.Skeleton
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer

/** Notes from your recordings, newest first, whichever way they were made. Pull down to look again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(container: AppContainer, onOpenRecording: (String) -> Unit, onOpenMeeting: (String) -> Unit) {
    val dao = container.database.recordings()
    val inbox = container.database.inbox()
    val items by remember { inbox.observeAll() }.collectAsStateWithLifecycle(emptyList())
    val recordings by remember { dao.observeAll() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val c = FoundryTheme.colors
    var expanded by remember { mutableStateOf<String?>(null) }
    var meetings by remember { mutableStateOf<List<OsMeetingSummary>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    suspend fun load() {
        if (!container.foundryReady) { meetings = emptyList(); return }
        runCatching { container.osApi.meetings() }.onSuccess { list ->
            meetings = list; error = null
            list.forEach { m -> m.osUpload?.let { dao.setMeeting(it.id, m.id); dao.matchFoundry(it.id, m.id, m.title, m.client?.id, m.client?.name) } }
        }.onFailure { error = "Couldn't reach Foundry, so this may be out of date."; if (meetings == null) meetings = emptyList() }
    }
    LaunchedEffect(Unit) { load() }

    // A recording's result and its meeting are the same notes: show the meeting, which has everything.
    val shown = meetings.orEmpty()
    val byMeeting = remember(recordings) { recordings.filter { it.meetingId != null }.associateBy { it.meetingId } }
    val covered = shown.mapNotNull { byMeeting[it.id]?.id }.toSet()
    val unread = items.filter { !it.read }.mapNotNull { it.sourceRecordingId }.toSet()
    val rest = items.filter { it.sourceRecordingId !in covered }

    PullToRefreshBox(refreshing, { refreshing = true; scope.launch { load(); refreshing = false } }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
            item(key = "title") { PageTitle("Inbox", subtitle = "The notes from what you've recorded.") }
            error?.let { item(key = "error") { Text(it, style = FoundryType.bodySm, color = c.warning) } }
            if (meetings == null) item(key = "wait") { WidgetCard(1, "Notes") { Skeleton(5) } }
            itemsIndexed(shown, key = { _, m -> "m-${m.id}" }) { i, m ->
                Appear(i, Modifier.animateItem()) { MeetingCard(m, isNew = byMeeting[m.id]?.id in unread, number = i + 1) { onOpenMeeting(m.id) } }
            }
            itemsIndexed(rest, key = { _, it -> it.id }) { i, item ->
                Appear(shown.size + i, Modifier.animateItem()) {
                    ResultCard(item, shown.size + i + 1, expanded == item.id, onOpenRecording) {
                        expanded = if (expanded == item.id) null else item.id
                        if (!item.read) scope.launch { inbox.markRead(item.id) }
                    }
                }
            }
            if (meetings != null && shown.isEmpty() && rest.isEmpty()) item(key = "empty") {
                Empty(FoundryIcons.Inbox, "Nothing here yet", if (container.foundryReady) "Send a recording to Foundry and its notes appear here." else "Sign in to Foundry in Settings, send a recording, and its notes appear here.")
            }
        }
    }
}

@Composable
private fun MeetingCard(m: OsMeetingSummary, isNew: Boolean, number: Int, onClick: () -> Unit) {
    val c = FoundryTheme.colors
    WidgetCard(number, m.startedAt?.let(::formatWhen) ?: "Notes", onClick = onClick, trailing = {
        val state = notesState(m.status)
        if (state != null) StatusBadge(state.first, state.second) else if (isNew) StatusBadge("New", Tone.INFO)
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
            Text(m.title, style = FoundryType.heading5, color = c.text1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            m.summary?.let { Text(it, style = FoundryType.bodySm, color = c.text2, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            m.client?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                    Icon(FoundryIcons.Folder, "Filed under", Modifier.size(14.dp), c.brand)
                    Text(it.name, style = FoundryType.caption, color = c.text3)
                }
            }
        }
    }
}

@Composable
private fun ResultCard(item: InboxEntity, number: Int, open: Boolean, onOpenRecording: (String) -> Unit, onToggle: () -> Unit) {
    val c = FoundryTheme.colors
    WidgetCard(number, formatWhen(item.receivedAtEpochMs), trailing = { if (!item.read) StatusBadge("New", Tone.INFO) }, onClick = onToggle) {
        Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
            Text(item.title, style = FoundryType.heading5, color = c.text1)
            Text(item.body, style = FoundryType.bodySm, color = c.text2, maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            Text("From ${item.destinationName}", style = FoundryType.caption, color = c.text4)
            if (open) item.sourceRecordingId?.let { id -> FoundryButton("Open recording", { onOpenRecording(id) }, icon = FoundryIcons.Mic) }
        }
    }
}
