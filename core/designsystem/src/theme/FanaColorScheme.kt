package com.masfana.fanacumik.design

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Intent layer of the colour tokens. Mirror onto M3 with [toMaterialColorScheme].
 */
@Immutable
data class FanaColorScheme(
    val isDark: Boolean,
    val canvasBackground: Color,
    val surfaceBase: Color,
    val surfaceElevated: Color,
    val surfaceSunken: Color,
    val surfaceRaised: Color,
    val surfaceHighest: Color,
    val actionPrimary: Color,
    val onActionPrimary: Color,
    val actionContainer: Color,
    val onActionContainer: Color,
    val brandSecondary: Color,
    val onBrandSecondary: Color,
    val brandSecondaryContainer: Color,
    val onBrandSecondaryContainer: Color,
    val feedbackSuccess: Color,
    val onFeedbackSuccess: Color,
    val feedbackWarning: Color,
    val onFeedbackWarning: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val outlineVariant: Color,
    val readerBackdrop: Color,
    val readerOnBackdrop: Color,
    val readerOnBackdropMuted: Color,
    val readerOnBackdropError: Color,
    val readerPlaceholder: Color,
    val readerDivider: Color,
    val readerProgressTrack: Color,
    val readerChrome: Color,
    val storageChartAutoImage: Color,
    val storageChartMetadata: Color,
    val readerPreviewBackdrop: Color,
)

val LightFanaColors = FanaColorScheme(
    isDark = false,
    canvasBackground = ColorPalette.paperIvory,
    surfaceBase = ColorPalette.paperIvory,
    surfaceElevated = ColorPalette.ivoryContainer,
    surfaceSunken = ColorPalette.ivoryLow,
    surfaceRaised = ColorPalette.ivoryHigh,
    surfaceHighest = ColorPalette.ivoryHighest,
    actionPrimary = ColorPalette.emberOrangeDeep,
    onActionPrimary = Color.White,
    actionContainer = ColorPalette.peachContainer,
    onActionContainer = ColorPalette.peachOnContainer,
    brandSecondary = ColorPalette.panelCharcoal,
    onBrandSecondary = ColorPalette.paperIvory,
    brandSecondaryContainer = ColorPalette.ivoryContainer,
    onBrandSecondaryContainer = ColorPalette.nightInk,
    feedbackSuccess = ColorPalette.sageContainer,
    onFeedbackSuccess = ColorPalette.sageOnContainer,
    feedbackWarning = ColorPalette.amberContainer,
    onFeedbackWarning = ColorPalette.amberOnContainer,
    textPrimary = ColorPalette.nightInk,
    textSecondary = ColorPalette.inkOnVariantLight,
    outlineVariant = ColorPalette.outlineLight,
    readerBackdrop = ColorPalette.nightInk,
    readerOnBackdrop = Color.White,
    readerOnBackdropMuted = Color.White.copy(alpha = 0.72f),
    readerOnBackdropError = Color.White.copy(alpha = 0.85f),
    readerPlaceholder = ColorPalette.inkPlaceholder,
    readerDivider = Color.White.copy(alpha = 0.16f),
    readerProgressTrack = Color.White.copy(alpha = 0.12f),
    readerChrome = ColorPalette.paperIvory.copy(alpha = 0.90f),
    // Storage-chart series colours and the cached-image preview backdrop; identical in both themes.
    storageChartAutoImage = Color(0xFF3A86FF),
    storageChartMetadata = Color(0xFF2A9D8F),
    readerPreviewBackdrop = Color(0xFF0E0F13),
)

val DarkFanaColors = FanaColorScheme(
    isDark = true,
    canvasBackground = ColorPalette.nightInk,
    surfaceBase = ColorPalette.inkSurface,
    surfaceElevated = ColorPalette.panelCharcoal,
    surfaceSunken = ColorPalette.inkLow,
    surfaceRaised = ColorPalette.inkContainer,
    surfaceHighest = ColorPalette.inkHigh,
    actionPrimary = ColorPalette.emberOrange,
    onActionPrimary = ColorPalette.nightInk,
    actionContainer = ColorPalette.emberContainerDark,
    onActionContainer = ColorPalette.peachContainer,
    brandSecondary = ColorPalette.panelCharcoal,
    onBrandSecondary = ColorPalette.paperIvory,
    brandSecondaryContainer = ColorPalette.panelCharcoal,
    onBrandSecondaryContainer = ColorPalette.paperIvory,
    feedbackSuccess = ColorPalette.sageContainerDark,
    onFeedbackSuccess = ColorPalette.sageOnContainerDark,
    feedbackWarning = ColorPalette.amberContainerDark,
    onFeedbackWarning = ColorPalette.amberOnContainerDark,
    textPrimary = ColorPalette.paperIvory,
    textSecondary = ColorPalette.inkOnVariant,
    outlineVariant = ColorPalette.outlineDark,
    readerBackdrop = ColorPalette.nightInk,
    readerOnBackdrop = Color.White,
    readerOnBackdropMuted = Color.White.copy(alpha = 0.72f),
    readerOnBackdropError = Color.White.copy(alpha = 0.85f),
    readerPlaceholder = ColorPalette.inkPlaceholder,
    readerDivider = Color.White.copy(alpha = 0.16f),
    readerProgressTrack = Color.White.copy(alpha = 0.12f),
    readerChrome = ColorPalette.inkSurface.copy(alpha = 0.90f),
    // Storage-chart series colours and the cached-image preview backdrop; identical in both themes.
    storageChartAutoImage = Color(0xFF3A86FF),
    storageChartMetadata = Color(0xFF2A9D8F),
    readerPreviewBackdrop = Color(0xFF0E0F13),
)

/**
 * Rebuilds the M3 scheme with exactly the roles this app set before the split, in the same
 * order, so roles that were unset keep their M3 defaults.
 */
fun FanaColorScheme.toMaterialColorScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = actionPrimary,
        onPrimary = onActionPrimary,
        primaryContainer = actionContainer,
        onPrimaryContainer = onActionContainer,
        secondary = brandSecondary,
        onSecondary = onBrandSecondary,
        secondaryContainer = brandSecondaryContainer,
        onSecondaryContainer = onBrandSecondaryContainer,
        background = canvasBackground,
        onBackground = textPrimary,
        surface = surfaceBase,
        onSurface = textPrimary,
        surfaceContainerLow = surfaceSunken,
        // The dark surface ladder runs the other way: a raised surface is the lighter one.
        surfaceContainer = surfaceRaised,
        surfaceContainerHigh = surfaceElevated,
        surfaceContainerHighest = surfaceHighest,
        onSurfaceVariant = textSecondary,
        outlineVariant = outlineVariant,
    )
} else {
    lightColorScheme(
        primary = actionPrimary,
        onPrimary = onActionPrimary,
        primaryContainer = actionContainer,
        onPrimaryContainer = onActionContainer,
        secondary = brandSecondary,
        onSecondary = onBrandSecondary,
        secondaryContainer = brandSecondaryContainer,
        onSecondaryContainer = onBrandSecondaryContainer,
        background = canvasBackground,
        onBackground = textPrimary,
        surface = surfaceBase,
        onSurface = textPrimary,
        surfaceContainerLow = surfaceSunken,
        surfaceContainer = surfaceElevated,
        surfaceContainerHigh = surfaceRaised,
        surfaceContainerHighest = surfaceHighest,
        onSurfaceVariant = textSecondary,
        outlineVariant = outlineVariant,
    )
}
