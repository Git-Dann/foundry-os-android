package uk.co.gitwork.foundry.os

import android.content.Intent
import android.content.IntentFilter
import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** Device-owner receiver for the dedicated Foundry phone (set once over adb). Inert otherwise. */
class FoundryDeviceAdmin : DeviceAdminReceiver()

/**
 * Step 9: the spare Pixel as a dedicated Foundry phone. Two switches, both reversible from
 * Settings:
 *  - Launcher mode enables a HOME alias so Foundry can be chosen as the home app.
 *  - Kiosk pins Foundry with lock task. Only offered when Foundry is the device owner
 *    (docs/guides/dedicated-phone.md); leaving it needs the phone's own PIN, because Android
 *    asks for it when lock task ends.
 */
class DedicatedPhone(private val context: Context) {
    private val pm = context.packageManager
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    // The alias's class name is in the code namespace; its package is the installed (maybe ".dev") one.
    private val home = ComponentName(context.packageName, "uk.co.gitwork.foundry.os.HomeAlias")
    private val admin = ComponentName(context, FoundryDeviceAdmin::class.java)

    val launcherMode: Boolean
        get() = pm.getComponentEnabledSetting(home) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setLauncherMode(on: Boolean) {
        pm.setComponentEnabledSetting(
            home,
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP,
        )
    }

    val isDeviceOwner: Boolean get() = dpm?.isDeviceOwnerApp(context.packageName) == true

    /**
     * Pin the phone to Foundry and [apps] (the ones pinned to Home). Device owner only: they are
     * allow-listed for lock task first, so no prompt. Home always comes back to Foundry, and the
     * power menu, notifications and lock screen keep working.
     */
    fun startKiosk(activity: Activity, apps: List<String> = emptyList()): Boolean {
        if (!isDeviceOwner) return false
        setLauncherMode(true)
        dpm!!.setLockTaskPackages(admin, (apps + context.packageName).distinct().toTypedArray())
        dpm.setLockTaskFeatures(
            admin,
            DevicePolicyManager.LOCK_TASK_FEATURE_HOME or DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO or DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS or
                DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD,
        )
        dpm.addPersistentPreferredActivity(
            admin, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) }, home,
        )
        activity.startLockTask()
        return true
    }

    fun stopKiosk(activity: Activity) {
        runCatching { activity.stopLockTask() }
        if (isDeviceOwner) runCatching { dpm!!.clearPackagePersistentPreferredActivities(admin, context.packageName) }
    }
}
