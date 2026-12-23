package uk.co.gitwork.foundry.os.assistant

import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.FoundryApplication
import uk.co.gitwork.foundry.os.MainActivity
import uk.co.gitwork.foundry.os.ui.AssistPanel

/**
 * Hold the power button (or swipe from a corner) and this opens over whatever is on screen,
 * already listening. It listens by itself only when Foundry is the phone's chosen assistant:
 * otherwise any app could start this screen, and so the microphone. It shows nothing over the
 * lock screen, and the microphone stops when it closes.
 */
class AssistActivity : ComponentActivity() {
    private val container: AppContainer get() = (application as FoundryApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container.apps.start()
        setContent {
            FoundryTheme {
                AssistPanel(container, onClose = { container.voiceOutput.stop(); finish() }, onOpen = { action ->
                    startActivity(Intent(this, MainActivity::class.java).setAction(action))
                    finish()
                })
            }
        }
        if (savedInstanceState == null) begin()
    }

    /** Held again while open: finish what's being said, or ask something else. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (container.conversation.state.value.phase == Conversation.Phase.LISTENING) container.conversation.finishTalking() else begin()
    }

    private fun begin() {
        val chosen = getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        if (chosen && container.voiceInput.ready) container.conversation.listen()
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        container.conversation.stopListening()
        finish()
    }
}
