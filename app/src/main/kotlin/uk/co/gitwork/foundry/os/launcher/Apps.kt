package uk.co.gitwork.foundry.os.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore
import androidx.core.graphics.drawable.toBitmap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** One icon in the app list. [key] is stable across restarts, so it is what gets pinned. */
data class AppEntry(val label: String, val component: ComponentName, val user: UserHandle, val key: String, val work: Boolean)

/** The phone's installed apps, kept up to date as they come and go, plus the ones pinned to Home. */
class Apps(private val context: Context, private val scope: CoroutineScope) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val icons = ConcurrentHashMap<String, Bitmap>()
    private val _all = MutableStateFlow<List<AppEntry>>(emptyList())
    val all: StateFlow<List<AppEntry>> = _all
    private val _pins = MutableStateFlow(prefs.getString(PINS, null)?.split('\n')?.filter { it.isNotEmpty() })
    /** Pinned keys in order; null until the person changes them, when [pinned] offers the usual four. */
    val pins: StateFlow<List<String>?> = _pins
    private var started = false

    /** Called when a screen first needs apps, so a phone that only records never lists them. */
    @Synchronized fun start() {
        if (started) return
        started = true
        launcher.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String, user: UserHandle) = reload(packageName)
            override fun onPackageAdded(packageName: String, user: UserHandle) = reload(packageName)
            override fun onPackageChanged(packageName: String, user: UserHandle) = reload(packageName)
            override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload(null)
            override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload(null)
        }, Handler(Looper.getMainLooper()))
        reload(null)
    }

    private fun reload(changed: String?) {
        if (changed == null) icons.clear() else icons.keys.removeAll { it.startsWith("$changed/") }
        scope.launch(Dispatchers.IO) { _all.value = load() }
    }

    private fun load(): List<AppEntry> = users.userProfiles.flatMap { user ->
        val serial = users.getSerialNumberForUser(user)
        runCatching { launcher.getActivityList(null, user) }.getOrDefault(emptyList())
            .filter { it.componentName.packageName != context.packageName }
            .map { AppEntry(it.label.toString(), it.componentName, user, "${it.componentName.flattenToString()}#$serial", user != Process.myUserHandle()) }
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })

    fun icon(app: AppEntry): Bitmap? = icons[app.key] ?: runCatching {
        launcher.getActivityList(app.component.packageName, app.user).first { it.componentName == app.component }
            .getBadgedIcon(0).toBitmap(ICON_PX, ICON_PX)
    }.getOrNull()?.also { icons[app.key] = it }

    fun open(app: AppEntry): Boolean = runCatching { launcher.startMainActivity(app.component, app.user, null, null) }.isSuccess
    fun info(app: AppEntry) { runCatching { launcher.startAppDetailsActivity(app.component, app.user, null, null) } }

    /** The app someone means by [name], if exactly one is a good match. */
    fun named(name: String): AppEntry? = AppSearch.best(_all.value, name) { it.label }

    fun pinned(all: List<AppEntry>, pins: List<String>?): List<AppEntry> {
        val byKey = all.associateBy { it.key }
        return (pins ?: usual(all)).mapNotNull(byKey::get)
    }

    fun togglePin(app: AppEntry) {
        val now = pinned(_all.value, _pins.value).map { it.key }
        val next = if (app.key in now) now - app.key else (now + app.key).takeLast(MAX_PINS)
        _pins.value = next
        prefs.edit().putString(PINS, next.joinToString("\n")).apply()
    }

    /** Phone, messages, browser and camera: whatever this phone uses for each. */
    private fun usual(all: List<AppEntry>): List<String> = listOf(
        Intent(Intent.ACTION_DIAL), Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
    ).mapNotNull { i ->
        val pkg = i.resolveActivity(context.packageManager)?.packageName
        all.firstOrNull { it.component.packageName == pkg && !it.work }?.key
    }.distinct()

    companion object {
        const val MAX_PINS = 5
        private const val PINS = "pins"
        private const val ICON_PX = 144
    }
}

/** Finding an app by a few letters, or by what someone said. Pure, unit-tested. */
object AppSearch {
    /** Best matches first; null score means no match. */
    private fun score(label: String, query: String): Int? {
        val l = label.lowercase(); val q = query.lowercase().trim()
        val words = l.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        return when {
            q.isEmpty() -> 0
            l == q -> 0
            l.startsWith(q) -> 1
            words.any { it.startsWith(q) } -> 2
            q in l -> 3
            q.length >= 2 && words.joinToString("") { it.take(1) }.startsWith(q) -> 4 // "gm" finds Google Maps
            squash(l).startsWith(squash(q)) -> 5 // "whats app" finds WhatsApp
            else -> null
        }
    }

    private fun squash(s: String) = s.filter { it.isLetterOrDigit() }

    fun <T> filter(items: List<T>, query: String, label: (T) -> String): List<T> =
        items.mapNotNull { i -> score(label(i), query)?.let { it to i } }.sortedBy { it.first }.map { it.second }

    /** For voice: opening the wrong app is worse than opening none, so a tie or a loose match is no match. */
    fun <T> best(items: List<T>, query: String, label: (T) -> String): T? {
        val scored = items.mapNotNull { i -> score(label(i), query)?.takeIf { query.isNotBlank() && it != 3 && it != 4 }?.let { it to i } }
        val top = scored.minOfOrNull { it.first } ?: return null
        return scored.filter { it.first == top }.singleOrNull()?.second
    }
}
