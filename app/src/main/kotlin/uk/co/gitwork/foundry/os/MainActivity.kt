package uk.co.gitwork.foundry.os

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.core.model.capture.CaptureMode
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.os.ui.FoundryRoot

class MainActivity : ComponentActivity() {
    /** One-shot navigation requests from intents (tile, notification). */
    val launchRequests = MutableStateFlow<String?>(null)
    private val container get() = (application as FoundryApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent, fresh = savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0)
        setContent {
            FoundryTheme {
                FoundryRoot(container, launchRequests)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?, fresh: Boolean = true) {
        val data = intent?.data
        if (intent?.action == Intent.ACTION_VIEW && data != null && data.path == "/oauth/callback") {
            lifecycleScope.launch {
                container.signInResult.value = try {
                    withContext(Dispatchers.IO) { container.foundryAuth.completeSignIn(data) }
                    container.syncSettings.useFoundry(container.foundryAuth.baseUrl().orEmpty())
                    container.refreshSyncConfigCache()
                    container.carryOn()
                    container.dayFeed.refresh(force = true)
                    "Signed in to Foundry."
                } catch (e: Exception) {
                    "Sign-in failed: ${e.message ?: "unknown error"}"
                }
                launchRequests.value = ACTION_OPEN_SETTINGS
            }
            return
        }
        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) { launchRequests.value = ACTION_HOME; return }
        when (intent?.action) {
            // Once only: a rotated or restored screen is handed the same intent again.
            Intent.ACTION_SEND -> if (fresh) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(container::bringIn)
            ACTION_START_CAPTURE -> {
                val mode = CaptureMode.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_MODE) } ?: CaptureMode.VOICE_NOTE
                container.captureRequest.value = CaptureRequest(mode, intent.getStringExtra(EXTRA_TITLE))
                launchRequests.value = ACTION_OPEN_CAPTURE
            }
            ACTION_OPEN_CAPTURE -> launchRequests.value = ACTION_OPEN_CAPTURE
            ACTION_OPEN_ASSISTANT -> launchRequests.value = ACTION_OPEN_ASSISTANT
            ACTION_OPEN_AGENTS -> launchRequests.value = ACTION_OPEN_AGENTS
            ACTION_OPEN_RECORDING -> intent.getStringExtra(EXTRA_ID)?.let { launchRequests.value = "$ACTION_OPEN_RECORDING:$it" }
            ACTION_OPEN_MEETING -> intent.getStringExtra(EXTRA_ID)?.let { launchRequests.value = "$ACTION_OPEN_MEETING:$it" }
        }
    }

    companion object {
        const val ACTION_START_CAPTURE = "uk.co.gitwork.foundry.os.START_CAPTURE"
        const val ACTION_OPEN_CAPTURE = "uk.co.gitwork.foundry.os.OPEN_CAPTURE"
        const val ACTION_OPEN_SETTINGS = "uk.co.gitwork.foundry.os.OPEN_SETTINGS"
        const val ACTION_OPEN_ASSISTANT = "uk.co.gitwork.foundry.os.OPEN_ASSISTANT"
        const val ACTION_OPEN_AGENTS = "uk.co.gitwork.foundry.os.OPEN_AGENTS"
        const val ACTION_OPEN_MEETING = "uk.co.gitwork.foundry.os.OPEN_MEETING"
        const val ACTION_OPEN_RECORDING = "uk.co.gitwork.foundry.os.OPEN_RECORDING"
        const val ACTION_HOME = "uk.co.gitwork.foundry.os.HOME"
        const val EXTRA_ID = "id"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_TITLE = "title"

        /** Opens Capture and starts recording there, after its usual checks. */
        fun capture(context: Context, mode: CaptureMode = CaptureMode.VOICE_NOTE, title: String? = null): Intent =
            Intent(context, MainActivity::class.java).setAction(ACTION_START_CAPTURE).putExtra(EXTRA_MODE, mode.name).putExtra(EXTRA_TITLE, title)
    }
}
