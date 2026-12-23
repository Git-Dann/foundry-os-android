package uk.co.gitwork.foundry.os.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.core.database.OutboxEntity
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.database.SpeakerNames
import uk.co.gitwork.foundry.core.database.TranscriptEntity
import uk.co.gitwork.foundry.core.database.TranscriptLineEntity
import uk.co.gitwork.foundry.core.database.TranscriptState
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.Appear
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.FoundryProgress
import uk.co.gitwork.foundry.designsystem.components.IconAction
import uk.co.gitwork.foundry.designsystem.components.Skeleton
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.SyncStateBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.speech.SpeechPack

@Composable
fun RecordingScreen(container: AppContainer, id: String, at: Long = 0, onSettings: () -> Unit = {}, onOpenMeeting: (String) -> Unit = {}, onBack: () -> Unit) {
    val dao = container.database.recordings()
    val found by remember(id) { dao.observe(id).map { listOf(it) } }.collectAsStateWithLifecycle(null)
    val segments by remember(id) { dao.observeSegments(id) }.collectAsStateWithLifecycle(emptyList())
    val bookmarks by remember(id) { dao.observeBookmarks(id) }.collectAsStateWithLifecycle(emptyList())
    val ops by remember { container.database.outbox().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val transcript by remember(id) { container.database.transcripts().observe(id) }.collectAsStateWithLifecycle(null)
    val lines by remember(id) { container.database.transcripts().observeLines(id) }.collectAsStateWithLifecycle(emptyList())
    val installed by container.packs.installed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val c = FoundryTheme.colors
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }

    val r = found?.single()
    // It goes as it's deleted, sometimes before the dialog can say so.
    LaunchedEffect(found, deleting) { if (found != null && r == null && deleting) { deleting = false; onBack() } }
    if (r == null) {
        SubScreen("Recording", onBack) {
            if (found == null) Skeleton(6) // until the database answers
            else Empty(FoundryIcons.Mic, "It's not on this phone", "This recording has been deleted from here. If you sent it, its notes are still in your inbox.")
        }
        return
    }
    val names = remember(transcript) { SpeakerNames.read(transcript?.speakerNames) }
    val clips = remember(segments) { segments.filter { it.complete && it.bytes > 0 }.map { Clip(File(context.filesDir, it.relativePath), it.durationMs) } }
    val player = rememberPlayer(clips)
    LaunchedEffect(player, player.totalMs) { if (at in 1 until player.totalMs && player.positionMs == 0L) player.seek(at) } // opened from words found in it

    SubScreen(r.mode.label, onBack, actions = {
        IconAction(FoundryIcons.Pencil, "Rename", { renaming = true })
        IconAction(FoundryIcons.Bin, "Delete", { deleting = true })
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
            Text(r.title, style = FoundryType.pageTitle, color = c.text1, maxLines = 3, modifier = Modifier.semantics { heading() })
            Text("${formatDay(r.startedAtEpochMs)}, ${formatWhen(r.startedAtEpochMs).substringAfter(", ")} · ${RecordingService.formatElapsed(r.durationMs)}", style = FoundryType.bodySm, color = c.text3)
        }
        if (r.captureState.name == "RECOVERED") StatusBadge("Recovered after interruption", Tone.WARNING)

        Appear(0) {
            WidgetCard(1, "Listen") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    PlayerBar(player)
                    bookmarks.forEach { b -> PlayLine(b.offsetMs, b.label ?: "Bookmark", FoundryIcons.Bookmark) { player.playFrom(b.offsetMs) } }
                }
            }
        }
        Appear(1) {
            TranscriptCard(container, r, transcript, lines, SpeechPack.TRANSCRIPTION in installed, player, names, onName = { naming = true }, onCopy = { copy(context, r.title, lines, names) }, onShare = { share(context, r.title, lines, names) }) {
                scope.launch { container.transcribe(id, again = true) }
            }
        }
        Appear(2) { FoundryCard(container, r, ops.firstOrNull { it.subjectId == id }, onSettings, onOpenMeeting) }

        Column(Modifier.fillMaxWidth().animateContentSize()) {
            FoundryButton(if (details) "Hide details" else "Details", { details = !details }, variant = ButtonVariant.TERTIARY)
            if (details) WidgetCard(4, "Details") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                    Text("${r.codec} · ${r.sampleRateHz / 1000} kHz · ${if (r.channels == 1) "mono" else "stereo"} · ${formatBytes(segments.sumOf { it.bytes })}", style = FoundryType.dataLabel, color = c.text4)
                    segments.forEach { s ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("%03d  %s  %s".format(s.segmentIndex, RecordingService.formatElapsed(s.durationMs), s.sha256?.take(10) ?: "unhashed"), style = FoundryType.timestamp, color = c.text2)
                            Text(if (s.uploaded) "verified" else if (s.complete) "local" else "writing", style = FoundryType.dataLabel, color = if (s.uploaded) c.success else c.text4)
                        }
                    }
                }
            }
        }
    }
    if (naming) SpeakersDialog(
        lines.mapNotNull { it.speaker }.distinct().sorted().map { n -> Voice("$n", "Speaker $n", names[n].orEmpty(), lines.first { it.speaker == n }.text) },
        { naming = false },
    ) { said -> container.nameSpeakers(id, said.mapKeys { it.key.toInt() }) }
    if (renaming) RenameDialog(r.title, { renaming = false }) { container.rename(id, it) }
    if (deleting) DeleteRecordingDialog(container, r, { deleting = false }) { deleting = false; onBack() }
}

