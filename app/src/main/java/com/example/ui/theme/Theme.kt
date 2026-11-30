package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = IndigoPrimaryDark,
    onPrimary = OnIndigoPrimaryDark,
    primaryContainer = IndigoContainerDark,
    onPrimaryContainer = OnIndigoContainerDark,
    secondary = CoralSecondaryDark,
    onSecondary = OnCoralSecondaryDark,
    secondaryContainer = CoralContainerDark,
    onSecondaryContainer = OnCoralContainerDark,
    tertiary = AmberTertiaryDark,
    onTertiary = Color(0xFF332100),
    background = ObsidianBackground,
    onBackground = OffWhiteInk,
    surface = SlateSurfaceDark,
    onSurface = OffWhiteInk,
    surfaceVariant = SlateVariantDark,
    onSurfaceVariant = MutedGreyDark,
    surfaceContainerLow = Color(0xFF141720),
    surfaceContainer = SlateSurfaceDark,
    surfaceContainerHigh = Color(0xFF1F2330),
    outline = SubtleOutlineDark,
    outlineVariant = Color(0xFF252A38),
    error = ErrorCrimsonDark,
    onError = Color(0xFF470000)
)

private val LightColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = Color.White,
    primaryContainer = CobaltContainerLight,
    onPrimaryContainer = OnCobaltContainerLight,
    secondary = CoralSecondary,
    onSecondary = Color.White,
    secondaryContainer = CoralContainerLight,
    onSecondaryContainer = OnCoralContainerLight,
    tertiary = AmberTertiary,
    onTertiary = Color.White,
    tertiaryContainer = AmberContainerLight,
    onTertiaryContainer = OnAmberContainerLight,
    background = WarmIvoryBackground,
    onBackground = CharcoalInk,
    surface = PureWhiteSurface,
    onSurface = CharcoalInk,
    surfaceVariant = WarmSandVariant,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLow = Color(0xFFF6F3EE),
    surfaceContainer = PureWhiteSurface,
    surfaceContainerHigh = WarmSandVariant,
    outline = SubtleOutlineLight,
    outlineVariant = Color(0xFFEBE6DE),
    error = ErrorCrimson,
    onError = Color.White
)

val PapoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PapoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = PapoShapes,
        content = content
    )
}
