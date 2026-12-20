package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class RecorderSemanticColors(
    val cardBackground: Color,
    val cardBorder: Color,
    val recordAccent: Color,
    val onRecordAccent: Color,
    val recordContainer: Color,
    val onRecordContainer: Color,
    val pauseAccent: Color,
    val pauseContainer: Color,
    val onPauseContainer: Color,
)

private val LightSemanticColors = RecorderSemanticColors(
    cardBackground = IvoryCard,
    cardBorder = SoftStoneBorder,
    recordAccent = CoralRecord,
    onRecordAccent = OnCoralRecord,
    recordContainer = CoralContainer,
    onRecordContainer = OnCoralContainer,
    pauseAccent = AmberPause,
    pauseContainer = AmberPauseContainer,
    onPauseContainer = OnAmberPauseContainer,
)

private val DarkSemanticColors = RecorderSemanticColors(
    cardBackground = CharcoalCard,
    cardBorder = CharcoalBorder,
    recordAccent = CoralDarkRecord,
    onRecordAccent = OnCoralDarkRecord,
    recordContainer = CoralDarkContainer,
    onRecordContainer = OnCoralDarkContainer,
    pauseAccent = AmberDarkPause,
    pauseContainer = AmberDarkPauseContainer,
    onPauseContainer = OnAmberDarkPauseContainer,
)

val LocalRecorderColors = staticCompositionLocalOf { LightSemanticColors }

private val LightColorScheme = lightColorScheme(
    primary = SagePrimary,
    onPrimary = OnSagePrimary,
    primaryContainer = SageContainer,
    onPrimaryContainer = OnSageContainer,
    secondary = LavenderSecondary,
    onSecondary = OnLavenderSecondary,
    secondaryContainer = LavenderContainer,
    onSecondaryContainer = OnLavenderContainer,
    tertiary = CoralRecord,
    onTertiary = OnCoralRecord,
    tertiaryContainer = CoralContainer,
    onTertiaryContainer = OnCoralContainer,
    background = CreamBackground,
    onBackground = EspressoInk,
    surface = CreamSurface,
    onSurface = EspressoInk,
    surfaceVariant = CreamSurface,
    onSurfaceVariant = MutedInk,
    outline = SoftStoneBorder,
    outlineVariant = SoftStoneBorder,
)

private val DarkColorScheme = darkColorScheme(
    primary = SageDarkPrimary,
    onPrimary = OnSageDarkPrimary,
    primaryContainer = SageDarkContainer,
    onPrimaryContainer = OnSageDarkContainer,
    secondary = LavenderDarkSecondary,
    onSecondary = OnLavenderDarkSecondary,
    secondaryContainer = LavenderDarkContainer,
    onSecondaryContainer = OnLavenderDarkContainer,
    tertiary = CoralDarkRecord,
    onTertiary = OnCoralDarkRecord,
    tertiaryContainer = CoralDarkContainer,
    onTertiaryContainer = OnCoralDarkContainer,
    background = CharcoalBackground,
    onBackground = MistInk,
    surface = CharcoalSurface,
    onSurface = MistInk,
    surfaceVariant = CharcoalCard,
    onSurfaceVariant = MutedMistInk,
    outline = CharcoalBorder,
    outlineVariant = CharcoalBorder,
)

val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ScreenRecorderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors

    CompositionLocalProvider(LocalRecorderColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
