package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ColorTokensElevated = androidx.compose.ui.graphics.Color(0xFF2B3548)

private val LoopCastDarkColorScheme = darkColorScheme(
    primary = BroadcastCrimson,
    onPrimary = TextPrimary,
    primaryContainer = BroadcastCrimsonContainer,
    onPrimaryContainer = TextPrimary,
    secondary = ElectricCyan,
    onSecondary = StudioBackground,
    secondaryContainer = ElectricCyanContainer,
    onSecondaryContainer = ElectricCyan,
    tertiary = CustomRtmpAccent,
    onTertiary = TextPrimary,
    tertiaryContainer = CustomRtmpSoft,
    onTertiaryContainer = TextPrimary,
    background = StudioBackground,
    onBackground = TextPrimary,
    surface = StudioSurface,
    onSurface = TextPrimary,
    surfaceVariant = StudioSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = StudioBackground,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceVariant,
    surfaceContainerHigh = StudioSurfaceElevated,
    surfaceContainerHighest = ColorTokensElevated,
    outline = StudioOutline,
    outlineVariant = StudioOutlineVariant,
    error = StatusErrorRose,
    onError = StudioBackground,
    errorContainer = StatusErrorContainer,
    onErrorContainer = StatusErrorRose
)

val LoopCastShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun LoopCastTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = LoopCastDarkColorScheme,
        typography = LoopCastTypography,
        shapes = LoopCastShapes,
        content = content
    )
}
