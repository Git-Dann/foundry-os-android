package uk.co.gitwork.foundry.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.gitwork.foundry.os.assistant.Conversation
import uk.co.gitwork.foundry.os.launcher.AppSearch
import uk.co.gitwork.foundry.os.ui.likePattern

class LauncherTest {
    private val apps = listOf("Calculator", "Camera", "Clock", "Google Maps", "Messages", "Signal", "WhatsApp")
    private fun find(q: String) = AppSearch.filter(apps, q) { it }
    private fun named(q: String) = AppSearch.best(apps, q) { it }

    @Test fun `typing finds apps, closest first`() {
        assertEquals(listOf("Calculator", "Camera"), find("ca"))
        assertEquals("a word inside the name counts", listOf("Google Maps"), find("maps"))
        assertEquals("initials", listOf("Google Maps"), find("gm"))
        assertEquals(apps, find(""))
        assertEquals(emptyList<String>(), find("zoom"))
    }

    @Test fun `voice only opens an app when it is sure`() {
        assertEquals("Camera", named("camera"))
        assertEquals("WhatsApp", named("whats app"))
        assertEquals("Google Maps", named("maps"))
        assertNull("two apps start with it", named("ca"))
        assertNull("only loosely like it", named("gna"))
        assertNull(named("acme proposal")); assertNull(named(""))
    }

    @Test fun `search text can't act as a wildcard`() = assertEquals("%50\\%\\_off\\\\%", likePattern(" 50%_off\\ "))

    @Test fun `durations are said in words`() {
        assertEquals("1 hour 30 minutes", Conversation.spoken(5_400))
        assertEquals("1 minute 1 second", Conversation.spoken(61))
    }
}
