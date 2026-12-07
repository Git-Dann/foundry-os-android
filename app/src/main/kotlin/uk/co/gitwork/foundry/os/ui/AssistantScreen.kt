package uk.co.gitwork.foundry.os.ui

import android.content.Intent
import android.provider.AlarmClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.time.OffsetDateTime
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.sync.AssistantReply
import uk.co.gitwork.foundry.core.sync.ChatTurn
import uk.co.gitwork.foundry.core.sync.PendingAction
import uk.co.gitwork.foundry.core.sync.PhoneAction
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer

/**
 * Step 12–13: talk to Foundry. Claude answers on Foundry's side with the workspace's own key
 * (nothing in the app). Changes to Foundry come back as a request to approve here; phone
 * actions (a reminder, a recording) are confirmed here before anything happens.
 */
@Composable
fun AssistantScreen(container: AppContainer, onRecord: () -> Unit) {
    val c = FoundryTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val turns = remember { mutableStateListOf<ChatTurn>() }
    var pending by remember { mutableStateOf<PendingAction?>(null) }
    val phoneActions = remember { mutableStateListOf<PhoneAction>() }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()

    fun apply(reply: AssistantReply) {
        if (reply.text.isNotBlank()) turns += ChatTurn("assistant", reply.text)
        pending = reply.pendingAction
        phoneActions.clear(); phoneActions += reply.phoneActions
    }

    fun run(block: suspend () -> AssistantReply) {
        busy = true; error = null
        scope.launch {
            runCatching { block() }.onSuccess(::apply).onFailure { error = it.message ?: "Something went wrong." }
            busy = false
        }
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || busy) return
        turns += ChatTurn("user", text)
        draft = ""
        run { container.osApi.chat(turns.toList()) }
    }

    LaunchedEffect(turns.size, pending, busy) { if (turns.isNotEmpty()) list.animateScrollToItem(turns.size) }

    if (!container.foundryReady) {
        Column(Modifier.padding(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
            PageTitle("Assistant")
            Text("Sign in with Foundry (Settings → Account) to use the assistant. It runs on Foundry, so it needs a connection.",
                style = FoundryType.bodySm, color = c.text3)
        }
        return
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
            item {
                PageTitle("Assistant", subtitle = "Ask about your tasks, clients and recordings. Changes need your OK.")
            }
            if (turns.isEmpty()) item {
                Text("Try “What's overdue?”, “What did we agree with Sam last week?” or “Remember I prefer mornings for calls.”",
                    style = FoundryType.bodySm, color = c.text3)
            }
            items(turns) { t -> Bubble(t) }
            pending?.let { p ->
                item(key = "pending-${p.id}") {
                    WidgetCard(0, "Approve this change?") {
                        Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                            Text(p.summary, style = FoundryType.bodyMdMedium, color = c.text1)
                            Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                                FoundryButton("Approve", variant = ButtonVariant.PRIMARY, enabled = !busy, onClick = { pending = null; run { container.osApi.resolve(p.id, true) } })
                                FoundryButton("Decline", variant = ButtonVariant.SECONDARY, enabled = !busy, onClick = { pending = null; run { container.osApi.resolve(p.id, false) } })
                            }
                        }
                    }
                }
            }
            items(phoneActions.toList()) { a ->
                WidgetCard(0, if (a.type == "set_reminder") "Set this reminder?" else "Start recording?") {
                    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                        Text(a.text ?: a.title ?: a.mode ?: "", style = FoundryType.bodyMdMedium, color = c.text1)
                        a.at?.let { Text(it, style = FoundryType.timestamp, color = c.text4) }
                        Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                            FoundryButton("Yes", variant = ButtonVariant.PRIMARY, onClick = {
                                phoneActions.remove(a)
                                if (a.type == "start_recording") onRecord() else setReminder(context, a)
                            })
                            FoundryButton("No", variant = ButtonVariant.SECONDARY, onClick = { phoneActions.remove(a) })
                        }
                    }
                }
            }
            if (busy) item { Text("Thinking…", style = FoundryType.bodySm, color = c.text3, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            error?.let { item { Text(it, style = FoundryType.bodySm, color = c.dangerText) } }
        }
        Row(Modifier.fillMaxWidth().padding(FoundrySpacing.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            OutlinedTextField(
                value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Message Foundry", style = FoundryType.bodySm, color = c.text4) },
                textStyle = FoundryType.bodyMd, maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send() }),
                shape = RoundedCornerShape(6.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.brand, unfocusedBorderColor = c.border1, focusedContainerColor = c.surface0, unfocusedContainerColor = c.surface0),
            )
            FoundryButton("Send", variant = ButtonVariant.PRIMARY, enabled = draft.isNotBlank() && !busy, onClick = ::send)
        }
    }
}

@Composable
private fun Bubble(t: ChatTurn) {
    val c = FoundryTheme.colors
    val mine = t.role == "user"
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            t.text,
            style = FoundryType.bodyMd,
            color = if (mine) c.text1 else c.text1,
            modifier = Modifier.widthIn(max = 320.dp)
                .background(if (mine) c.brandSoft else c.surface0, RoundedCornerShape(8.dp))
                .padding(horizontal = FoundrySpacing.sm, vertical = FoundrySpacing.xs),
        )
    }
}

/** Hands the reminder to the clock app, which shows it before saving. */
private fun setReminder(context: android.content.Context, a: PhoneAction) {
    val at = runCatching { OffsetDateTime.parse(a.at) }.getOrNull()
    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
        putExtra(AlarmClock.EXTRA_MESSAGE, a.text ?: "Foundry reminder")
        at?.atZoneSameInstant(java.time.ZoneId.systemDefault())?.let {
            putExtra(AlarmClock.EXTRA_HOUR, it.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, it.minute)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
