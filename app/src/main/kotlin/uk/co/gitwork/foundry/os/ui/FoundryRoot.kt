package uk.co.gitwork.foundry.os.ui

import android.app.role.RoleManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.navArgument
import uk.co.gitwork.foundry.designsystem.components.FoundryProgress
import uk.co.gitwork.foundry.designsystem.components.IconAction
import uk.co.gitwork.foundry.os.BringingIn
import uk.co.gitwork.foundry.core.audio.CaptureStatus
import uk.co.gitwork.foundry.core.audio.RecordingService
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.components.StatusDot
import uk.co.gitwork.foundry.designsystem.components.Tone
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing

/**
 * Top-level destinations. Only surfaces that work are listed (spec §38: no non-functional
 * UI). Remote agents live under Settings. Projects and Memory join this list as they ship; the route
 * table is the extension point, not a hard-coded layout.
 */
enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Home", FoundryIcons.Home),
    CAPTURE("capture", "Record", FoundryIcons.Mic),
    INBOX("inbox", "Inbox", FoundryIcons.Inbox),
    ASSISTANT("assistant", "Assistant", FoundryIcons.Spark),
    SETTINGS("settings", "Settings", FoundryIcons.Settings),
}

@Composable
fun FoundryRoot(container: AppContainer, launchRequests: MutableStateFlow<String?>) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val unread by container.database.inbox().observeUnread().collectAsStateWithLifecycle(0)
    val request by launchRequests.collectAsStateWithLifecycle()
    val isHome = rememberRole(RoleManager.ROLE_HOME)
    val c = FoundryTheme.colors
    val capture by container.captureEngine.status.collectAsStateWithLifecycle()
    val active = capture as? CaptureStatus.Active
    val route = backStack?.destination?.route?.substringBefore("?")
    val still = FoundryTheme.preferences.reducedMotion

    fun go(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    LaunchedEffect(request) {
        when (request) {
            MainActivity.ACTION_HOME -> nav.popBackStack(Destination.HOME.route, inclusive = false)
            MainActivity.ACTION_OPEN_CAPTURE -> go(Destination.CAPTURE.route)
            MainActivity.ACTION_OPEN_SETTINGS -> go(Destination.SETTINGS.route)
            MainActivity.ACTION_OPEN_ASSISTANT -> go(Destination.ASSISTANT.route)
            MainActivity.ACTION_OPEN_AGENTS -> nav.navigate("agents")
            else -> if (request?.startsWith(MainActivity.ACTION_OPEN_RECORDING) == true) nav.navigate("recording/${request!!.substringAfter(':')}") else request?.removePrefix("${MainActivity.ACTION_OPEN_MEETING}:")?.takeIf { it != request }?.let { nav.navigate("meeting/$it") }
        }
        if (request != null) launchRequests.value = null
    }

    val incoming by container.bringingIn.collectAsStateWithLifecycle()
    LaunchedEffect(incoming) {
        (incoming as? BringingIn.Done)?.let { container.bringingIn.value = null; nav.navigate("recording/${it.recordingId}") }
    }

    Scaffold(
        containerColor = c.canvas,
        bottomBar = {
            Column {
                AnimatedVisibility(active != null && route != Destination.CAPTURE.route) { active?.let { RecordingBar(it) { go(Destination.CAPTURE.route) } } }
                incoming?.takeIf { it !is BringingIn.Done }?.let { IncomingBar(it, container::cancelBringIn) }
                HorizontalDivider(color = c.border2)
                NavigationBar(containerColor = c.surface0, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
                    Destination.entries.forEach { d ->
                        val selected = route == d.route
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
                                        TabIcon(d.icon, selected)
                                    }
                                } else TabIcon(d.icon, selected)
                            },
                            label = {
                                // Five words share one row, so they grow with the phone's text size only as far as they fit whole.
                                val size = LocalDensity.current
                                CompositionLocalProvider(LocalDensity provides Density(size.density, size.fontScale.coerceAtMost(1.3f))) {
                                    Text(d.label, style = FoundryType.caption, maxLines = 1, softWrap = false)
                                }
                            },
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
            // Tabs fade into each other. A screen that opens over another slides in, and back out the way it came.
            NavHost(
                nav, startDestination = Destination.HOME.route,
                enterTransition = { if (still) EnterTransition.None else if (targetState.isTab()) fadeIn(tween(200)) else slideInHorizontally(tween(320)) { it / 4 } + fadeIn(tween(200)) },
                exitTransition = { if (still) ExitTransition.None else if (targetState.isTab()) fadeOut(tween(120)) else slideOutHorizontally(tween(320)) { -it / 8 } + fadeOut(tween(200)) },
                popEnterTransition = { if (still) EnterTransition.None else slideInHorizontally(tween(320)) { -it / 8 } + fadeIn(tween(200)) },
                popExitTransition = { if (still) ExitTransition.None else if (initialState.isTab()) fadeOut(tween(120)) else slideOutHorizontally(tween(320)) { it / 4 } + fadeOut(tween(200)) },
            ) {
                composable(Destination.HOME.route) {
                    BackHandler(enabled = isHome) { } // the home screen is the bottom: there is nothing behind it
                    HomeScreen(container, launcher = isHome, HomeActions(
                        openCapture = { go(Destination.CAPTURE.route) },
                        record = { container.captureRequest.value = it; go(Destination.CAPTURE.route) },
                        talk = { go(Destination.ASSISTANT.route); if (container.voiceInput.ready) container.conversation.listen() },
                        search = { nav.navigate("search") { launchSingleTop = true } },
                        openRecording = { nav.navigate("recording/$it") }, openMeeting = { nav.navigate("meeting/$it") },
                        inbox = { go(Destination.INBOX.route) }, agents = { nav.navigate("agents") }, settings = { go(Destination.SETTINGS.route) },
                        recordings = { nav.navigate("recordings") }, tasks = { nav.navigate("tasks") }, calendar = { nav.navigate("calendar") },
                    ))
                }
                composable("search") {
                    SearchScreen(container, onOpenRecording = { id, at -> nav.navigate("recording/$id" + if (at > 0) "?at=$at" else "") }, onAsk = { go(Destination.ASSISTANT.route) }, onBack = { nav.popBackStack() })
                }
                composable(Destination.CAPTURE.route) {
                    CaptureScreen(container, onOpenRecording = { nav.navigate("recording/$it") })
                }
                composable(Destination.INBOX.route) {
                    InboxScreen(container, onOpenRecording = { nav.navigate("recording/$it") }, onOpenMeeting = { nav.navigate("meeting/$it") })
                }
                composable(Destination.ASSISTANT.route) { AssistantScreen(container, onSettings = { go(Destination.SETTINGS.route) }) }
                composable(Destination.SETTINGS.route) { SettingsScreen(container, onAgents = { nav.navigate("agents") }) }
                composable("tasks") { TasksScreen(container.osApi::tasks, container.osApi::moveTask, onChanged = { container.dayFeed.refresh(force = true) }, onBack = { nav.popBackStack() }) }
                composable("calendar") {
                    CalendarScreen(container.osApi::calendar, record = { container.captureRequest.value = it; go(Destination.CAPTURE.route) }, onBack = { nav.popBackStack() })
                }
                composable("agents") { AgentsScreen(container, onBack = { nav.popBackStack() }) }
                composable("recordings") { RecordingsScreen(container, onOpen = { nav.navigate("recording/$it") }, onBack = { nav.popBackStack() }) }
                composable("meeting/{id}") { entry ->
                    MeetingScreen(container, entry.arguments?.getString("id").orEmpty(), onOpenRecording = { nav.navigate("recording/$it") }, onBack = { nav.popBackStack() })
                }
                composable("recording/{id}?at={at}", listOf(navArgument("at") { type = NavType.LongType; defaultValue = 0L })) { entry ->
                    RecordingScreen(container, entry.arguments?.getString("id").orEmpty(), at = entry.arguments?.getLong("at") ?: 0, onSettings = { go(Destination.SETTINGS.route) }, onOpenMeeting = { nav.navigate("meeting/$it") }, onBack = { nav.popBackStack() })
                }
            }
        }
    }
}

