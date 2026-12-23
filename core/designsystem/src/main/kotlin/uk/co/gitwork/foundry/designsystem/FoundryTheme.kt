package uk.co.gitwork.foundry.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import uk.co.gitwork.foundry.designsystem.tokens.FoundryColors
import uk.co.gitwork.foundry.designsystem.tokens.FoundryDarkColors
import uk.co.gitwork.foundry.designsystem.tokens.FoundryLightColors
import uk.co.gitwork.foundry.designsystem.tokens.FoundryType
import android.provider.Settings
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

val LocalFoundryColors = staticCompositionLocalOf { FoundryLightColors }

/** Accessibility and comfort preferences that every component must respect (spec §22, §26). */
data class FoundryPreferences(
    val reducedMotion: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val soundEnabled: Boolean = true,
)

val LocalFoundryPreferences = staticCompositionLocalOf { FoundryPreferences() }

object FoundryTheme {
    val colors: FoundryColors
        @Composable @ReadOnlyComposable get() = LocalFoundryColors.current
    val preferences: FoundryPreferences
        @Composable @ReadOnlyComposable get() = LocalFoundryPreferences.current
}

/**
 * Foundry tokens are the source of truth. Material 3 is used only as an implementation
 * substrate for platform behaviour (ripples, text selection, accessibility), so its
 * colour scheme and typography are mapped from Foundry tokens, never the reverse.
 * Dynamic (wallpaper) colour is deliberately not used: it would replace the brand.
 */
@Composable
fun FoundryTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    preferences: FoundryPreferences = rememberPreferences(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) FoundryDarkColors else FoundryLightColors
    CompositionLocalProvider(
        LocalFoundryColors provides colors,
        LocalFoundryPreferences provides preferences,
    ) {
        MaterialTheme(colorScheme = colors.toMaterial(), typography = foundryTypography, content = content)
    }
}

/** Android's own "Remove animations" switch sets the animator scale to nought. */
@Composable
private fun rememberPreferences(): FoundryPreferences {
    val resolver = LocalContext.current.contentResolver
    return remember { FoundryPreferences(reducedMotion = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) }
}

private fun FoundryColors.toMaterial(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = brand, onPrimary = onBrand, primaryContainer = brandSoft, onPrimaryContainer = brandDeep,
        secondary = text3, onSecondary = surface0,
        background = canvas, onBackground = text1,
        surface = canvas, onSurface = text1, surfaceVariant = surface1, onSurfaceVariant = text3,
        surfaceContainerLowest = surface0, surfaceContainerLow = surface0, surfaceContainer = surface1,
        surfaceContainerHigh = surface2, surfaceContainerHighest = surface2,
        outline = border1, outlineVariant = border2,
        error = danger, onError = onBrand, errorContainer = dangerSoft, onErrorContainer = dangerText,
    )
}

private val foundryTypography = Typography(
    displayLarge = FoundryType.statLarge,
    displayMedium = FoundryType.statDisplay,
    headlineMedium = FoundryType.pageTitle,
    titleLarge = FoundryType.heading3,
    titleMedium = FoundryType.heading4,
    titleSmall = FoundryType.heading5,
    bodyLarge = FoundryType.bodyMd,
    bodyMedium = FoundryType.bodySm,
    bodySmall = FoundryType.caption,
    labelLarge = FoundryType.buttonMd,
    labelMedium = FoundryType.dataLabel,
    labelSmall = FoundryType.microUppercase,
)
