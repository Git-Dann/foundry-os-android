package uk.co.gitwork.foundry.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.co.gitwork.foundry.designsystem.FoundryIcons
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundrySpacing
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType

/** Stays put at the top of every screen that opens over another, with the way back always in the same place. */
@Composable
fun FoundryTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    val c = FoundryTheme.colors
    Column(Modifier.background(c.surface0)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = FoundrySpacing.xxs), verticalAlignment = Alignment.CenterVertically) {
            IconAction(FoundryIcons.Back, "Back", onBack, tint = c.text1)
            Text(title, style = FoundryType.heading5, color = c.text1, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = FoundrySpacing.xxs))
            actions()
        }
        HorizontalDivider(color = c.border2)
    }
}

/** A tappable icon, 48dp across. [label] is what it does, for anyone who can't see it. */
@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = FoundryTheme.colors.text3, enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.size(48.dp).pressScale(source, 0.88f).clip(CircleShape)
            .clickable(source, androidx.compose.foundation.LocalIndication.current, enabled, onClickLabel = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(22.dp), if (enabled) tint else FoundryTheme.colors.text4) }
}
