package uk.co.gitwork.foundry.os.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.sync.SyncConfig
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.StatDisplay
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.SyncStateBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer

/**
 * Intent-first home (spec §18): capture first, then what needs attention, then recent work.
 * Every widget shows real data. Agents, approvals and briefings appear here once their
 * services exist; until then they are absent rather than mocked.
 */
@Composable
fun HomeScreen(
    container: AppContainer,
    onCapture: () -> Unit,
    onOpenRecording: (String) -> Unit,
    onInbox: () -> Unit,
    onSettings: () -> Unit,
) {
    val recordings by container.database.recordings().observeAll().collectAsStateWithLifecycle(emptyList())
    val pending by container.database.outbox().observePendingCount().collectAsStateWithLifecycle(0)
    val unread by container.database.inbox().observeUnread().collectAsStateWithLifecycle(0)
    val config by container.syncSettings.config.collectAsStateWithLifecycle(SyncConfig("", "", false, false))
    val status by container.captureEngine.status.collectAsStateWithLifecycle()
    val c = FoundryTheme.colors

    LazyColumn(
        Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(FoundrySpacing.md),
        verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm),
    ) {
        item { PageTitle("Foundry", subtitle = "What do you want to do?") }
        item {
            val active = status as? CaptureStatus.Active
            WidgetCard(1, "Capture", trailing = { if (active != null) StatusBadge("Recording", Tone.DANGER) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.md), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                        Text(if (active != null) RecordingService.formatElapsed(active.elapsedMs) else "Record a thought, meeting or instruction",
                            style = if (active != null) FoundryType.heading4 else FoundryType.bodyMd, color = c.text1)
                        Text("Saved on this phone first. Nothing leaves it until you queue it.", style = FoundryType.caption, color = c.text3)
                    }
                    FoundryButton(if (active != null) "Open" else "Record", onClick = onCapture, variant = ButtonVariant.PRIMARY)
                }
            }
        }
        item {
            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                WidgetCard(2, "Outbox", Modifier.weight(1f).fillMaxHeight(), onClick = onSettings) {
                    Column {
                        StatDisplay("$pending", "queued")
                        Text(if (config.isConfigured) "To ${config.destinationName}" else "No destination set",
                            style = FoundryType.caption, color = if (config.isConfigured) c.text4 else c.warning)
                    }
                }
                WidgetCard(3, "Inbox", Modifier.weight(1f).fillMaxHeight(), onClick = onInbox) {
                    StatDisplay("$unread", "unread")
                }
            }
        }
        item {
            WidgetCard(4, "Recent recordings", contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Column {
                    if (recordings.isEmpty()) {
                        Text("Nothing yet. Your recordings appear here, with where each one is up to.",
                            style = FoundryType.bodySm, color = c.text3, modifier = Modifier.padding(FoundrySpacing.md))
                    }
                    recordings.take(8).forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider(color = c.border3)
                        RecordingRow(r) { onOpenRecording(r.id) }
                    }
                }
            }
        }
    }
}

@Composable
fun RecordingRow(r: RecordingEntity, onClick: () -> Unit) {
    val c = FoundryTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = FoundrySpacing.md, vertical = FoundrySpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.sm),
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.title, style = FoundryType.bodyMdMedium, color = c.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${RecordingService.formatElapsed(r.durationMs)} · ${formatWhen(r.startedAtEpochMs)}", style = FoundryType.timestamp, color = c.text4)
        }
        if (r.captureState.name == "RECOVERED") StatusBadge("Recovered", Tone.WARNING)
        SyncStateBadge(r.syncState)
    }
}
