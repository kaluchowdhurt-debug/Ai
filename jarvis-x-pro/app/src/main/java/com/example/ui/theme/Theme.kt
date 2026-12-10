package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ElectronDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ElectricInk,
    primaryContainer = ElectricCyanContainer,
    onPrimaryContainer = ElectricCyan,
    secondary = SoftCobalt,
    onSecondary = ElectricInk,
    secondaryContainer = SoftCobaltContainer,
    onSecondaryContainer = SoftCobalt,
    tertiary = AgentEmerald,
    onTertiary = ElectricInk,
    tertiaryContainer = AgentEmeraldContainer,
    onTertiaryContainer = AgentEmerald,
    error = StudioCoral,
    onError = ElectricInk,
    errorContainer = StudioCoralContainer,
    onErrorContainer = StudioCoral,
    background = StudioObsidian,
    onBackground = InkPrimary,
    surface = StudioPanelSlate,
    onSurface = InkPrimary,
    surfaceVariant = StudioCardSlate,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = CodeSurface,
    surfaceContainerLow = StudioPanelSlate,
    surfaceContainer = StudioCardSlate,
    surfaceContainerHigh = StudioElevatedSlate,
    surfaceContainerHighest = StudioHighestSlate,
    outline = StudioSubtleBorder,
    outlineVariant = StudioHairline
)

private val ElectronShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ElectronTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ElectronDarkColorScheme,
        typography = Typography,
        shapes = ElectronShapes,
        content = content
    )
}
