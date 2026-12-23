package uk.co.gitwork.foundry.os.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.model.sync.SyncState
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.FoundryTopBar
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import uk.co.gitwork.foundry.designsystem.components.pressScale

private val whenFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm")
private val dayFmt = DateTimeFormatter.ofPattern("EEEE d MMMM")
fun formatWhen(epochMs: Long): String = whenFmt.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
/** Foundry's times are UTC; show the phone's. */
fun formatWhen(iso: String): String = runCatching { formatWhen(Instant.parse(iso).toEpochMilli()) }.getOrDefault(iso.take(10))

fun formatDay(epochMs: Long, today: LocalDate = LocalDate.now()): String {
    val day = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> dayFmt.format(day) }
}

/** A date without a time, "2026-12-25", as "25 Dec". */
fun formatDate(iso: String): String = runCatching {
    val d = LocalDate.parse(iso.take(10))
    DateTimeFormatter.ofPattern(if (d.year == LocalDate.now().year) "d MMM" else "d MMM yyyy").format(d)
}.getOrDefault(iso)

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.1f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%d KB".format(b / (1L shl 10))
    else -> "$b B"
}

/** Some of it is with Foundry already, so "phone only" is no longer a promise we can make. */
fun SyncState.hasLeft() = this == SyncState.UPLOADING || this == SyncState.PROCESSING || this == SyncState.COMPLETED

/** Foundry's word for how far a recording's notes have got, in ours. Null when they're simply ready. */
fun notesState(status: String): Pair<String, Tone>? = when (status) {
    "AWAITING_TRANSCRIPT" -> "Waiting for transcript" to Tone.NEUTRAL
    "TRANSCRIBED" -> "Writing notes" to Tone.INFO
    "NO_TRANSCRIPT" -> "Nothing heard" to Tone.NEUTRAL
    "ERROR", "FAILED" -> "Notes failed" to Tone.DANGER
    else -> null
}

/** A screen that opens over another: the bar stays put, the rest scrolls. */
@Composable
fun SubScreen(title: String, onBack: () -> Unit, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        FoundryTopBar(title, onBack, actions)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) { content() }
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
    val c = FoundryTheme.colors
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth().semantics { contentDescription = label },
        placeholder = { Text(label, style = FoundryType.bodySm, color = c.text4) },
        leadingIcon = { Icon(FoundryIcons.Search, null, Modifier.size(18.dp), c.text4) },
        singleLine = true, textStyle = FoundryType.bodyMd, shape = RoundedCornerShape(8.dp),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.brand, unfocusedBorderColor = c.border1, focusedContainerColor = c.surface0, unfocusedContainerColor = c.surface0),
    )
}

/** Nothing to show yet, and what would change that. */
@Composable
fun Empty(icon: ImageVector, title: String, text: String, action: (@Composable () -> Unit)? = null) {
    val c = FoundryTheme.colors
    Column(Modifier.fillMaxWidth().padding(PaddingValues(FoundrySpacing.lg)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
        Icon(icon, null, Modifier.size(36.dp), c.brand)
        Text(title, style = FoundryType.heading5, color = c.text1, textAlign = TextAlign.Center)
        Text(text, style = FoundryType.bodySm, color = c.text3, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

/** Renames something. [save] returns what went wrong, or null. */
@Composable
fun RenameDialog(name: String, onDismiss: () -> Unit, save: suspend (String) -> String?) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(name) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() }, containerColor = c.surface0, shape = RoundedCornerShape(14.dp),
        title = { Text("Rename", style = FoundryType.heading4) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                OutlinedTextField(
                    text, { text = it.take(200) }, Modifier.fillMaxWidth().semantics { contentDescription = "Name" }, textStyle = FoundryType.bodyMd, shape = RoundedCornerShape(8.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.brand, unfocusedBorderColor = c.border1),
                )
                error?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
            }
        },
        confirmButton = {
            FoundryButton(if (busy) "Saving" else "Save", { busy = true; scope.launch { error = save(text); busy = false; if (error == null) onDismiss() } },
                variant = ButtonVariant.PRIMARY, enabled = !busy && text.isNotBlank() && text.trim() != name)
        },
        dismissButton = { FoundryButton("Cancel", onDismiss, variant = ButtonVariant.TERTIARY, enabled = !busy) },
    )
}

/** A voice in a transcript: how it's known now, and something it said to tell it by. */
class Voice(val key: String, val label: String, val name: String, val said: String)

