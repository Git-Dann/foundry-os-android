package uk.co.gitwork.foundry.designsystem.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import uk.co.gitwork.foundry.designsystem.FoundryTheme
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType

@Composable
fun PageTitle(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    val c = FoundryTheme.colors
    Column(modifier) {
        Text(title, style = FoundryType.pageTitle, color = c.text1, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = FoundryType.bodySm, color = c.text3)
    }
}

/** `widget-stat`: serif figure, mono unit. */
@Composable
fun StatDisplay(value: String, unit: String, modifier: Modifier = Modifier) {
    val c = FoundryTheme.colors
    Column(modifier) {
        Text(value, style = FoundryType.statDisplay, color = c.text1)
        Text(unit.uppercase(), style = FoundryType.dataLabel, color = c.text4)
    }
}
