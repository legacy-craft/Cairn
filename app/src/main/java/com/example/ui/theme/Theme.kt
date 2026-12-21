package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val SentieroDarkColorScheme = darkColorScheme(
    primary = AlpineOrange,
    onPrimary = Color(0xFF1B0A02),
    primaryContainer = AlpineOrangeContainer,
    onPrimaryContainer = AlpineOrangeSoft,
    secondary = GlacierTeal,
    onSecondary = Color(0xFF021A15),
    secondaryContainer = GlacierTealContainer,
    onSecondaryContainer = GlacierTeal,
    tertiary = SummitGold,
    onTertiary = Color(0xFF1D1500),
    tertiaryContainer = SummitGoldContainer,
    onTertiaryContainer = SummitGold,
    background = SlatePineBg,
    onBackground = PaperWhite,
    surface = SlatePineSurface,
    onSurface = PaperWhite,
    surfaceVariant = SlatePineCard,
    onSurfaceVariant = SageMuted,
    surfaceContainerLowest = Color(0xFF0A0F0D),
    surfaceContainerLow = SlatePineSurface,
    surfaceContainer = SlatePineCard,
    surfaceContainerHigh = SlatePineElevated,
    surfaceContainerHighest = Color(0xFF283731),
    outline = SlatePineOutline,
    outlineVariant = SlatePineOutlineSubtle,
    error = SignalRed,
    onError = Color(0xFF210405),
    errorContainer = SignalRedContainer,
    onErrorContainer = Color(0xFFFFB4B6)
)

private val SentieroLightColorScheme = lightColorScheme(
    primary = LightOrange,
    onPrimary = Color.White,
    primaryContainer = LightOrangeContainer,
    onPrimaryContainer = Color(0xFF451402),
    secondary = LightTeal,
    onSecondary = Color.White,
    secondaryContainer = LightTealContainer,
    onSecondaryContainer = Color(0xFF023129),
    tertiary = Color(0xFFB37E00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFEFC2),
    onTertiaryContainer = Color(0xFF332100),
    background = LightBg,
    onBackground = DeepPineInk,
    surface = LightSurface,
    onSurface = DeepPineInk,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = DeepSageMuted,
    outline = LightOutline,
    outlineVariant = Color(0xFFD9E3DD),
    error = Color(0xFFC62828),
    onError = Color.White
)

private val SentieroShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SentieroTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) SentieroDarkColorScheme else SentieroLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = SentieroTypography,
        shapes = SentieroShapes,
        content = content
    )
}
