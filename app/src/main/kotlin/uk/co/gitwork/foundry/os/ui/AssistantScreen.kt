package uk.co.gitwork.foundry.os.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.gitwork.foundry.core.sync.ChatTurn
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.components.ButtonVariant
import uk.co.gitwork.foundry.designsystem.components.FoundryButton
import uk.co.gitwork.foundry.designsystem.components.PageTitle
import uk.co.gitwork.foundry.designsystem.components.WidgetCard
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.MainActivity
import uk.co.gitwork.foundry.os.assistant.Conversation
import uk.co.gitwork.foundry.os.speech.SpeechPack
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.delay
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.components.Appear
import uk.co.gitwork.foundry.designsystem.components.IconAction
import uk.co.gitwork.foundry.designsystem.components.TypingDots
import uk.co.gitwork.foundry.designsystem.components.Waveform

/**
 * Step 12–13: talk to Foundry, by voice or keyboard. Speech becomes text on the phone; the text
 * goes to Foundry, which answers with the workspace's own key (nothing in the app). Changes to
 * Foundry come back as a request to approve here; phone actions are confirmed here first.
 */
@Composable
fun AssistantScreen(container: AppContainer, onSettings: () -> Unit) {
    LifecycleStartEffect(Unit) { onStopOrDispose { container.conversation.stopListening() } }
    Column(Modifier.fillMaxSize().imePadding()) {
        ConversationList(container, Modifier.weight(1f)) {
            PageTitle("Assistant", subtitle = "Ask about your tasks, clients and recordings. Changes need your OK.")
        }
        ConversationInput(container, onSettings)
    }
}

/** The same conversation as a panel over whatever is on screen, opened by the power button. */
@Composable
fun AssistPanel(container: AppContainer, onClose: () -> Unit, onOpen: (String) -> Unit) {
    val c = FoundryTheme.colors
    val none = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
            .clickable(none, indication = null, onClickLabel = "Close", onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().clickable(none, indication = null) {} // taps on the panel aren't taps on what's behind
                .background(c.canvas, RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)).navigationBarsPadding().imePadding(),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = FoundrySpacing.md, end = FoundrySpacing.xs, top = FoundrySpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                Text("FOUNDRY", style = FoundryType.widgetHeader, color = c.text4, modifier = Modifier.weight(1f))
                FoundryButton("Open", { onOpen(MainActivity.ACTION_OPEN_ASSISTANT) }, variant = ButtonVariant.TERTIARY)
                FoundryButton("Close", onClose, variant = ButtonVariant.TERTIARY)
            }
            ConversationList(container, Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.5f).dp))
            ConversationInput(container, onSettings = { onOpen(MainActivity.ACTION_OPEN_SETTINGS) })
        }
    }
}

