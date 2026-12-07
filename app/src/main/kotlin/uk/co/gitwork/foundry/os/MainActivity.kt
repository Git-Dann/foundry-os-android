package uk.co.gitwork.foundry.os

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.os.ui.FoundryRoot

class MainActivity : ComponentActivity() {
    /** One-shot navigation requests from intents (tile, notification). */
    val launchRequests = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        val container = (application as FoundryApplication).container
        setContent {
            FoundryTheme {
                FoundryRoot(container, launchRequests, signInResult)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Result of the last "Sign in with Foundry", for Settings to show. */
    val signInResult = MutableStateFlow<String?>(null)

    private fun handle(intent: Intent?) {
        val data = intent?.data
        if (intent?.action == Intent.ACTION_VIEW && data != null && data.path == "/oauth/callback") {
            val container = (application as FoundryApplication).container
            lifecycleScope.launch {
                signInResult.value = try {
                    withContext(Dispatchers.IO) { container.foundryAuth.completeSignIn(data) }
                    container.syncSettings.useFoundry(container.foundryAuth.baseUrl().orEmpty())
                    container.refreshSyncConfigCache()
                    "Signed in to Foundry."
                } catch (e: Exception) {
                    "Sign-in failed: ${e.message ?: "unknown error"}"
                }
                launchRequests.value = ACTION_OPEN_SETTINGS
            }
            return
        }
        when (intent?.action) {
            ACTION_START_CAPTURE -> launchRequests.value = ACTION_START_CAPTURE
            ACTION_OPEN_CAPTURE -> launchRequests.value = ACTION_OPEN_CAPTURE
            ACTION_OPEN_ASSISTANT -> launchRequests.value = ACTION_OPEN_ASSISTANT
        }
    }

    companion object {
        const val ACTION_START_CAPTURE = "uk.co.gitwork.foundry.os.START_CAPTURE"
        const val ACTION_OPEN_CAPTURE = "uk.co.gitwork.foundry.os.OPEN_CAPTURE"
        const val ACTION_OPEN_SETTINGS = "uk.co.gitwork.foundry.os.OPEN_SETTINGS"
        const val ACTION_OPEN_ASSISTANT = "uk.co.gitwork.foundry.os.OPEN_ASSISTANT"
    }
}
