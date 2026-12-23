package uk.co.gitwork.foundry.os.assistant

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.core.sync.AssistantReply
import uk.co.gitwork.foundry.core.sync.ChatTurn
import uk.co.gitwork.foundry.core.sync.PendingAction
import uk.co.gitwork.foundry.core.sync.PhoneAction
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.MainActivity
import uk.co.gitwork.foundry.os.speech.Command
import uk.co.gitwork.foundry.os.speech.SpeechException

/**
 * The one conversation with Foundry, shared by the assistant screen and the panel that opens over
 * other apps, so you can start in one and carry on in the other. Kept in memory only.
 *
 * What a person says is tried as a phone command first (works offline, nothing sent); anything
 * else goes to Foundry. A change to Foundry always waits for a tap on Approve: a spoken "yes"
 * isn't accepted, because the microphone can't tell whose it was.
 */
class Conversation(private val context: Context, private val c: AppContainer, private val scope: CoroutineScope) {
    enum class Phase { IDLE, LISTENING, HEARING, THINKING }
    data class State(
        val turns: List<ChatTurn> = emptyList(),
        val pending: PendingAction? = null,
        val phoneActions: List<PhoneAction> = emptyList(),
        val phase: Phase = Phase.IDLE,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _level = MutableStateFlow(0f)
    /** How loud the person is, 0..1, for the meter. */
    val level: StateFlow<Float> = _level
    private var job: Job? = null
    @Volatile private var doneTalking = false

    /** Listens for one request, on this phone. Call only from a visible screen. */
    fun listen() {
        if (_state.value.phase != Phase.IDLE) return
        c.voiceOutput.stop()
        if (c.captureEngine.status.value is CaptureStatus.Active) {
            _state.update { it.copy(error = "A recording is using the microphone. Type instead, or stop the recording first.") }
            return
        }
        doneTalking = false
        work(Phase.LISTENING) {
            val text = c.voiceInput.listen({ _level.value = it }, { doneTalking }) { _state.update { s -> s.copy(phase = Phase.HEARING) } }
            if (text != null) answer(text, aloud = true)
        }
    }

    /** The person tapped to say they've finished. */
    fun finishTalking() { doneTalking = true }

    fun send(text: String) {
        if (text.isBlank() || _state.value.phase != Phase.IDLE) return
        c.voiceOutput.stop()
        work(Phase.THINKING) { answer(text.trim(), aloud = false) }
    }

    fun resolve(action: PendingAction, approve: Boolean) {
        if (_state.value.phase != Phase.IDLE) return
        // The request stays on screen until Foundry answers, so a dropped connection can be retried.
        work(Phase.THINKING) { show(c.osApi.resolve(action.id, approve), aloud = false) }
    }

    fun confirm(action: PhoneAction, yes: Boolean) {
        _state.update { it.copy(phoneActions = it.phoneActions - action) }
        if (!yes) return
        if (action.type == "start_recording") record(CaptureMode.entries.firstOrNull { it.name == action.mode } ?: CaptureMode.VOICE_NOTE, action.title)
        else remind(action)
    }

    /** Stops listening, waiting or speaking. A change already approved still completes on Foundry. */
    fun stop() {
        job?.cancel()
        c.voiceOutput.stop()
        _state.update { it.copy(phase = Phase.IDLE) }
    }

    /** The panel closed: the microphone must not outlive the screen that shows it. */
    fun stopListening() { if (_state.value.phase == Phase.LISTENING) stop() }

    fun clear() { stop(); _state.value = State() }

    private fun work(phase: Phase, block: suspend () -> Unit) {
        _state.update { it.copy(phase = phase, error = null) }
        val before = job
        job = scope.launch(Dispatchers.Default) {
            before?.join()
            try {
                block()
                _state.update { it.copy(phase = Phase.IDLE) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(phase = Phase.IDLE, error = if (e is SpeechException) e.message else "Couldn't reach Foundry: ${e.message ?: "unknown error"}") }
            }
        }
    }

    private suspend fun answer(text: String, aloud: Boolean) {
        _state.update { it.copy(turns = it.turns + ChatTurn("user", text), phase = Phase.THINKING) }
        Command.parse(text)?.let { cmd -> onPhone(cmd)?.let { said -> show(AssistantReply(said), aloud); return } }
        if (!c.foundryReady) { show(AssistantReply("Sign in to Foundry in Settings and I can answer that. Recording, timers, alarms and opening apps work without it."), aloud); return }
        val turns = _state.value.turns.takeLast(MAX_TURNS).dropWhile { it.role != "user" }
        show(c.osApi.chat(turns), aloud)
    }

    private fun show(reply: AssistantReply, aloud: Boolean) {
        _state.update {
            it.copy(turns = if (reply.text.isBlank()) it.turns else it.turns + ChatTurn("assistant", reply.text), pending = reply.pendingAction, phoneActions = reply.phoneActions)
        }
        if (!aloud || !c.speech.speakAnswers) return
        val ask = reply.pendingAction?.let { "I need your OK: ${it.summary}. Tap approve on the screen." }
        c.voiceOutput.speak(listOfNotNull(reply.text.ifBlank { null }, ask).joinToString("\n"))
    }

    /** What to say once it's done, or null when it wasn't a phone matter after all. */
    private suspend fun onPhone(cmd: Command): String? {
        val capturing = c.captureEngine.status.value is CaptureStatus.Active
        return when (cmd) {
            is Command.Record -> if (capturing) "You're already recording." else { record(cmd.mode, null); "Opening the recorder." }
            Command.StopRecording -> if (capturing) { c.captureEngine.stop(); "Stopped. It's saved on this phone." } else "Nothing is recording."
            Command.Bookmark -> if (capturing) { c.captureEngine.addBookmark(); "Bookmarked." } else null
            is Command.OpenApp -> c.apps.named(cmd.name)?.let { if (c.apps.open(it)) "Opening ${it.label}." else "I couldn't open ${it.label}." }
            is Command.Timer -> clock(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, cmd.seconds), "Timer set for ${spoken(cmd.seconds)}.")
            is Command.Alarm -> clock(
                Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, cmd.hour).putExtra(AlarmClock.EXTRA_MINUTES, cmd.minute),
                "Alarm set for %02d:%02d.".format(cmd.hour, cmd.minute),
            )
        }
    }

    private fun clock(intent: Intent, done: String): String =
        if (runCatching { context.startActivity(intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) done
        else "There's no clock app that can do that."

    /** Opens the Capture screen, which asks for consent where it's needed and shows the microphone. */
    private fun record(mode: CaptureMode, title: String?) = context.startActivity(MainActivity.capture(context, mode, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** Hands the reminder to the clock app, which shows it before saving. */
    private fun remind(a: PhoneAction) {
        val at = runCatching { OffsetDateTime.parse(a.at).atZoneSameInstant(ZoneId.systemDefault()) }.getOrNull()
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_MESSAGE, a.text ?: "Foundry reminder").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (at != null) intent.putExtra(AlarmClock.EXTRA_HOUR, at.hour).putExtra(AlarmClock.EXTRA_MINUTES, at.minute)
        if (runCatching { context.startActivity(intent) }.isFailure) _state.update { it.copy(error = "There's no clock app to set that reminder.") }
    }

    companion object {
        private const val MAX_TURNS = 40

        /** "1 hour 30 minutes". Pure. */
        fun spoken(seconds: Int): String = listOf(seconds / 3600 to "hour", seconds % 3600 / 60 to "minute", seconds % 60 to "second")
            .filter { it.first > 0 }.joinToString(" ") { (n, unit) -> "$n $unit${if (n == 1) "" else "s"}" }
    }
}
