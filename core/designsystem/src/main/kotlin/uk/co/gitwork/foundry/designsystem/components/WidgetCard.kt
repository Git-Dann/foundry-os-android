package uk.co.gitwork.foundry.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundryRadius
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySize
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember

/**
 * The Foundry widget card: `widget-card` + `widget-header` from DESIGN.md.
 * Hairline border, 10dp radius, no shadow, and the numbered mono header
 * `01 // WIDGET NAME`, which is the brand signature.
 */
@Composable
fun WidgetCard(
    number: Int,
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(FoundrySpacing.md),
    content: @Composable () -> Unit,
) {
    val c = FoundryTheme.colors
    val shape = RoundedCornerShape(FoundryRadius.lg)
    val source = remember { MutableInteractionSource() }
    Column(
        modifier
            .pressScale(source, 0.985f)
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface0)
            .border(1.dp1(), c.border2, shape)
            .then(if (onClick != null) Modifier.clickable(source, LocalIndication.current, onClick = onClick) else Modifier),
    ) {
        WidgetHeader(number, title, trailing)
        HorizontalDivider(thickness = 1.dp1(), color = c.border2)
        Box(Modifier.padding(contentPadding)) { content() }
    }
}

@Composable
fun WidgetHeader(number: Int, title: String, trailing: (@Composable () -> Unit)? = null) {
    val c = FoundryTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = FoundrySize.widgetHeader).padding(horizontal = FoundrySpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = widgetLabel(number, title),
            style = FoundryType.widgetHeader,
            color = c.text4,
            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
        )
        trailing?.invoke()
    }
}

/** `01 // WIDGET NAME`. Exposed for tests and for non-Compose renderers. Nought means no number. */
fun widgetLabel(number: Int, title: String): String =
    if (number <= 0) title.uppercase() else "${number.toString().padStart(2, '0')} // ${title.uppercase()}"

internal fun Int.dp1() = androidx.compose.ui.unit.Dp(this.toFloat())
