package com.masfana.fanacumik.design

import androidx.compose.material3.Typography

/** M3 defaults: the app currently renders default typography. */
val FanaTypography = Typography()

/** The concrete type styles screens use, named by intent. No new sizes. */
object FanaTextStyles {
    val screenTitle = FanaTypography.titleLarge
    val sectionTitle = FanaTypography.titleMedium
    val cardTitle = FanaTypography.titleSmall
    val body = FanaTypography.bodyMedium
    val label = FanaTypography.labelMedium
    val pill = FanaTypography.labelSmall
    val chapterRow = FanaTypography.bodyLarge
}
