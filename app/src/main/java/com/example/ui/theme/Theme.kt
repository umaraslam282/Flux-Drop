package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.model.ThemeMode

private val HorizonDarkColorScheme = darkColorScheme(
    primary = HorizonAmber,
    onPrimary = OnHorizonAmber,
    primaryContainer = HorizonAmberContainer,
    onPrimaryContainer = OnHorizonAmberContainer,
    secondary = HorizonAzure,
    onSecondary = OnHorizonAzure,
    secondaryContainer = HorizonAzureContainer,
    onSecondaryContainer = OnHorizonAzureContainer,
    tertiary = HorizonMint,
    onTertiary = OnHorizonMint,
    tertiaryContainer = HorizonMintContainer,
    onTertiaryContainer = OnHorizonMintContainer,
    error = HorizonRose,
    onError = OnHorizonRose,
    errorContainer = HorizonRoseContainer,
    onErrorContainer = OnHorizonRoseContainer,
    background = HorizonDarkBackground,
    onBackground = HorizonDarkTextPrimary,
    surface = HorizonDarkSurface,
    onSurface = HorizonDarkTextPrimary,
    surfaceVariant = HorizonDarkSurfaceContainerHigh,
    onSurfaceVariant = HorizonDarkTextSecondary,
    surfaceContainerLowest = HorizonDarkBackground,
    surfaceContainerLow = HorizonDarkSurfaceContainerLow,
    surfaceContainer = HorizonDarkSurfaceContainer,
    surfaceContainerHigh = HorizonDarkSurfaceContainerHigh,
    surfaceContainerHighest = HorizonDarkSurfaceContainerHighest,
    outline = HorizonDarkOutline,
    outlineVariant = HorizonDarkOutlineVariant
)

private val HorizonLightColorScheme = lightColorScheme(
    primary = HorizonLightAmberPrimary,
    onPrimary = Color.White,
    primaryContainer = HorizonLightAmberContainer,
    onPrimaryContainer = OnHorizonLightAmberContainer,
    secondary = HorizonLightAzureSecondary,
    onSecondary = Color.White,
    secondaryContainer = HorizonLightAzureContainer,
    onSecondaryContainer = OnHorizonLightAzureContainer,
    tertiary = HorizonLightMintTertiary,
    onTertiary = Color.White,
    tertiaryContainer = HorizonLightMintContainer,
    onTertiaryContainer = OnHorizonLightMintContainer,
    error = HorizonLightRoseError,
    onError = Color.White,
    errorContainer = HorizonLightRoseContainer,
    onErrorContainer = OnHorizonLightRoseContainer,
    background = HorizonLightBackground,
    onBackground = HorizonLightTextPrimary,
    surface = HorizonLightSurface,
    onSurface = HorizonLightTextPrimary,
    surfaceVariant = HorizonLightSurfaceContainerHigh,
    onSurfaceVariant = HorizonLightTextSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = HorizonLightSurfaceContainerLow,
    surfaceContainer = HorizonLightSurfaceContainer,
    surfaceContainerHigh = HorizonLightSurfaceContainerHigh,
    surfaceContainerHighest = HorizonLightSurfaceContainerHighest,
    outline = HorizonLightOutline,
    outlineVariant = HorizonLightOutlineVariant
)

private val HorizonShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun HorizonTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        isDark -> HorizonDarkColorScheme
        else -> HorizonLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = HorizonTypography,
        shapes = HorizonShapes,
        content = content
    )
}

@Composable
fun FluxDropTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    HorizonTheme(
        themeMode = themeMode,
        dynamicColor = dynamicColor,
        content = content
    )
}
