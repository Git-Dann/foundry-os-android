package uk.co.gitwork.foundry.os.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.sync.IngestHttpException
import uk.co.gitwork.foundry.core.sync.OsMeeting
import uk.co.gitwork.foundry.core.sync.OsTranscriptLine
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.Appear
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.IconAction
import uk.co.gitwork.foundry.designsystem.components.Skeleton
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer

/** Step 4–5: a recording after Foundry has transcribed, split speakers and pulled out the details. */
@Composable
fun MeetingScreen(container: AppContainer, id: String, onOpenRecording: (String) -> Unit = {}, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var meeting by remember { mutableStateOf<OsMeeting?>(null) }
    var here by remember { mutableStateOf<RecordingEntity?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }

    LaunchedEffect(id, attempt) {
        error = null
        runCatching { container.osApi.meeting(id) }.onSuccess { m ->
            meeting = m
            m.osUpload?.let { up ->
                container.database.recordings().run { setMeeting(up.id, id); matchFoundry(up.id, id, m.title, m.client?.id, m.client?.name) }
                here = container.database.recordings().byRemoteId(up.id)
                here?.let { container.database.inbox().markReadFor(it.id); container.matchSpeakers(it.id, m.transcriptData.orEmpty()) }
            }
        }.onFailure { if ((it as? IngestHttpException)?.status == 404) container.notesMissing(id); error = if ((it as? IngestHttpException)?.status == 404) "These notes aren't in Foundry any more." else "Couldn't reach Foundry. Check you're online." }
    }
    SubScreen("Notes", onBack, actions = {
        if (meeting != null) {
            IconAction(FoundryIcons.Pencil, "Rename", { renaming = true })
            IconAction(FoundryIcons.Bin, "Delete", { deleting = true })
        }
    }) {
        val m = meeting
        when {
            m != null -> MeetingNotes(container, m, here, onOpenRecording, onName = { naming = true }) { client ->
                val before = m.client
                meeting = m.copy(client = client)
                scope.launch {
                    val wrong = remote("file") { container.osApi.fileMeeting(id, client?.id) }
                    if (wrong != null) { meeting = meeting?.copy(client = before); error = wrong }
                    else here?.let { container.database.recordings().run { setClient(it.id, client?.id, client?.name, System.currentTimeMillis()); markClientSent(it.id, client?.id, null) } }
                }
            }
            error == null -> { Skeleton(2); Skeleton(7) }
            else -> Empty(FoundryIcons.Warning, "Can't show these notes", error!!) { FoundryButton("Try again", { attempt++ }, icon = FoundryIcons.Retry) }
        }
        if (m != null) error?.let { Text(it, style = FoundryType.bodySm, color = FoundryTheme.colors.dangerText) }
    }
    meeting?.let { m ->
        if (naming) SpeakersDialog(voicesOf(m.transcriptData.orEmpty()), { naming = false }) { names ->
            remote("name the speakers in") { container.osApi.nameSpeakers(id, names) }.also { if (it == null) attempt++ } // the notes change too, so read them again
        }
        if (renaming) RenameDialog(m.title, { renaming = false }) { name ->
            remote("rename") { container.osApi.renameMeeting(id, name.trim()) }.also { wrong ->
                if (wrong == null) { meeting = meeting?.copy(title = name.trim()); here?.let { container.database.recordings().setTitle(it.id, name.trim(), System.currentTimeMillis()) } }
            }
        }
        if (deleting) DeleteDialog(
            "Delete these notes?",
            "“${m.title}” goes from Foundry for good: the audio, transcript, summary and action items." +
                (m.client?.let { " Everyone on ${it.name} loses it too." } ?: "") + if (here != null) " The recording stays on this phone." else "",
            { deleting = false }, { deleting = false; onBack() },
        ) { remote("delete") { container.osApi.deleteMeeting(id) }.also { wrong -> if (wrong == null) here?.let { container.goneFromFoundry(it.id) } } }
    }
}

/** Foundry's transcripts carry each voice's id from the release that can name them; older lines have none. */
internal fun voicesOf(lines: List<OsTranscriptLine>): List<Voice> =
    lines.filter { it.voice != null }.distinctBy { it.voice }.mapIndexed { i, l ->
        val label = "Speaker ${i + 1}"
        Voice(l.voice!!, label, l.speaker.takeUnless { it.matches(Regex("Speaker \\d+")) }.orEmpty(), l.text)
    }

/** Runs a change in Foundry; says what went wrong, or null. */
private suspend fun remote(what: String, call: suspend () -> Unit): String? = try {
    call(); null
} catch (e: IngestHttpException) {
    if (e.status == 404 || e.status == 405) "Your Foundry can't $what notes from the phone yet." else "Foundry wouldn't $what it."
} catch (_: java.io.IOException) {
    "You need to be online to $what it."
}