@Composable
private fun ConversationList(container: AppContainer, modifier: Modifier, header: @Composable (() -> Unit)? = null) {
    val c = FoundryTheme.colors
    val chat = container.conversation
    val s by chat.state.collectAsStateWithLifecycle()
    val idle = s.phase == Conversation.Phase.IDLE
    val list = rememberLazyListState()
    LaunchedEffect(s.turns.size, s.pending, s.phoneActions.size, s.phase) {
        val last = list.layoutInfo.totalItemsCount - 1
        if (s.turns.isNotEmpty() && last >= 0) list.animateScrollToItem(last)
    }

    LazyColumn(modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(FoundrySpacing.md), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
        header?.let { item { it() } }
        if (s.turns.isEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.sm)) {
                Text(
                    if (container.foundryReady) "Tap one to try it, or ask your own."
                    else "Recording, timers, alarms and opening apps work now. Sign in to Foundry in Settings to ask about your work.",
                    style = FoundryType.bodySm, color = c.text3,
                )
                val ideas = if (container.foundryReady) listOf("What's overdue?", "What's on today?", "What came out of my last meeting?", "Set a timer for ten minutes")
                    else listOf("Set a timer for ten minutes", "Record a voice note")
                Chips(ideas, picked = "", { it }, chat::send)
            }
        }
        items(s.turns) { Appear { Bubble(it) } }
        s.pending?.let { p ->
            item(key = "pending-${p.id}") {
                WidgetCard(0, "Approve this change?") {
                    Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                        Text(p.summary, style = FoundryType.bodyMdMedium, color = c.text1)
                        Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                            FoundryButton("Approve", variant = ButtonVariant.PRIMARY, enabled = idle, onClick = { chat.resolve(p, true) })
                            FoundryButton("Decline", enabled = idle, onClick = { chat.resolve(p, false) })
                        }
                    }
                }
            }
        }
        items(s.phoneActions) { a ->
            WidgetCard(0, if (a.type == "set_reminder") "Set this reminder?" else "Start recording?") {
                Column(verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                    Text(a.text ?: a.title ?: a.mode?.lowercase()?.replace('_', ' ') ?: "Voice note", style = FoundryType.bodyMdMedium, color = c.text1)
                    a.at?.let { Text(it, style = FoundryType.timestamp, color = c.text4) }
                    Row(horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                        FoundryButton("Yes", variant = ButtonVariant.PRIMARY, onClick = { chat.confirm(a, true) })
                        FoundryButton("No", onClick = { chat.confirm(a, false) })
                    }
                }
            }
        }
        val status = when (s.phase) {
            Conversation.Phase.IDLE -> null
            Conversation.Phase.LISTENING -> "Listening…"
            Conversation.Phase.HEARING -> "Working out what you said…"
            Conversation.Phase.THINKING -> "Thinking…"
        }
        status?.let { item(key = "status") {
            Row(Modifier.animateItem(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
                TypingDots()
                Text(it, style = FoundryType.bodySm, color = c.text3, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        } }
        s.error?.let { item { Text(it, style = FoundryType.bodySm, color = c.dangerText) } }
        if (s.turns.isNotEmpty() && idle) item { FoundryButton("New conversation", { chat.clear() }, variant = ButtonVariant.TERTIARY) }
    }
}

@Composable
private fun ConversationInput(container: AppContainer, onSettings: () -> Unit) {
    val c = FoundryTheme.colors
    val chat = container.conversation
    val s by chat.state.collectAsStateWithLifecycle()
    val level by chat.level.collectAsStateWithLifecycle()
    val speaking by container.voiceOutput.speaking.collectAsStateWithLifecycle()
    val installed by container.packs.installed.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    var refused by remember { mutableStateOf(false) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> refused = !ok; if (ok) chat.listen() }
    val canHear = SpeechPack.TRANSCRIPTION in installed
    val idle = s.phase == Conversation.Phase.IDLE

    fun send() { if (draft.isNotBlank() && idle) { chat.send(draft); draft = "" } }

    Column(Modifier.fillMaxWidth().padding(FoundrySpacing.sm), verticalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
        AnimatedVisibility(s.phase == Conversation.Phase.LISTENING) {
            var tick by remember { mutableLongStateOf(0L) }
            LaunchedEffect(Unit) { while (true) { delay(60); tick++ } }
            Waveform(level, tick, live = true)
        }
        if (refused) Text("Microphone permission was refused. Allow it in Android's settings to talk.", style = FoundryType.caption, color = c.dangerText)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            val wide = Modifier.weight(1f).heightIn(min = 56.dp)
            when {
                s.phase == Conversation.Phase.LISTENING -> {
                    FoundryButton("Done talking", { chat.finishTalking() }, wide, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Check)
                    FoundryButton("Cancel", { chat.stop() }, Modifier.heightIn(min = 56.dp))
                }
                !idle -> FoundryButton("Stop", { chat.stop() }, wide)
                speaking -> FoundryButton("Stop speaking", { container.voiceOutput.stop() }, wide)
                canHear -> FoundryButton("Talk", { if (container.voiceInput.hasPermission) chat.listen() else mic.launch(Manifest.permission.RECORD_AUDIO) }, wide, variant = ButtonVariant.PRIMARY, icon = FoundryIcons.Mic)
                else -> FoundryButton("Set up talking", onSettings, wide)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs)) {
            OutlinedTextField(
                value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f).semantics { contentDescription = "Message Foundry" },
                placeholder = { Text("Or type", style = FoundryType.bodySm, color = c.text4) },
                textStyle = FoundryType.bodyMd, maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                shape = RoundedCornerShape(6.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.brand, unfocusedBorderColor = c.border1, focusedContainerColor = c.surface0, unfocusedContainerColor = c.surface0),
            )
            IconAction(FoundryIcons.Send, "Send", ::send, tint = c.brand, enabled = draft.isNotBlank() && idle)
        }
    }
}

@Composable
private fun Bubble(t: ChatTurn) {
    val c = FoundryTheme.colors
    val mine = t.role == "user"
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            t.text, style = FoundryType.bodyMd, color = c.text1,
            modifier = Modifier.widthIn(max = 320.dp)
                .background(if (mine) c.brandSoft else c.surface0, RoundedCornerShape(8.dp))
                .padding(horizontal = FoundrySpacing.sm, vertical = FoundrySpacing.xs),
        )
    }
}
