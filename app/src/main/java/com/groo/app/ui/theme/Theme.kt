package com.groo.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.groo.app.data.settings.AppearanceMode

private val GrooLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightSurfaceElevated,
    onPrimaryContainer = LightOnSurface,
    secondary = LightOnSurfaceSecondary,
    onSecondary = LightOnPrimary,
    secondaryContainer = LightSurfaceSubtle,
    onSecondaryContainer = LightOnSurface,
    tertiary = LightOnSurfaceSecondary,
    onTertiary = LightOnPrimary,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceSubtle,
    onSurfaceVariant = LightOnSurfaceSecondary,
    surfaceContainerLowest = LightBackground,
    surfaceContainerLow = LightSurfaceSubtle,
    surfaceContainer = LightSurfaceSubtle,
    surfaceContainerHigh = LightSurfaceElevated,
    surfaceContainerHighest = LightSurfaceElevated,
    outline = LightOutline,
    outlineVariant = LightOutlineSubtle,
    error = LightDestructive,
    onError = LightOnDestructive,
)

private val GrooDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkSurfaceElevated,
    onPrimaryContainer = DarkOnSurface,
    secondary = DarkOnSurfaceSecondary,
    onSecondary = DarkOnPrimary,
    secondaryContainer = DarkSurfaceSubtle,
    onSecondaryContainer = DarkOnSurface,
    tertiary = DarkOnSurfaceSecondary,
    onTertiary = DarkOnPrimary,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceSubtle,
    onSurfaceVariant = DarkOnSurfaceSecondary,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurfaceSubtle,
    surfaceContainer = DarkSurfaceSubtle,
    surfaceContainerHigh = DarkSurfaceElevated,
    surfaceContainerHighest = DarkSurfaceElevated,
    outline = DarkOutline,
    outlineVariant = DarkOutlineSubtle,
    error = DarkDestructive,
    onError = DarkOnDestructive,
)

private val GrooShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun GrooTheme(
    appearanceMode: AppearanceMode = AppearanceMode.AUTOMATIC,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDarkTheme = when (appearanceMode) {
        AppearanceMode.AUTOMATIC -> systemDark
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }

    val colorScheme = if (useDarkTheme) GrooDarkColorScheme else GrooLightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !useDarkTheme
            insetsController.isAppearanceLightNavigationBars = !useDarkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = GrooTypography,
        shapes = GrooShapes,
        content = content,
    )
}
