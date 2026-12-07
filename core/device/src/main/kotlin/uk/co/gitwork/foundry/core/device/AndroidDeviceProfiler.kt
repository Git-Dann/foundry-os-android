package uk.co.gitwork.foundry.core.device

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import uk.co.gitwork.foundry.core.model.device.Capability
import uk.co.gitwork.foundry.core.model.device.DeviceClass
import uk.co.gitwork.foundry.core.model.device.DeviceProfile
import uk.co.gitwork.foundry.core.model.device.DisplayInfo
import uk.co.gitwork.foundry.core.model.device.DisplayShape

/**
 * Builds a [DeviceProfile] from what the platform actually reports. Nothing is assumed
 * from the model name: a Pixel 8 Pro and an unknown handheld go through the same code.
 *
 * LOCAL_INFERENCE is deliberately NOT reported from hardware alone. It is added by the
 * local-model subsystem only after a model has been downloaded and benchmarked on this
 * device (spec §12: "do not assume TPU access").
 */
class AndroidDeviceProfiler(private val context: Context) {

    fun profile(): DeviceProfile {
        val pm = context.packageManager
        val caps = buildSet {
            fun feature(f: String, c: Capability) { if (pm.hasSystemFeature(f)) add(c) }
            feature(PackageManager.FEATURE_MICROPHONE, Capability.MICROPHONE)
            feature(PackageManager.FEATURE_AUDIO_OUTPUT, Capability.SPEAKER)
            feature(PackageManager.FEATURE_TOUCHSCREEN, Capability.TOUCHSCREEN)
            feature(PackageManager.FEATURE_CAMERA_ANY, Capability.CAMERA)
            feature(PackageManager.FEATURE_LOCATION_GPS, Capability.GPS)
            feature(PackageManager.FEATURE_TELEPHONY, Capability.CELLULAR)
            feature(PackageManager.FEATURE_BLUETOOTH, Capability.BLUETOOTH)
            feature(PackageManager.FEATURE_WIFI, Capability.WIFI)
            if (Build.VERSION.SDK_INT >= 31) feature(PackageManager.FEATURE_HARDWARE_KEYSTORE, Capability.HARDWARE_KEYSTORE)
            if (context.getSystemService(android.os.Vibrator::class.java)?.hasVibrator() == true) add(Capability.HAPTICS)
            // Hardware features only: BiometricManager.canAuthenticate needs USE_BIOMETRIC and threw
            // a SecurityException on a real Pixel, crashing Settings.
            if (pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) || pm.hasSystemFeature(PackageManager.FEATURE_FACE) ||
                pm.hasSystemFeature(PackageManager.FEATURE_IRIS)
            ) add(Capability.BIOMETRICS)
            if (contains(Capability.MICROPHONE)) add(Capability.FOREGROUND_MICROPHONE_SERVICE) // API 29+ (our minSdk)
            if (context.getExternalFilesDirs(null).size > 1) add(Capability.EXPANDABLE_STORAGE)
        }
        val mem = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val config = context.resources.configuration
        val metrics = context.resources.displayMetrics
        val displayInfo = display?.let {
            DisplayInfo(
                shape = if (config.isScreenRound) DisplayShape.ROUND else DisplayShape.RECTANGULAR,
                widthPx = metrics.widthPixels,
                heightPx = metrics.heightPixels,
                densityDpi = metrics.densityDpi,
                maxRefreshRateHz = it.supportedModes.maxOfOrNull { m -> m.refreshRate } ?: it.refreshRate,
            )
        }
        return DeviceProfile(
            deviceClass = classify(config, pm),
            platform = "android",
            platformVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            abis = Build.SUPPORTED_ABIS.toList(),
            totalRamBytes = mem.totalMem,
            display = displayInfo,
            capabilities = caps,
        )
    }

    private fun classify(config: Configuration, pm: PackageManager): DeviceClass = when {
        pm.hasSystemFeature(PackageManager.FEATURE_WATCH) -> DeviceClass.WEAR
        config.smallestScreenWidthDp >= 600 -> DeviceClass.TABLET
        config.smallestScreenWidthDp in 1 until 320 -> DeviceClass.MINI
        else -> DeviceClass.MOBILE
    }
}
