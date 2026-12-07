package uk.co.gitwork.foundry.designsystem.tokens

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import uk.co.gitwork.foundry.designsystem.R

/**
 * Foundry's three type lanes (DESIGN.md "Typography"): Inter for UI, DM Serif Display for
 * stats and titles, JetBrains Mono for widget headers, timestamps and data labels.
 *
 * Fonts are bundled (SIL OFL, see design/tokens/FONTS-OFL.txt) instead of using the Google
 * Play Services downloadable-font provider, which will not exist on a de-Googled Foundry
 * system image (ADR-0002).
 */
object FoundryFonts {
    private fun inter(weight: Int) = Font(
        R.font.inter_variable,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )
    private fun mono(weight: Int) = Font(
        R.font.jetbrains_mono_variable,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )

    val sans = FontFamily(inter(400), inter(500), inter(600), inter(700))
    val display = FontFamily(Font(R.font.dm_serif_display, FontWeight.Normal))
    val mono = FontFamily(mono(400), mono(500), mono(600))
}
