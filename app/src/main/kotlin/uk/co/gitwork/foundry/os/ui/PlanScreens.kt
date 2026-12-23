package uk.co.gitwork.foundry.os.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.sync.DayTask
import uk.co.gitwork.foundry.core.sync.DayView
import uk.co.gitwork.foundry.core.sync.IngestHttpException
import uk.co.gitwork.foundry.core.sync.OsDay
import uk.co.gitwork.foundry.core.sync.OsTask
import uk.co.gitwork.foundry.core.sync.OsTaskMoved
import uk.co.gitwork.foundry.core.sync.OsTasks
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.Appear
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.FoundryTopBar
import uk.co.gitwork.foundry.designsystem.components.Skeleton
import uk.co.gitwork.foundry.designsystem.components.StatusBadge
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.CaptureRequest

private val box = RoundedCornerShape(10.dp)

private fun why(e: Throwable): String = when {
    e is IngestHttpException && e.status == 404 -> "This Foundry doesn't offer this to the phone yet."
    e is IngestHttpException && e.status == 401 -> "Sign in to Foundry again in Settings."
    else -> "Couldn't reach Foundry. Pull down to try again."
}

/** Something from Foundry, loaded on opening and again when pulled down. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Loaded(title: String, onBack: () -> Unit, value: T?, load: suspend () -> T, onLoaded: (T) -> Unit, list: androidx.compose.foundation.lazy.LazyListScope.(T) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val c = FoundryTheme.colors
    suspend fun fetch() {
        try { onLoaded(load()); error = null } catch (e: CancellationException) { throw e } catch (e: Exception) { error = why(e) }
    }
    LaunchedEffect(Unit) { fetch() }
    FoundryTopBar(title, onBack)
    PullToRefreshBox(refreshing, { refreshing = true; scope.launch { fetch(); refreshing = false } }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            error?.let { item(key = "error") { Text(it, style = FoundryType.bodySm, color = c.warning) } }
            if (value != null) list(value) else if (error == null) item(key = "wait") { Skeleton(6) }
        }
    }
}

@Composable
private fun Heading(text: String, late: Boolean = false, modifier: Modifier = Modifier) {
    val c = FoundryTheme.colors
    Text(text, style = FoundryType.dataLabel, color = if (late) c.dangerText else c.text4, modifier = modifier.padding(top = FoundrySpacing.sm).semantics { heading() })
}

/** Late, today, the next week, later, then those with no date. */
internal fun taskGroups(tasks: List<OsTask>, today: LocalDate): List<Pair<String, List<OsTask>>> = tasks.groupBy { t ->
    val due = t.dueDate?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    when {
        due == null -> "No date"
        due < today -> "Late"
        due == today -> "Today"
        due <= today.plusDays(7) -> "Next 7 days"
        else -> "Later"
    }
}.let { g -> listOf("Late", "Today", "Next 7 days", "Later", "No date").mapNotNull { k -> g[k]?.let { k to it } } }

/** Your own open tasks. Tick one and it's done in Foundry, with a way back. */
@Composable
fun TasksScreen(load: suspend () -> OsTasks, move: suspend (String, String) -> OsTaskMoved, onChanged: suspend () -> Unit, onBack: () -> Unit) {
    var all by remember { mutableStateOf<OsTasks?>(null) }
    var done by remember { mutableStateOf<Pair<OsTask, OsTaskMoved>?>(null) } // the last one ticked, for Undo
    var saving by remember { mutableStateOf(emptySet<String>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val c = FoundryTheme.colors
    val context = LocalContext.current

    fun change(t: OsTask, status: String, after: (OsTaskMoved) -> Unit) {
        if (t.id in saving) return
        saving = saving + t.id; problem = null
        scope.launch {
            try { after(move(t.id, status)); onChanged() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                problem = if (e is IngestHttpException && e.status in 400..499 && e.status != 401) e.message?.substringAfter(": ") else "\"${t.title}\" wasn't changed. ${why(e)}"
            } finally { saving = saving - t.id }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f)) {
            Loaded("Tasks", onBack, all, load, { all = it }) { list ->
                if (list.tasks.isEmpty()) item(key = "none") { Empty(FoundryIcons.Check, "Nothing on your list", "Tasks given to you in Foundry appear here.") }
                val today = LocalDate.now()
                taskGroups(list.tasks, today).forEach { (group, tasks) ->
                    item(key = "g-$group") { Heading(group, late = group == "Late", modifier = Modifier.animateItem()) }
                    items(tasks, key = { it.id }) { t ->
                        Appear(list.tasks.indexOf(t), Modifier.animateItem()) {
                            TaskRow(t, busy = t.id in saving, onDone = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                change(t, "DONE") { moved -> all = all?.let { l -> l.copy(tasks = l.tasks.filter { it.id != t.id }) }; done = t to moved }
                            }, onOpen = t.url?.takeIf { it.startsWith("https://") }?.let { url -> { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }; Unit } })
                        }
                    }
                }
                if (list.more) item(key = "more") { Text("There are more than fit here. Foundry on the web has them all.", style = FoundryType.bodySm, color = c.text3) }
            }
        }
        AnimatedVisibility(problem != null || done != null) {
            Row(
                Modifier.fillMaxWidth().background(c.surface0).heightIn(min = 56.dp).padding(horizontal = FoundrySpacing.md).semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(problem ?: done?.let { "Done: ${it.first.title}" }.orEmpty(), style = FoundryType.bodySm, color = if (problem != null) c.dangerText else c.text1, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (problem != null) FoundryButton("Dismiss", { problem = null }, variant = ButtonVariant.TERTIARY)
                else done?.let { (t, moved) -> FoundryButton("Undo", {
                    change(t, moved.was) { all = all?.let { l -> l.copy(tasks = (l.tasks + t).sortedWith(compareBy(nullsLast()) { it.dueDate })) }; done = null }
                }, variant = ButtonVariant.TERTIARY) }
            }
        }
    }
}

