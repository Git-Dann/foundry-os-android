package uk.co.gitwork.foundry.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundryRadius
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySize
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Mirrors `app-button-*` variants in globals.css. */
enum class ButtonVariant { PRIMARY, SECONDARY, TERTIARY, DANGER }

/**
 * Foundry button. 6dp radius, never a pill. The visual height follows the web sizes,
 * but the touch target never drops below 48dp (Android/WCAG 2.5.8) — an OS-level
 * extension recorded in docs/design/design-system.md.
 */
@Composable
fun FoundryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.SECONDARY,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val source = remember { MutableInteractionSource() }
    val c = FoundryTheme.colors
    val (container, content, border) = when (variant) {
        ButtonVariant.PRIMARY -> Triple(c.brand, c.onBrand, null)
        ButtonVariant.SECONDARY -> Triple(c.surface0, c.text1, BorderStroke(1.dp1(), c.border1))
        ButtonVariant.TERTIARY -> Triple(Color.Transparent, c.text3, null)
        ButtonVariant.DANGER -> Triple(c.surface0, c.dangerText, BorderStroke(1.dp1(), c.danger.copy(alpha = 0.4f)))
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = source,
        modifier = modifier
            .pressScale(source)
            .heightIn(min = FoundrySize.minTouchTarget)
            .defaultMinSize(minWidth = FoundrySize.minTouchTarget),
        shape = RoundedCornerShape(FoundryRadius.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = c.surface1,
            disabledContentColor = c.text4,
        ),
        border = border,
        contentPadding = PaddingValues(horizontal = FoundrySpacing.md, vertical = FoundrySpacing.xs),
        elevation = null,
    ) {
        // The words say it all, so the icon is silent.
        if (icon != null) Icon(icon, null, Modifier.padding(end = FoundrySpacing.xs).size(18.dp))
        Text(text, style = FoundryType.buttonMd)
    }
}
