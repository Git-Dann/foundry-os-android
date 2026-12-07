package uk.co.gitwork.foundry.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.co.gitwork.foundry.core.model.device.*

class DeviceProfileTest {
    @Test fun `screenless voice device reports what it lacks for local transcription`() {
        val pocket = DeviceProfile(DeviceClass.POCKET, "linux", "6.6", "Gitwork", "Pocket proto",
            listOf("arm64-v8a"), 512L shl 20, null, setOf(Capability.MICROPHONE, Capability.PHYSICAL_BUTTONS))
        assertEquals(setOf(Capability.LOCAL_INFERENCE), pocket.missing(FeatureRequirements.LOCAL_TRANSCRIPTION))
        assertEquals(emptySet<Capability>(), pocket.missing(FeatureRequirements.AUDIO_CAPTURE))
    }
}
