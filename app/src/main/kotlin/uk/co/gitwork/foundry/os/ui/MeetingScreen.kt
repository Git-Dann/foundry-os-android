package uk.co.gitwork.foundry.os.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.sync.OsMeeting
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

/** Step 4–5: a recording after Foundry has transcribed, split speakers and pulled out the details. */
@Composable
fun MeetingScreen(container: AppContainer, id: String, onBack: () -> Unit) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    var meeting by remember { mutableStateOf<OsMeeting?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showTranscript by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        runCatching { container.osApi.meeting(id) }.onSuccess { meeting = it }.onFailure { error = it.message ?: "Couldn't load this meeting." }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        val m = meeting
        if (m == null) {
            PageTitle("Meeting")
            Text(error ?: "Loading…", style = FoundryType.bodySm, color = if (error != null) c.dangerText else c.text3)
            FoundryButton("Back", onClick = onBack, variant = ButtonVariant.TERTIARY)
            return@Column
        }
        PageTitle(m.title, subtitle = listOfNotNull(m.startedAt?.take(16)?.replace('T', ' '), m.durationMs?.let { "${it / 60_000} min" }).joinToString(" · "))
        if (m.status != "COMPLETED") StatusBadge(m.status.lowercase().replace('_', ' '), if (m.status == "FAILED") Tone.DANGER else Tone.INFO)
        m.summaryError?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }

        var n = 0
        m.summary?.let { s -> WidgetCard(++n, "Summary") { Text(s, style = FoundryType.bodyMd, color = c.text1) } }

        if (m.actionItems.isNotEmpty()) WidgetCard(++n, "Action items") {
            Column {
                m.actionItems.forEach { item ->
                    var done by remember(item.id) { mutableStateOf(item.done) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(done, { v ->
                            done = v
                            scope.launch { runCatching { container.osApi.setDone(item.id, v) }.onFailure { done = !v; error = "Couldn't update that item." } }
                        }, colors = CheckboxDefaults.colors(checkedColor = c.brand))
                        Column(Modifier.weight(1f)) {
                            Text(item.title ?: item.text, style = FoundryType.bodyMd, color = if (done) c.text4 else c.text1)
                            listOfNotNull(item.owner, item.dueDate?.take(10)?.let { "due $it" }).takeIf { it.isNotEmpty() }?.let {
                                Text(it.joinToString(" · "), style = FoundryType.caption, color = c.text4)
                            }
                        }
                    }
                }
            }
        }

        m.decisions?.takeIf { it.isNotEmpty() }?.let { d -> WidgetCard(++n, "Decisions") { Bullets(d) } }
        val a = m.analysis
        if (a != null) {
            if (a.people.isNotEmpty()) WidgetCard(++n, "People") {
                Bullets(a.people.map { p -> listOfNotNull(p.name, p.role, p.speakerLabel?.let { "($it)" }).joinToString(" · ") })
            }
            if (a.dates.isNotEmpty()) WidgetCard(++n, "Dates") { Bullets(a.dates.map { d -> listOfNotNull(d.date ?: d.text, d.what.ifBlank { null }).joinToString(": ") }) }
            if (a.followUps.isNotEmpty()) WidgetCard(++n, "Follow-ups") { Bullets(a.followUps.map { it.text }) }
            if (a.openQuestions.isNotEmpty()) WidgetCard(++n, "Open questions") { Bullets(a.openQuestions.map { it.text }) }
        }

        m.transcriptData?.takeIf { it.isNotEmpty() }?.let { lines ->
            WidgetCard(++n, "Transcript", trailing = {
                FoundryButton(if (showTranscript) "Hide" else "Show", { showTranscript = !showTranscript }, variant = ButtonVariant.TERTIARY)
            }) {
                if (showTranscript) Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    lines.forEach { l ->
                        Column {
                            Text("${l.speaker} · ${formatOffset(l.startTime)}", style = FoundryType.dataLabel, color = c.text4)
                            Text(l.text, style = FoundryType.bodySm, color = c.text1)
                        }
                    }
                } else Text("${lines.size} lines, speakers labelled.", style = FoundryType.bodySm, color = c.text3)
            }
        }
        error?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
        FoundryButton("Back", onClick = onBack, variant = ButtonVariant.TERTIARY)
    }
}

@Composable
private fun Bullets(items: List<String>) {
    val c = FoundryTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
        items.forEach { Text("• $it", style = FoundryType.bodySm, color = c.text1) }
    }
}

private fun formatOffset(seconds: Double): String { val s = seconds.toLong(); return "%d:%02d".format(s / 60, s % 60) }