private val statuses = mapOf("BACKLOG" to "Backlog", "DOING" to "Doing", "IN_REVIEW" to "In review", "UI_DONE" to "In review")

@Composable
private fun TaskRow(t: OsTask, busy: Boolean, onDone: () -> Unit, onOpen: (() -> Unit)?) {
    val c = FoundryTheme.colors
    val due = remember(t) { DayView.of(OsDay(tasks = listOf(DayTask(t.id, t.title, dueDate = t.dueDate))), Instant.now(), ZoneId.systemDefault()).tasks.single() }
    Row(Modifier.fillMaxWidth().background(c.surface0, box).border(1.dp, c.border2, box), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(busy, { if (!busy) onDone() }, Modifier.semantics { contentDescription = "Mark ${t.title} done" }, colors = CheckboxDefaults.colors(checkedColor = c.brand))
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).then(if (onOpen != null) Modifier.clickable(onClickLabel = "Open in Foundry", onClick = onOpen) else Modifier).padding(end = FoundrySpacing.md, top = FoundrySpacing.xs, bottom = FoundrySpacing.xs),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs),
        ) {
            Column(Modifier.weight(1f)) {
                Text(t.title, style = FoundryType.bodyMd, color = c.text1, maxLines = 3, overflow = TextOverflow.Ellipsis)
                listOfNotNull(t.client, statuses[t.status], "High priority".takeIf { t.priority == "HIGH" }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Text(it, style = FoundryType.caption, color = c.text4) }
            }
            if (t.blocked) StatusBadge("Blocked", Tone.WARNING)
            if (due.due.isNotEmpty()) Text(due.due, style = FoundryType.timestamp, color = if (due.late) c.dangerText else c.text4)
        }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

/** The next fortnight. Join a call, or record one with its name already filled in. */
@Composable
fun CalendarScreen(load: suspend () -> OsDay, record: (CaptureRequest) -> Unit, onBack: () -> Unit) {
    var day by remember { mutableStateOf<OsDay?>(null) }
    val c = FoundryTheme.colors
    val context = LocalContext.current
    val hours24 = DateFormat.is24HourFormat(context)
    Column(Modifier.fillMaxSize()) {
        Loaded("Calendar", onBack, day, load, { day = it }) { d ->
            val days = DayView.agenda(d, Instant.now(), ZoneId.systemDefault(), hours24)
            val today = LocalDate.now()
            if (days.isEmpty()) item(key = "none") {
                when (d.calendar) {
                    "connected" -> Empty(FoundryIcons.Check, "A clear fortnight", "Nothing in your calendar for the next two weeks.")
                    "not_connected" -> Empty(FoundryIcons.Cloud, "No calendar yet", "Connect Google Calendar in Foundry on the web to see your meetings here.")
                    else -> Empty(FoundryIcons.Warning, "Couldn't read your calendar", "Pull down to try again. If it keeps happening, reconnect Google on the web.")
                }
            }
            days.forEach { (date, events) ->
                item(key = "d-$date") { Heading(when (date) { today -> "Today"; today.plusDays(1) -> "Tomorrow"; else -> dayFmt.format(date) }) }
                item(key = "e-$date") {
                    Column(Modifier.fillMaxWidth().background(c.surface0, box).border(1.dp, c.border2, box)) {
                        events.forEachIndexed { i, item ->
                            if (i > 0) HorizontalDivider(color = c.border3)
                            Column(Modifier.fillMaxWidth().padding(horizontal = FoundrySpacing.md, vertical = FoundrySpacing.sm)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                                    Text(item.time, style = FoundryType.timestamp, color = if (item.now) c.brand else c.text4, modifier = Modifier.widthIn(min = 60.dp))
                                    Text(item.event.title, style = FoundryType.bodyMd, color = c.text1, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    if (item.now && !item.event.allDay) StatusBadge("Now", Tone.INFO)
                                }
                                if (date == today && !item.event.allDay && !item.event.outOfOffice) Row(Modifier.padding(top = FoundrySpacing.xxs), horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                                    item.event.joinUrl?.takeIf { it.startsWith("https://") }?.let { url -> FoundryButton("Join", { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }) }
                                    FoundryButton("Record this", { record(CaptureRequest(CaptureMode.MEETING, item.event.title)) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
