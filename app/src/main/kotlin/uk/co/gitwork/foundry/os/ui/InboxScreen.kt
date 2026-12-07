package uk.co.gitwork.foundry.os.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.sync.OsMeetingSummary
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer

/** Unified inbox (spec §16). Today: processing results. Agent results and approvals arrive here next. */
@Composable
fun InboxScreen(container: AppContainer, onOpenRecording: (String) -> Unit, onOpenMeeting: (String) -> Unit) {
    val items by container.database.inbox().observeAll().collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val c = FoundryTheme.colors
    var expanded by remember { mutableStateOf<String?>(null) }
    var meetings by remember { mutableStateOf<List<OsMeetingSummary>>(emptyList()) }
    var meetingsError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (container.foundryReady) runCatching { container.osApi.meetings() }
            .onSuccess { meetings = it; meetingsError = null }.onFailure { meetingsError = "Couldn't reach Foundry: ${it.message?.take(100)}" }
    }

    LazyColumn(contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        item { PageTitle("Inbox", subtitle = "Results from wherever your work was processed.") }
        meetingsError?.let { item { Text(it, style = FoundryType.bodySm, color = c.dangerText) } }
        items(meetings, key = { "m-${it.id}" }) { m ->
            WidgetCard(
                number = meetings.indexOf(m) + 1, title = "Foundry",
                trailing = { if (m.status != "COMPLETED") StatusBadge(m.status.lowercase().replace('_', ' '), if (m.status == "FAILED") Tone.DANGER else Tone.INFO) },
                onClick = { onOpenMeeting(m.id) },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                    Text(m.title, style = FoundryType.heading5, color = c.text1)
                    m.startedAt?.let { Text(it.take(16).replace('T', ' '), style = FoundryType.timestamp, color = c.text4) }
                    m.summary?.let { Text(it, style = FoundryType.bodySm, color = c.text2, maxLines = 3) }
                }
            }
        }
        if (items.isEmpty() && meetings.isEmpty()) item {
            Text("Nothing here yet. Results appear when a queued recording has been processed.", style = FoundryType.bodySm, color = c.text3)
        }
        items(items, key = { it.id }) { item ->
            val open = expanded == item.id
            WidgetCard(
                number = meetings.size + items.indexOf(item) + 1,
                title = item.destinationName,
                trailing = { if (!item.read) StatusBadge("New", Tone.INFO) },
                onClick = {
                    expanded = if (open) null else item.id
                    if (!item.read) scope.launch { container.database.inbox().markRead(item.id) }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                    Text(item.title, style = FoundryType.heading5, color = c.text1)
                    Text(formatWhen(item.receivedAtEpochMs), style = FoundryType.timestamp, color = c.text4)
                    Text(item.body, style = FoundryType.bodySm, color = c.text2, maxLines = if (open) Int.MAX_VALUE else 3)
                    if (open && item.sourceRecordingId != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            FoundryButton("Open recording", variant = ButtonVariant.SECONDARY, onClick = { onOpenRecording(item.sourceRecordingId!!) })
                        }
                    }
                }
            }
        }
    }
}