private fun NavBackStackEntry.isTab() = Destination.entries.any { it.route == destination.route?.substringBefore("?") }

@Composable
private fun TabIcon(icon: ImageVector, selected: Boolean) {
    val scale by animateFloatAsState(if (selected && !FoundryTheme.preferences.reducedMotion) 1.12f else 1f, spring(dampingRatio = 0.45f, stiffness = 500f), label = "tab")
    Icon(icon, null, Modifier.size(24.dp).graphicsLayer { scaleX = scale; scaleY = scale })
}

/** You're being recorded: said on every screen, and one tap from stopping it. */
@Composable
private fun RecordingBar(s: CaptureStatus.Active, onOpen: () -> Unit) {
    val c = FoundryTheme.colors
    Row(
        Modifier.fillMaxWidth().background(c.dangerSoft).clickable(role = Role.Button, onClickLabel = "Open the recorder", onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = FoundrySpacing.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FoundrySpacing.xs),
    ) {
        StatusDot(Tone.DANGER)
        Text(if (s.paused) "Paused" else "Recording", style = FoundryType.bodyMdMedium, color = c.dangerText)
        Text(s.title, style = FoundryType.bodySm, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(RecordingService.formatElapsed(s.elapsedMs), style = FoundryType.timestamp, color = c.dangerText)
    }
}

/** Audio shared from another app, on its way to being a recording. */
@Composable
internal fun IncomingBar(s: BringingIn, onClose: () -> Unit) {
    val c = FoundryTheme.colors
    val failed = s as? BringingIn.Failed
    Column(Modifier.fillMaxWidth().background(if (failed != null) c.dangerSoft else c.surface0)) {
        HorizontalDivider(color = c.border2)
        Row(Modifier.padding(start = FoundrySpacing.md), verticalAlignment = Alignment.CenterVertically) {
            Text(failed?.why ?: "Adding the audio you shared", style = FoundryType.bodySm, color = if (failed != null) c.dangerText else c.text1, modifier = Modifier.weight(1f))
            IconAction(FoundryIcons.Close, if (failed != null) "Dismiss" else "Cancel", onClose)
        }
        if (failed == null) FoundryProgress((s as? BringingIn.Working)?.done)
    }
}
