package uk.co.gitwork.foundry.os.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.core.database.TranscriptHit
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.launcher.AppEntry
import uk.co.gitwork.foundry.os.launcher.AppSearch
import uk.co.gitwork.foundry.os.launcher.Apps
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.components.IconAction

/** Every app, and one box that finds apps, recordings and the words spoken in them. All on the phone. */
@Composable
fun SearchScreen(container: AppContainer, onOpenRecording: (String, Long) -> Unit, onAsk: () -> Unit, onBack: () -> Unit) {
    LaunchedEffect(Unit) { container.apps.start() }
    val all by container.apps.all.collectAsStateWithLifecycle()
    val pins by container.apps.pins.collectAsStateWithLifecycle()
    val recordings by container.database.recordings().observeAll().collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    val hits by produceState(emptyList<TranscriptHit>(), query) {
        value = if (query.trim().length < 3) emptyList() else { delay(200); container.database.transcripts().search(likePattern(query)) }
    }
    val focus = remember { FocusRequester() }
    val c = FoundryTheme.colors
    val apps = remember(all, query) { AppSearch.filter(all, query) { it.label } }
    val pinned = remember(all, pins) { container.apps.pinned(all, pins).map { it.key }.toSet() }
    val titles = if (query.isBlank()) emptyList() else recordings.filter { it.title.contains(query.trim(), ignoreCase = true) }.take(5)
    fun open(app: AppEntry) { if (container.apps.open(app)) onBack() }
    fun ask() { container.conversation.send(query); onAsk() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(end = FoundrySpacing.sm, top = FoundrySpacing.xs, bottom = FoundrySpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        IconAction(FoundryIcons.Back, "Back", onBack, tint = c.text1)
        OutlinedTextField(
            query, { query = it }, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search" },
            placeholder = { Text("Apps, recordings, words you said", style = FoundryType.bodySm, color = c.text4) },
            singleLine = true, textStyle = FoundryType.bodyMd, shape = RoundedCornerShape(8.dp),
            trailingIcon = if (query.isEmpty()) null else ({ IconAction(FoundryIcons.Close, "Clear", { query = "" }) }),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { if (query.isNotBlank()) { val first = apps.firstOrNull(); if (first != null) open(first) else ask() } }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.brand, unfocusedBorderColor = c.border1, focusedContainerColor = c.surface0, unfocusedContainerColor = c.surface0),
        )
        }
        LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.weight(1f), contentPadding = PaddingValues(FoundrySpacing.sm)) {
            items(if (query.isBlank()) apps else apps.take(8), key = { it.key }) { app ->
                AppIcon(container.apps, app, app.key in pinned, Modifier.fillMaxWidth()) { open(app) }
            }
            val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
            items(titles, key = { "r-${it.id}" }, span = { full() }) { r ->
                Column { HorizontalDivider(color = c.border3); Line(r.title, formatWhen(r.startedAtEpochMs), onClick = { onOpenRecording(r.id, 0) }) }
            }
            items(hits, key = { "t-${it.recordingId}-${it.startMs}-${it.text.hashCode()}" }, span = { full() }) { h ->
                Column {
                    HorizontalDivider(color = c.border3)
                    Line("“${h.text}”", "${h.title} · ${RecordingService.formatElapsed(h.startMs)}", onClick = { onOpenRecording(h.recordingId, h.startMs) })
                }
            }
            if (query.isNotBlank()) item(key = "ask", span = { full() }) {
                Row(Modifier.padding(vertical = FoundrySpacing.xs)) { FoundryButton("Ask Foundry “${query.trim().take(40)}”", ::ask, variant = ButtonVariant.TERTIARY, icon = FoundryIcons.Spark) }
            }
        }
    }
}

/** What someone typed, as a LIKE pattern: their % and _ mean themselves. */
fun likePattern(query: String) = "%" + query.trim().replace(Regex("[\\\\%_]")) { "\\" + it.value } + "%"

/** The pinned apps along the bottom of Home. */
@Composable
fun Dock(container: AppContainer, onAll: () -> Unit) {
    LaunchedEffect(Unit) { container.apps.start() }
    val all by container.apps.all.collectAsStateWithLifecycle()
    val pins by container.apps.pins.collectAsStateWithLifecycle()
    val c = FoundryTheme.colors
    val shown = remember(all, pins) { container.apps.pinned(all, pins) }
    Column(Modifier.background(c.canvas)) {
        HorizontalDivider(color = c.border2)
        Row(Modifier.fillMaxWidth().padding(horizontal = FoundrySpacing.xs), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
            shown.forEach { app -> AppIcon(container.apps, app, true, Modifier.weight(1f), label = false) { container.apps.open(app) } }
            IconAction(FoundryIcons.Apps, "All apps", onAll, tint = c.text2)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppIcon(apps: Apps, app: AppEntry, pinned: Boolean, modifier: Modifier, label: Boolean = true, onOpen: () -> Unit) {
    val c = FoundryTheme.colors
    val icon by produceState<ImageBitmap?>(null, app) { value = withContext(Dispatchers.IO) { apps.icon(app)?.asImageBitmap() } }
    var menu by remember { mutableStateOf(false) }
    val name = if (app.work) "${app.label} (work)" else app.label
    Column(
        modifier.heightIn(min = 56.dp).combinedClickable(onLongClickLabel = "Options", onLongClick = { menu = true }, onClick = onOpen)
            .semantics { contentDescription = name }.padding(FoundrySpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(44.dp)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
        if (label) Text(app.label, style = FoundryType.caption, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = FoundrySpacing.xxs))
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(if (pinned) "Remove from Home" else "Pin to Home", style = FoundryType.bodyMd) }, { apps.togglePin(app); menu = false })
            DropdownMenuItem({ Text("App info", style = FoundryType.bodyMd) }, { apps.info(app); menu = false })
        }
    }
}
