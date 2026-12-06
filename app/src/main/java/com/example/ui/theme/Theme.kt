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

private val DenChatDarkColorScheme = darkColorScheme(
    primary = AmberGold,
    onPrimary = Color(0xFF1D1105),
    primaryContainer = Color(0xFF3E2914),
    onPrimaryContainer = Color(0xFFFFDFC2),
    secondary = MintTeal,
    onSecondary = Color(0xFF041F1C),
    secondaryContainer = Color(0xFF123736),
    onSecondaryContainer = SoftMintGlow,
    tertiary = WarmTerracotta,
    onTertiary = Color(0xFF280B04),
    tertiaryContainer = Color(0xFF472017),
    onTertiaryContainer = Color(0xFFFFDAD1),
    background = MidnightObsidian,
    onBackground = TextOnDark,
    surface = DeepPineSurface,
    onSurface = TextOnDark,
    surfaceVariant = ElevatedSlateCard,
    onSurfaceVariant = TextMutedOnDark,
    outline = SlateBorder,
    outlineVariant = Color(0xFF1D3539),
    error = ErrorCoral,
    onError = Color(0xFF2D0606),
)

private val DenChatLightColorScheme = lightColorScheme(
    primary = DeepEmeraldTeal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD0EDE9),
    onPrimaryContainer = Color(0xFF05272B),
    secondary = DeepCoralAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE0D8),
    onSecondaryContainer = Color(0xFF3B1007),
    tertiary = AmberGold,
    onTertiary = Color(0xFF241404),
    tertiaryContainer = Color(0xFFFFEAD4),
    onTertiaryContainer = Color(0xFF382008),
    background = AlabasterSand,
    onBackground = TextOnLight,
    surface = CrispIvory,
    onSurface = TextOnLight,
    surfaceVariant = WarmSandCard,
    onSurfaceVariant = TextMutedOnLight,
    outline = Color(0xFFD2C7B8),
    outlineVariant = Color(0xFFE7DFD3),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
)

val DenChatShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun DenChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DenChatDarkColorScheme else DenChatLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = DenChatTypography,
        shapes = DenChatShapes,
        content = content,
    )
}
