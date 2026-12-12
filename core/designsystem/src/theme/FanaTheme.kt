package com.masfana.fanacumik.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/** M3 shapes defaults: the app currently renders default shapes. */
val FanaShapes = Shapes()

private val LocalFanaColors = staticCompositionLocalOf { LightFanaColors }
private val LocalFanaTypography = staticCompositionLocalOf { FanaTypography }
private val LocalFanaSpacing = staticCompositionLocalOf { FanaSpacing }
private val LocalFanaRadii = staticCompositionLocalOf { FanaRadii }
private val LocalFanaShapes = staticCompositionLocalOf { FanaShapes }

object FanaTheme {
    val colors: FanaColorScheme @Composable get() = LocalFanaColors.current
    val typography: Typography @Composable get() = LocalFanaTypography.current
    val spacing: SpacingTokens @Composable get() = LocalFanaSpacing.current
    val radii: RadiusTokens @Composable get() = LocalFanaRadii.current
    val shapes: Shapes @Composable get() = LocalFanaShapes.current
}

@Composable
fun FanaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkFanaColors else LightFanaColors
    CompositionLocalProvider(
        LocalFanaColors provides colors,
        LocalFanaTypography provides FanaTypography,
        LocalFanaSpacing provides FanaSpacing,
        LocalFanaRadii provides FanaRadii,
        LocalFanaShapes provides FanaShapes,
    ) {
        MaterialTheme(colorScheme = colors.toMaterialColorScheme()) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.fillMaxSize(),
                content = content,
            )
        }
    }
}