private fun plain(lines: List<TranscriptLineEntity>, names: Map<Int, String>) = lines.joinToString("\n") { l -> listOfNotNull(l.speaker?.let { "${SpeakerNames.label(it, names)}:" }, l.text).joinToString(" ") }

/** Android's own share sheet. Nothing goes anywhere until they pick where. */
private fun share(context: Context, title: String, lines: List<TranscriptLineEntity>, names: Map<Int, String>) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, "$title\n\n${plain(lines, names)}")
    context.startActivity(Intent.createChooser(send, "Share transcript"))
}

private fun copy(context: Context, title: String, lines: List<TranscriptLineEntity>, names: Map<Int, String>) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, plain(lines, names)))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show() // later Androids say so themselves
}

/** [text] with every [words] picked out. */
internal fun marked(text: String, words: String, colour: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    var i = if (words.isEmpty()) -1 else text.indexOf(words, ignoreCase = true)
    while (i >= 0) { addStyle(SpanStyle(background = colour), i, i + words.length); i = text.indexOf(words, i + words.length, ignoreCase = true) }
}

/** A moment in the recording. Tapping it plays from there. */
@Composable
private fun PlayLine(atMs: Long, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onPlay: () -> Unit) {
    val c = FoundryTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Play from here", onClick = onPlay),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs),
    ) {
        Icon(icon, null, Modifier.size(16.dp), c.brand)
        Text(RecordingService.formatElapsed(atMs), style = FoundryType.timestamp, color = c.brand)
        Text(label, style = FoundryType.bodySm, color = c.text2)
    }
}

@Composable
private fun TranscriptCard(
    container: AppContainer, r: RecordingEntity, t: TranscriptEntity?, lines: List<TranscriptLineEntity>, canMake: Boolean,
    player: RecordingPlayer, names: Map<Int, String>, onName: () -> Unit, onCopy: () -> Unit, onShare: () -> Unit, onAgain: () -> Unit,
) {
    val c = FoundryTheme.colors
    // One heading per person speaking, not per sentence.
    val runs = remember(lines) {
        lines.fold(mutableListOf<MutableList<TranscriptLineEntity>>()) { runs, l ->
            if (runs.lastOrNull()?.last()?.let { it.speaker == l.speaker && l.startMs - it.endMs < 4_000 } == true) runs.last() += l else runs += mutableListOf(l)
            runs
        }
    }
    val ready = t?.state == TranscriptState.READY && lines.isNotEmpty()
    var find by rememberSaveable { mutableStateOf("") }
    val wanted = find.trim()
    val shown = if (wanted.isEmpty()) runs else lines.filter { it.text.contains(wanted, ignoreCase = true) }.map { listOf(it) }
    WidgetCard(2, "Transcript", trailing = if (lines.isNotEmpty()) ({ Row { IconAction(FoundryIcons.Share, "Share transcript", onShare); IconAction(FoundryIcons.Copy, "Copy transcript", onCopy) } }) else null) {
        Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
            TranscriptStatus(container, r, t, hasWords = lines.isNotEmpty())
            if (runs.size > 6 || find.isNotEmpty()) {
                SearchField(find, { find = it }, "Find in this transcript")
                if (wanted.isNotEmpty()) Text(if (shown.isEmpty()) "Nobody said “$wanted”." else "${shown.size} ${if (shown.size == 1) "place" else "places"}", style = FoundryType.caption, color = c.text3)
            }
            shown.forEach { run ->
                val here = player.playing && player.positionMs in run.first().startMs..run.last().endMs
                Column {
                    PlayLine(run[0].startMs, run[0].speaker?.let { SpeakerNames.label(it, names) } ?: "", FoundryIcons.Play) { player.playFrom(run[0].startMs) }
                    SelectionContainer { Text(marked(run.joinToString(" ") { it.text }, wanted, c.brandSoft), style = FoundryType.bodyMd, color = if (here) c.brand else c.text1) }
                }
            }
            if (ready && lines.any { it.speaker != null }) {
                FoundryButton("Name the speakers", onName, icon = FoundryIcons.Pencil)
                if (t!!.sent && !t.taken) Text("Names you give here stay on this phone. To name them in Foundry, open the notes.", style = FoundryType.caption, color = c.text4)
            }
            if (ready) {
                Text("Written out on this phone in ${RecordingService.formatElapsed(t!!.workMs)}. Check names and numbers before you rely on them.", style = FoundryType.caption, color = c.text4)
                if (canMake) FoundryButton("Write it out again", onAgain, variant = ButtonVariant.TERTIARY, icon = FoundryIcons.Retry)
            }
        }
    }
}

