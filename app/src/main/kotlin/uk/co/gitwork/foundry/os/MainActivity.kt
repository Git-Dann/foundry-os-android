package uk.co.gitwork.foundry.os

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.flow.MutableStateFlow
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
                FoundryRoot(container, launchRequests)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_START_CAPTURE -> launchRequests.value = ACTION_START_CAPTURE
            ACTION_OPEN_CAPTURE -> launchRequests.value = ACTION_OPEN_CAPTURE
        }
    }

    companion object {
        const val ACTION_START_CAPTURE = "uk.co.gitwork.foundry.os.START_CAPTURE"
        const val ACTION_OPEN_CAPTURE = "uk.co.gitwork.foundry.os.OPEN_CAPTURE"
    }
}