@Composable
internal fun MeetingNotes(container: AppContainer, m: OsMeeting, here: RecordingEntity?, onOpenRecording: (String) -> Unit, onName: () -> Unit = {}, onFile: (uk.co.gitwork.foundry.core.sync.OsClient?) -> Unit) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    val short = (m.transcriptData?.size ?: 0) <= 6 || m.summary == null
    var showTranscript by remember(m.id) { mutableStateOf(short) } // hidden only when it's long and there's a summary to read instead
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
        Text(m.title, style = FoundryType.pageTitle, color = c.text1, maxLines = 3, modifier = Modifier.semantics { heading() })
        Text(listOfNotNull(m.startedAt?.let(::formatWhen), m.durationMs?.let { if (it < 60_000) "${it / 1000} sec" else "${it / 60_000} min" }).joinToString(" · "), style = FoundryType.bodySm, color = c.text3)
        notesState(m.status)?.let { (label, tone) -> StatusBadge(label, tone) }
        m.summaryError?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
        if (here != null) FoundryButton("Listen on this phone", { onOpenRecording(here.id) }, icon = FoundryIcons.Play)
    }

    var n = 0
    m.summary?.let { s -> n = 1; Appear(0) { WidgetCard(1, "Summary") { Text(s, style = FoundryType.bodyMd, color = c.text1) } } }

    if (m.actionItems.isNotEmpty()) { val at = ++n; Appear(at) {
        WidgetCard(at, "Action items", contentPadding = PaddingValues(vertical = FoundrySpacing.xxs)) {
            Column {
                m.actionItems.forEach { item ->
                    var done by remember(item.id) { mutableStateOf(item.done) }
                    val ink by animateColorAsState(if (done) c.text4 else c.text1, label = "done")
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(done, role = Role.Checkbox) { v ->
                            done = v
                            scope.launch { runCatching { container.osApi.setDone(item.id, v) }.onFailure { done = !v; error = "Couldn't update that. Check you're online." } }
                        }.padding(horizontal = FoundrySpacing.sm, vertical = FoundrySpacing.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(done, null, Modifier.padding(end = FoundrySpacing.sm), colors = CheckboxDefaults.colors(checkedColor = c.brand))
                        Column(Modifier.weight(1f)) {
                            Text(item.title ?: item.text, style = FoundryType.bodyMd, color = ink, textDecoration = if (done) TextDecoration.LineThrough else null)
                            listOfNotNull(item.owner, item.dueDate?.let { "due ${formatDate(it)}" }).takeIf { it.isNotEmpty() }?.let {
                                Text(it.joinToString(" · "), style = FoundryType.caption, color = c.text4)
                            }
                        }
                    }
                }
                error?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText, modifier = Modifier.padding(FoundrySpacing.md)) }
            }
        }
    } }

    val a = m.analysis
    listOfNotNull(
        m.decisions?.let { "Decisions" to it },
        a?.people?.map { p -> listOfNotNull(p.name, p.role, p.speakerLabel?.let { "($it)" }).joinToString(" · ") }?.let { "People" to it },
        a?.dates?.map { d -> listOfNotNull(d.date?.let(::formatDate) ?: d.text, d.what.ifBlank { null }).joinToString(": ") }?.let { "Dates" to it },
        a?.followUps?.map { it.text }?.let { "Follow-ups" to it },
        a?.openQuestions?.map { it.text }?.let { "Open questions" to it },
    ).filter { it.second.isNotEmpty() }.forEach { (title, items) -> val at = ++n; Appear(at) { WidgetCard(at, title) { Bullets(items) } } }

    m.transcriptData?.takeIf { it.isNotEmpty() }?.let { lines ->
        val at = ++n
        Appear(at) {
            WidgetCard(at, "Transcript", trailing = { FoundryButton(if (showTranscript) "Hide" else "Show", { showTranscript = !showTranscript }, variant = ButtonVariant.TERTIARY) }) {
                Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    if (lines.any { it.voice != null }) FoundryButton("Name the speakers", onName, icon = FoundryIcons.Pencil)
                    if (showTranscript) lines.forEach { l ->
                        Column {
                            Text("${l.speaker} · ${formatOffset(l.startTime)}", style = FoundryType.dataLabel, color = c.text4)
                            Text(l.text, style = FoundryType.bodyMd, color = c.text1)
                        }
                    } else Text(if (lines.size == 1) "1 line." else "${lines.size} lines, speakers labelled.", style = FoundryType.bodySm, color = c.text3)
                }
            }
        }
    }
    val at = n + 1
    Appear(at) { WidgetCard(at, "Who can see it", contentPadding = PaddingValues(0.dp)) { ClientRow(container, m.client, if (m.client == null) "Only you, until you file it." else null, onPick = onFile) } }
}

@Composable
private fun Bullets(items: List<String>) {
    val c = FoundryTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
        items.forEach { Row { Text("•", style = FoundryType.bodyMd, color = c.brand, modifier = Modifier.padding(end = FoundrySpacing.xs)); Text(it, style = FoundryType.bodyMd, color = c.text1) } }
    }
}

private fun formatOffset(seconds: Double): String { val s = seconds.toLong(); return "%d:%02d".format(s / 60, s % 60) }
