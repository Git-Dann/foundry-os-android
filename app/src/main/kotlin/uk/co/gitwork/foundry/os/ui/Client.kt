package uk.co.gitwork.foundry.os.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.database.RecordingEntity
import uk.co.gitwork.foundry.core.sync.IngestHttpException
import uk.co.gitwork.foundry.core.sync.OsClient
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.Skeleton
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer

/** Which client this recording is filed under in Portal, and the way to change it. */
@Composable
fun RecordingClient(container: AppContainer, r: RecordingEntity) {
    val scope = rememberCoroutineScope()
    val sent = r.syncState.hasLeft()
    ClientRow(
        container, r.clientId?.let { OsClient(it, r.clientName ?: "A client") },
        note = when {
            r.clientError != null -> r.clientError
            r.clientId == null && r.clientSent -> null
            !sent -> r.clientId?.let { "Filed there once it's sent to Foundry." }
            !r.clientSent -> "Telling Foundry when you're next online."
            else -> null
        },
        wrong = r.clientError != null,
    ) { scope.launch { container.file(r.id, it) } }
}

@Composable
fun ClientRow(container: AppContainer, client: OsClient?, note: String?, wrong: Boolean = false, onPick: (OsClient?) -> Unit) {
    val c = FoundryTheme.colors
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = "Choose a client") { open = true }.padding(horizontal = FoundrySpacing.md, vertical = FoundrySpacing.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.sm),
    ) {
        Icon(FoundryIcons.Folder, null, Modifier.size(22.dp), if (client != null) c.brand else c.text4)
        Column(Modifier.weight(1f)) {
            AnimatedContent(client?.name, label = "client") { Text(it ?: "File under a client", style = FoundryType.bodyMdMedium, color = c.text1) }
            Text(note ?: if (client != null) "In their Portal page, for your team." else "Puts it in their Portal page, for your team.", style = FoundryType.caption, color = if (wrong) c.dangerText else c.text4)
        }
        Icon(FoundryIcons.Chevron, null, Modifier.size(16.dp), c.text4)
    }
    if (open) ClientPicker(container, client?.id, onDismiss = { open = false }) { open = false; if (it?.id != client?.id || wrong) onPick(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClientPicker(container: AppContainer, current: String?, onDismiss: () -> Unit, onPick: (OsClient?) -> Unit) {
    val c = FoundryTheme.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismiss, sheetState = sheet, containerColor = c.surface0, shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)) {
        ClientList(container, current, onPick)
    }
}

@Composable
internal fun ClientList(container: AppContainer, current: String?, onPick: (OsClient?) -> Unit) {
    val c = FoundryTheme.colors
    var clients by remember { mutableStateOf(container.knownClients) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        if (!container.foundryReady) { error = "Sign in to Foundry in Settings to see your clients."; return@LaunchedEffect }
        runCatching { container.osApi.clients() }.onSuccess { clients = it; container.knownClients = it }.onFailure {
            if (clients == null) error = if ((it as? IngestHttpException)?.status == 404) "Your Foundry can't file recordings from the phone yet." else "Couldn't reach Foundry. Check you're online."
        }
    }
    Column(Modifier.navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            Text("File under a client", style = FoundryType.heading4, color = c.text1, modifier = Modifier.semantics { heading() })
            Text("Everyone on your team who can open the client in Portal will be able to play it and read the notes and transcript. The client won't, unless someone shares them.", style = FoundryType.bodySm, color = c.text3)
            if ((clients?.size ?: 0) > 7) SearchField(query, { query = it }, "Find a client")
        }
        val all = clients
        when {
            error != null -> Column(Modifier.padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                Text(error!!, style = FoundryType.bodySm, color = c.dangerText)
                if (container.foundryReady) FoundryButton("Try again", { attempt++ }, icon = FoundryIcons.Retry)
            }
            all == null -> Skeleton(5, Modifier.padding(FoundrySpacing.md))
            else -> LazyColumn(Modifier.heightIn(max = 460.dp).padding(top = FoundrySpacing.xs)) {
                if (current != null) item(key = "none") { Choice("No client, just me", false) { onPick(null) }; HorizontalDivider(color = c.border3) }
                val shown = all.filter { it.name.contains(query.trim(), ignoreCase = true) }
                items(shown, key = { it.id }) { Choice(it.name, it.id == current) { onPick(it) } }
                if (shown.isEmpty()) item {
                    Text(if (all.isEmpty()) "You aren't on any clients yet. An Admin can add you in Foundry." else "No client matches “${query.trim()}”.", style = FoundryType.bodySm, color = c.text3, modifier = Modifier.padding(FoundrySpacing.md))
                }
            }
        }
    }
}

@Composable
private fun Choice(name: String, on: Boolean, onClick: () -> Unit) {
    val c = FoundryTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = on }.padding(horizontal = FoundrySpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = if (on) FoundryType.bodyMdMedium else FoundryType.bodyMd, color = if (on) c.brand else c.text1, modifier = Modifier.weight(1f))
        if (on) Icon(FoundryIcons.Check, null, Modifier.size(18.dp), c.brand)
    }
}
