package uk.co.gitwork.foundry.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundryAuthTest {
    @Test fun `S256 challenge matches the RFC 7636 appendix B vector`() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", FoundryAuth.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun `random values are url safe and unpadded`() {
        val v = FoundryAuth.randomUrlSafe(48)
        assertEquals(64, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }

    @Test fun `sync readiness explains what is missing`() {
        assertEquals("Sign in with Foundry, or set a dev endpoint, first.", SyncConfig("", "", false, false).notReadyReason)
        assertEquals("Add an access token, or sign in with Foundry.", SyncConfig("https://x", "", false, false).notReadyReason)
        assertNull(SyncConfig("https://x", "", false, hasToken = false, foundry = true).notReadyReason)
        assertTrue(SyncConfig("https://x", "", false, hasToken = false, foundry = true).isConfigured)
        assertFalse(SyncConfig("https://x", "", false, false).isConfigured)
    }
}
