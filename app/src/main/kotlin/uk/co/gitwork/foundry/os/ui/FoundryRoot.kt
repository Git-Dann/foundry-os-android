package uk.co.gitwork.foundry.os.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.MutableStateFlow
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import uk.co.gitwork.foundry.os.AppContainer
import uk.co.gitwork.foundry.os.MainActivity

/**
 * Top-level destinations. Only surfaces that work are listed (spec §38: no non-functional
 * UI). Remote agents live under Settings. Projects and Memory join this list as they ship; the route
 * table is the extension point, not a hard-coded layout.
 */
enum class Destination(val route: String, val label: String, val mark: String) {
    HOME("home", "Home", "01"),
    CAPTURE("capture", "Capture", "02"),
    INBOX("inbox", "Inbox", "03"),
    ASSISTANT("assistant", "Assistant", "04"),
    SETTINGS("settings", "Settings", "05"),
}

@Composable
fun FoundryRoot(container: AppContainer, launchRequests: MutableStateFlow<String?>, signInResult: MutableStateFlow<String?>) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val unread by container.database.inbox().observeUnread().collectAsStateWithLifecycle(0)
    val request by launchRequests.collectAsStateWithLifecycle()
    val c = FoundryTheme.colors

    fun go(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    LaunchedEffect(request) {
        when (request) {
            MainActivity.ACTION_START_CAPTURE -> go("${Destination.CAPTURE.route}?autostart=true")
            MainActivity.ACTION_OPEN_CAPTURE -> go(Destination.CAPTURE.route)
            MainActivity.ACTION_OPEN_SETTINGS -> go(Destination.SETTINGS.route)
            MainActivity.ACTION_OPEN_ASSISTANT -> go(Destination.ASSISTANT.route)
            MainActivity.ACTION_OPEN_AGENTS -> nav.navigate("agents")
            else -> request?.removePrefix("${MainActivity.ACTION_OPEN_MEETING}:")?.takeIf { it != request }?.let { nav.navigate("meeting/$it") }
        }
        if (request != null) launchRequests.value = null
    }

    Scaffold(
        containerColor = c.canvas,
        bottomBar = {
            Column {
                HorizontalDivider(color = c.border2)
                NavigationBar(containerColor = c.surface0, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
                    Destination.entries.forEach { d ->
                        val selected = backStack?.destination?.route?.substringBefore("?") == d.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { go(d.route) },
                            icon = {
                                if (d == Destination.INBOX && unread > 0) {
                                    BadgedBox(badge = {
                                        Badge(containerColor = c.brand, modifier = Modifier.offset(x = 6.dp, y = (-2).dp)) {
                                            Text(if (unread > 9) "9+" else "$unread", style = FoundryType.caption)
                                        }
                                    }) {
                                        Text(d.mark, style = FoundryType.dataLabel)
                                    }
                                } else Text(d.mark, style = FoundryType.dataLabel)
                            },
                            label = { Text(d.label, style = FoundryType.caption) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = c.brand, selectedTextColor = c.brand,
                                unselectedIconColor = c.text4, unselectedTextColor = c.text4,
                                indicatorColor = c.brandSoft,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().background(c.canvas).padding(padding)) {
            NavHost(nav, startDestination = Destination.HOME.route) {
                composable(Destination.HOME.route) {
                    HomeScreen(container, onCapture = { go(Destination.CAPTURE.route) },
                        onOpenRecording = { nav.navigate("recording/$it") },
                        onInbox = { go(Destination.INBOX.route) }, onSettings = { go(Destination.SETTINGS.route) })
                }
                composable("${Destination.CAPTURE.route}?autostart={autostart}") { entry ->
                    val auto = entry.arguments?.getString("autostart") == "true"
                    CaptureScreen(container, autoStart = auto, onOpenRecording = { nav.navigate("recording/$it") })
                }
                composable(Destination.INBOX.route) {
                    InboxScreen(container, onOpenRecording = { nav.navigate("recording/$it") }, onOpenMeeting = { nav.navigate("meeting/$it") })
                }
                composable(Destination.ASSISTANT.route) { AssistantScreen(container, onRecord = { go("${Destination.CAPTURE.route}?autostart=true") }) }
                composable(Destination.SETTINGS.route) { SettingsScreen(container, signInResult, onAgents = { nav.navigate("agents") }, onBenchmark = { nav.navigate("bench") }) }
                composable("agents") { AgentsScreen(container) }
                composable("bench") { BenchmarkScreen(container, onBack = { nav.popBackStack() }) }
                composable("meeting/{id}") { entry ->
                    MeetingScreen(container, entry.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
                }
                composable("recording/{id}") { entry ->
                    RecordingScreen(container, entry.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
                }
            }
        }
    }
}
