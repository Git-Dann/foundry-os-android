package uk.co.gitwork.foundry.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.gitwork.foundry.designsystem.components.widgetLabel
import uk.co.gitwork.foundry.designsystem.tokens.FoundryColors
import uk.co.gitwork.foundry.designsystem.tokens.FoundryDarkColors
import uk.co.gitwork.foundry.designsystem.tokens.FoundryLightColors
import org.junit.Assert.assertEquals

/**
 * WCAG 2.2 contrast for the text/background pairs the components actually paint, measured
 * from the generated tokens. A token edit that breaks AA fails the build.
 */
class ContrastTest {
    private fun ratio(fg: Color, bg: Color): Double {
        val f = fg.compositeOver(bg).luminance() + 0.05
        val b = bg.luminance() + 0.05
        return maxOf(f, b) / minOf(f, b)
    }

    private fun pairs(c: FoundryColors) = listOf(
        "text1/canvas" to (c.text1 to c.canvas),
        "text2/surface0" to (c.text2 to c.surface0),
        "text3/canvas" to (c.text3 to c.canvas),
        "text4/canvas (captions, widget headers)" to (c.text4 to c.canvas),
        "text4/surface0" to (c.text4 to c.surface0),
        "onBrand/brand (primary button)" to (c.onBrand to c.brand),
        "dangerText/surface0 (danger button)" to (c.dangerText to c.surface0),
        "dangerText/dangerSoft (danger badge)" to (c.dangerText to c.dangerSoft.compositeOver(c.surface0)),
        "brand/canvas (links)" to (c.brand to c.canvas),
    )

    @Test fun `light scheme text meets AA`() = assertAll(FoundryLightColors)
    @Test fun `dark scheme text meets AA`() = assertAll(FoundryDarkColors)

    private fun assertAll(c: FoundryColors) {
        val failures = pairs(c).map { (name, p) -> name to ratio(p.first, p.second) }.filter { it.second < 4.5 }
        assertTrue("Below 4.5:1 in ${if (c.isDark) "dark" else "light"}: $failures", failures.isEmpty())
    }

    @Test fun `widget label matches the brand signature`() {
        assertEquals("01 // RECENT RECORDINGS", widgetLabel(1, "Recent recordings"))
        assertEquals("12 // INBOX", widgetLabel(12, "Inbox"))
    }
}
