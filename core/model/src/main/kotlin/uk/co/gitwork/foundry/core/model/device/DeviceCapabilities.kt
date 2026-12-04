package uk.co.gitwork.foundry.core.model.device

/**
 * Capability-based hardware abstraction (spec §02, ADR-0004).
 *
 * Features ask "does this device have X?", never "is this a Pixel?". A device advertises
 * a [DeviceProfile]; the same profile shape is used by Android, future AOSP builds,
 * Linux devices and microcontroller companions (which serialise it over the companion
 * protocol rather than running this code).
 */
enum class Capability {
    MICROPHONE,
    SPEAKER,
    TOUCHSCREEN,
    PHYSICAL_BUTTONS,
    ROTARY_INPUT,
    HAPTICS,
    BIOMETRICS,
    CAMERA,
    GPS,
    CELLULAR,
    BLUETOOTH,
    WIFI,
    LOCAL_INFERENCE,
    EXPANDABLE_STORAGE,
    HARDWARE_KEYSTORE,
    FOREGROUND_MICROPHONE_SERVICE,
}

enum class DisplayShape { RECTANGULAR, ROUND, NONE }

/** Working product classes from the spec. Not commitments; used for layout and feature defaults. */
enum class DeviceClass { MOBILE, POCKET, MINI, WEAR, DESK, TABLET, UNKNOWN }

data class DisplayInfo(
    val shape: DisplayShape,
    val widthPx: Int,
    val heightPx: Int,
    val densityDpi: Int,
    val maxRefreshRateHz: Float,
)

data class DeviceProfile(
    val deviceClass: DeviceClass,
    val platform: String,
    val platformVersion: String,
    val manufacturer: String,
    val model: String,
    val abis: List<String>,
    val totalRamBytes: Long,
    val display: DisplayInfo?,
    val capabilities: Set<Capability>,
) {
    fun has(capability: Capability): Boolean = capability in capabilities

    /** Features with a hard dependency report why they are unavailable instead of hiding silently. */
    fun missing(required: Set<Capability>): Set<Capability> = required - capabilities
}

/** Capabilities a feature needs. Kept next to the domain, not the UI. */
object FeatureRequirements {
    val AUDIO_CAPTURE = setOf(Capability.MICROPHONE)
    val BACKGROUND_AUDIO_CAPTURE = setOf(Capability.MICROPHONE, Capability.FOREGROUND_MICROPHONE_SERVICE)
    val LOCAL_TRANSCRIPTION = setOf(Capability.MICROPHONE, Capability.LOCAL_INFERENCE)
}