/** Say who each voice is. [save] gets every name, blank for none, and returns what went wrong, or null. */
@Composable
fun SpeakersDialog(voices: List<Voice>, onDismiss: () -> Unit, save: suspend (Map<String, String>) -> String?) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    var names by remember { mutableStateOf(voices.associate { it.key to it.name }) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() }, containerColor = c.surface0, shape = RoundedCornerShape(14.dp),
        title = { Text("Who's speaking?", style = FoundryType.heading4) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.md)) {
                voices.forEach { v ->
                    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xxs)) {
                        Text(v.label, style = FoundryType.bodySm, color = c.text1)
                        Text("\u201c${v.said}\u201d", style = FoundryType.caption, color = c.text4, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        OutlinedTextField(
                            names[v.key].orEmpty(), { names = names + (v.key to it.take(60)) }, Modifier.fillMaxWidth().semantics { contentDescription = "Name for ${v.label}" },
                            textStyle = FoundryType.bodyMd, shape = RoundedCornerShape(8.dp), singleLine = true, placeholder = { Text("Name", style = FoundryType.bodyMd, color = c.text4) },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.brand, unfocusedBorderColor = c.border1),
                        )
                    }
                }
                error?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
            }
        },
        confirmButton = {
            FoundryButton(if (busy) "Saving" else "Save", { busy = true; scope.launch { error = save(names); busy = false; if (error == null) onDismiss() } },
                variant = ButtonVariant.PRIMARY, enabled = !busy && voices.any { names[it.key].orEmpty().trim() != it.name })
        },
        dismissButton = { FoundryButton("Cancel", onDismiss, variant = ButtonVariant.TERTIARY, enabled = !busy) },
    )
}

/** Deletes something for good. [extra] is for a choice to make first; [delete] returns what went wrong, or null. */
@Composable
fun DeleteDialog(title: String, text: String, onDismiss: () -> Unit, onDeleted: () -> Unit, extra: @Composable () -> Unit = {}, delete: suspend () -> String?) {
    val c = FoundryTheme.colors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() }, containerColor = c.surface0, shape = RoundedCornerShape(14.dp),
        title = { Text(title, style = FoundryType.heading4) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                Text(text, style = FoundryType.bodySm, color = c.text2)
                extra()
                error?.let { Text(it, style = FoundryType.bodySm, color = c.dangerText) }
            }
        },
        confirmButton = {
            FoundryButton(if (busy) "Deleting" else "Delete", { busy = true; scope.launch { error = delete(); busy = false; if (error == null) onDeleted() } },
                variant = ButtonVariant.DANGER, enabled = !busy, icon = FoundryIcons.Bin)
        },
        dismissButton = { FoundryButton("Keep it", onDismiss, variant = ButtonVariant.TERTIARY, enabled = !busy) },
    )
}

/** Deletes a recording from the phone and, if it's there and they want, from Foundry. */
@Composable
fun DeleteRecordingDialog(container: AppContainer, r: RecordingEntity, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    var remote by remember { mutableStateOf(false) }
    var both by remember { mutableStateOf(false) }
    LaunchedEffect(r.id) { remote = container.isInFoundry(r.id) }
    DeleteDialog(
        "Delete this recording?",
        "“${r.title}”: the sound and its transcript go from this phone for good." + if (remote && !both) " Foundry keeps its copy." else "",
        onDismiss, onDeleted,
        extra = { if (remote) Toggle("Delete it from Foundry too, with its notes", both) { both = it } },
    ) { container.delete(r.id, alsoFoundry = both) }
}

/** Pick one of a few. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Chips(options: List<T>, picked: T, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
        options.forEach { o -> Chip(label(o), o == picked) { onPick(o) } }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val c = FoundryTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val source = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (on) c.brandSoft else c.surface0, label = "fill")
    val edge by animateColorAsState(if (on) c.brand else c.border1, label = "edge")
    Box(
        Modifier.pressScale(source).heightIn(min = 48.dp).clip(shape).background(fill).border(1.dp, edge, shape)
            .clickable(source, LocalIndication.current, role = Role.RadioButton, onClick = onClick)
            .semantics { selected = on }.padding(horizontal = FoundrySpacing.sm),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = FoundryType.bodySm, color = if (on) c.brandDeep.takeIf { !c.isDark } ?: c.brand else c.text2) }
}
