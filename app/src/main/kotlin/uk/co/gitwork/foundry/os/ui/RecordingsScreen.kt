package uk.co.gitwork.foundry.os.ui

import uk.co.gitwork.foundry.designsystem.components.IconAction
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.Appear
import uk.co.gitwork.foundry.designsystem.components.FoundryTopBar
import uk.co.gitwork.foundry.designsystem.components.Skeleton
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

enum class RecordingFilter(val label: String) { ALL("All"), PHONE("Not sent"), FOUNDRY("In Foundry"), FILED("With a client") }

fun RecordingFilter.keeps(r: RecordingEntity) = when (this) {
    RecordingFilter.ALL -> true
    RecordingFilter.PHONE -> !r.syncState.hasLeft()
    RecordingFilter.FOUNDRY -> r.syncState.hasLeft()
    RecordingFilter.FILED -> r.clientId != null
}

/** Everything recorded on this phone, newest first. Slide one to the left to delete it. */
@Composable
fun RecordingsScreen(container: AppContainer, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val all by container.database.recordings().observeAll().collectAsStateWithLifecycle(null)
    val transcripts by container.database.transcripts().observeAll().collectAsStateWithLifecycle(emptyList())
    val byRecording = remember(transcripts) { transcripts.associateBy { it.recordingId } }
    var filter by rememberSaveable { mutableStateOf(RecordingFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<RecordingEntity?>(null) }
    val c = FoundryTheme.colors
    val rows = all.orEmpty().filter { filter.keeps(it) && (it.title.contains(query.trim(), true) || it.clientName?.contains(query.trim(), true) == true) }

    Column(Modifier.fillMaxSize()) {
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(container::bringIn) }
        FoundryTopBar("Recordings", onBack, actions = { IconAction(FoundryIcons.Plus, "Add an audio file", { pick.launch("audio/*") }) })
        if (all == null) { Skeleton(6, Modifier.padding(FoundrySpacing.md)); return@Column }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            if (all!!.isEmpty()) item { Empty(FoundryIcons.Mic, "Nothing recorded yet", "Tap Record at the bottom. It works with no signal, and stays on this phone until you send it.") }
            else item(key = "find") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    SearchField(query, { query = it }, "Find by name or client")
                    Chips(RecordingFilter.entries, filter, { it.label }) { filter = it }
                }
            }
            rows.groupBy { formatDay(it.startedAtEpochMs) }.forEach { (day, list) ->
                item(key = "day-$day") { Text(day, style = FoundryType.dataLabel, color = c.text4, modifier = Modifier.animateItem().padding(top = FoundrySpacing.sm).semantics { heading() }) }
                items(list, key = { it.id }) { r ->
                    Appear(rows.indexOf(r), Modifier.animateItem()) {
                        SwipeToDelete({ deleting = r }) {
                            Box(Modifier.background(c.surface0, card).border(1.dp, c.border2, card)) { RecordingRow(r, byRecording[r.id]) { onOpen(r.id) } }
                        }
                    }
                }
            }
            if (rows.isEmpty() && all!!.isNotEmpty()) item { Text("Nothing here matches.", style = FoundryType.bodySm, color = c.text3, modifier = Modifier.padding(vertical = FoundrySpacing.md)) }
        }
    }
    deleting?.let { DeleteRecordingDialog(container, it, { deleting = null }, { deleting = null }) }
}

private val card = RoundedCornerShape(10.dp)

/** Slides to show a bin; far enough asks to delete. It always slides back: the question decides. */
@Composable
private fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    val haptics = LocalHapticFeedback.current
    val reach = with(LocalDensity.current) { 96.dp.toPx() }
    Box(Modifier.fillMaxWidth().clip(card).semantics { customActions = listOf(CustomAccessibilityAction("Delete") { onDelete(); true }) }) {
        if (x.value < 0f) Row(Modifier.matchParentSize().background(c.dangerSoft).padding(end = FoundrySpacing.md), Arrangement.End, Alignment.CenterVertically) { Icon(FoundryIcons.Bin, null, Modifier.size(22.dp), c.dangerText) }
        Box(
            Modifier.offset { IntOffset(x.value.roundToInt(), 0) }.draggable(
                rememberDraggableState { d -> scope.launch { x.snapTo((x.value + d).coerceIn(-reach * 1.4f, 0f)) } }, Orientation.Horizontal,
                onDragStopped = { if (x.value <= -reach) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onDelete() }; x.animateTo(0f) },
            ),
        ) { content() }
    }
}
