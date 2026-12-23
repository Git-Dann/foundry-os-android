package uk.co.gitwork.foundry.os.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.gitwork.foundry.designsystem.FoundryTheme

/** Apart from ScreensTest because Robolectric never settles there with a text field in any dialog, however plain. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RenameDialogTest {
    @get:Rule val ui = createComposeRule()

    @Test fun `says what went wrong and stays open, then saves`() {
        var closed = 0
        val tried = mutableListOf<String>()
        ui.setContent { FoundryTheme { RenameDialog("Voice note", { closed++ }) { tried += it; if (tried.size == 1) "You need to be online." else null } } }
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Name").performTextReplacement("Kick-off")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("You need to be online.").assertIsDisplayed()
        assertEquals(0, closed)
        ui.onNodeWithText("Save").performClick()
        ui.waitForIdle()
        assertEquals(1, closed)
        assertEquals(listOf("Kick-off", "Kick-off"), tried)
    }
}
