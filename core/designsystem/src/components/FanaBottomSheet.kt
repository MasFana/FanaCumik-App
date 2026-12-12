package com.masfana.fanacumik.design

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * Brand sheet chrome: the elevated container and the sheet corner token. Content is forwarded to
 * Material's own [ColumnScope], so a `LazyColumn` body keeps the height the sheet gives it.
 * [expand] drops the half-height stop, for long forms where a drag before scrolling is pure friction.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FanaBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    expand: Boolean = false,
    containerColor: Color = FanaTheme.colors.canvasBackground,
    content: @Composable ColumnScope.() -> Unit,
) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = if (expand) {
            setOf(SheetValue.Hidden, SheetValue.Expanded)
        } else {
            setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
        },
    ),
    modifier = modifier,
    shape = RoundedCornerShape(
        topStart = FanaTheme.radii.sheet,
        topEnd = FanaTheme.radii.sheet,
    ),
    containerColor = containerColor,
    content = content,
)