/** Where it is, who can see it, and how to send it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoundryCard(container: AppContainer, r: RecordingEntity, op: OutboxEntity?, onSettings: () -> Unit, onOpenMeeting: (String) -> Unit) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    var waiting by remember { mutableStateOf<String?>(null) }
    var auto by remember { mutableStateOf(container.speech.autoSend) }
    LaunchedEffect(r.syncState) { waiting = container.syncSettings.current().notReadyReason }
    val kept = r.localOnly && !r.syncState.hasLeft()
    val partThere = kept && r.remoteId != null
    val unsent = r.syncState == SyncState.LOCAL || r.syncState == SyncState.FAILED || r.syncState == SyncState.CANCELLED
    WidgetCard(3, "Foundry", trailing = { if (partThere) StatusBadge("Stopped", Tone.WARNING) else if (kept) StatusBadge("Phone only", Tone.NEUTRAL) else SyncStateBadge(r.syncState) }, contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.animateContentSize()) {
            Column(Modifier.padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                Text(if (partThere) "Nothing more will be sent, but Foundry was given some of it before you stopped. To take that back, delete it from Foundry too." else if (kept) "Kept on this phone. It is never sent, and its transcript is made here." else statusExplanation(r.syncState), style = FoundryType.bodySm, color = c.text2)
                if (r.syncState == SyncState.UPLOADING || r.syncState == SyncState.PROCESSING) FoundryProgress(null)
                if (!kept && (unsent || r.syncState == SyncState.QUEUED)) waiting?.let { Text(it, style = FoundryType.bodySm, color = c.warning) }
                op?.lastError?.takeIf { unsent || op.retryCount > 0 }?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
                op?.takeIf { it.retryCount > 0 && it.state != SyncState.FAILED }?.let {
                    Text("Trying again at ${formatWhen(it.nextAttemptAtEpochMs).substringAfter(", ")}.", style = FoundryType.caption, color = c.text4)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    r.meetingId?.let { m -> FoundryButton("Open the notes", { onOpenMeeting(m) }, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Notes) }
                    if (unsent && !kept) FoundryButton(if (r.syncState == SyncState.LOCAL) "Send to Foundry" else "Send again", { scope.launch { container.send(r.id) } }, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Cloud)
                    if (r.syncState == SyncState.QUEUED || r.syncState == SyncState.UPLOADING) FoundryButton("Cancel", { scope.launch { container.outboxRepository.cancel(r.id) } }, variant = ButtonVariant.DANGER)
                    if (waiting != null && !kept && !r.syncState.hasLeft()) FoundryButton("Open Settings", onSettings)
                }
                AnimatedVisibility(!kept && !auto && waiting == null) {
                    Toggle("Send new recordings by themselves", auto) { container.speech.autoSend = it; auto = it }
                }
            }
            if (!kept && container.foundryReady) { HorizontalDivider(color = c.border3); RecordingClient(container, r) }
            if (!r.syncState.hasLeft()) {
                HorizontalDivider(color = c.border3)
                Column(Modifier.padding(horizontal = FoundrySpacing.md, vertical = FoundrySpacing.xs)) {
                    Toggle("Keep on this phone only", r.localOnly) { on ->
                        scope.launch {
                            container.database.recordings().setLocalOnly(r.id, on, System.currentTimeMillis())
                            if (on) container.outboxRepository.cancel(r.id)
                        }
                    }
                }
            }
        }
    }
}

private fun statusExplanation(s: SyncState): String = when (s) {
    SyncState.LOCAL -> "Only on this phone so far. Send it, and its notes appear in your inbox and under Recordings in Foundry."
    SyncState.QUEUED -> "Waiting to send. It goes when you're online and the battery isn't low."
    SyncState.UPLOADING -> "Sending. You can close the app; it carries on where it stopped."
    SyncState.PROCESSING -> "Foundry has it. The notes are written once it has the transcript."
    SyncState.COMPLETED -> "Done. The notes are in your inbox, and under Recordings in Foundry."
    SyncState.FAILED -> "It didn't send. The recording is still safe on this phone."
    SyncState.CANCELLED -> "Sending was cancelled. The recording is still on this phone."
}
