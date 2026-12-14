package com.masfana.fanacumik.catalog

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.masfana.fanacumik.app.AppIcons
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.design.FanaInlineBanner
import com.masfana.fanacumik.design.FanaLoadingRow
import com.masfana.fanacumik.design.FanaSkeleton
import com.masfana.fanacumik.design.FanaSkeletonText
import com.masfana.fanacumik.design.FanaStatusMessage
import com.masfana.fanacumik.design.HeaderIconButton
import com.masfana.fanacumik.design.MinimalHeaderBar
import com.masfana.fanacumik.design.PullToRefreshHost
import com.masfana.fanacumik.design.PullableCenterBox
import com.masfana.fanacumik.design.RefreshIconButton
import com.masfana.fanacumik.design.rememberControlledPullToRefreshState
import com.masfana.fanacumik.design.rememberSkeletonPulse
import com.masfana.fanacumik.reader.ChromeVisibilityTracker
import com.masfana.fanacumik.vm.BrowseUiState
import kotlinx.coroutines.flow.distinctUntilChanged


// One source of truth for the listing grid, shared with its placeholder so the column count and the
// cell size can never disagree.
private val BROWSE_GRID_CELLS = GridCells.Adaptive(136.dp)
private val BROWSE_GRID_H_SPACING = 12.dp
private val BROWSE_GRID_V_SPACING = 14.dp

/** The shape MangaCoverCard draws: the cover clipped to the card shape, a 6 dp gap, two title lines. */
@Composable
private fun BrowseSkeletonCard(pulse: () -> Float) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .padding(bottom = 4.dp),
    ) {
        FanaSkeleton(
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
            pulse = pulse,
            shape = RectangleShape,
        )
        Spacer(Modifier.height(6.dp))
        FanaSkeletonText(
            style = MaterialTheme.typography.bodyMedium,
            pulse = pulse,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        FanaSkeletonText(
            style = MaterialTheme.typography.bodyMedium,
            pulse = pulse,
            widthFraction = 0.6f,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    sourceId: String,
    state: BrowseUiState,
    gridState: LazyGridState,
    imageLoader: ImageLoader,
    reduceMotion: Boolean,
    onBackToSources: () -> Unit,
    onSearchExpandChange: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onRetryAppend: () -> Unit,
    onOpenManga: (Manga) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val items = state.items
    val sourceName = remember(state.sources, sourceId) {
        state.sources.firstOrNull { it.id == sourceId }?.name ?: sourceId
    }
    val density = LocalDensity.current
    val chromeTracker = remember(sourceId) { ChromeVisibilityTracker() }
    var headerVisible by remember(sourceId) { mutableStateOf(true) }
    val latestSearchExpanded by rememberUpdatedState(state.searchExpanded)

    LaunchedEffect(gridState) {
        snapshotFlow { gridState.canScrollBackward }
            .distinctUntilChanged()
            .collect { canScrollBackward ->
                if (!canScrollBackward || latestSearchExpanded) {
                    headerVisible = true
                    if (latestSearchExpanded) chromeTracker.reset()
                }
            }
    }
    LaunchedEffect(state.searchExpanded) {
        if (state.searchExpanded) {
            headerVisible = true
            chromeTracker.reset()
        }
    }

    val nestedScroll = remember(sourceId, density) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    headerVisible = chromeTracker.onWebtoonScrollDelta(
                        deltaPx = -available.y,
                        density = density.density,
                        autoHideEnabled = true,
                        suspended = latestSearchExpanded,
                        currentlyVisible = headerVisible,
                    )
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(gridState, items.size) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .distinctUntilChanged()
            .collect { lastVisible ->
                if (lastVisible != null && items.isNotEmpty() && lastVisible >= (items.lastIndex - 5)) {
                    onLoadNextPage()
                }
            }
    }

    val showHeader = headerVisible || state.searchExpanded || state.items.isEmpty()
    val headerHeightDp = 56.dp
    val headerHeightPx = with(density) { headerHeightDp.toPx() }
    val headerFraction by animateFloatAsState(
        targetValue = if (showHeader) 1f else 0f,
        animationSpec = if (reduceMotion) {
            tween(0)
        } else {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
        },
        label = "browse_header_fraction",
    )
    val pullToRefreshState = rememberControlledPullToRefreshState()
    val browseBusy = state.isRefreshing || state.isInitialLoading
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .clipToBounds()
            .nestedScroll(nestedScroll),
    ) {
        PullToRefreshHost(
            busy = browseBusy,
            onRefresh = onRefresh,
            reduceMotion = reduceMotion,
            pullState = pullToRefreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = { refreshing ->
                PullToRefreshDefaults.Indicator(
                    state = pullToRefreshState,
                    isRefreshing = refreshing,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            translationY =
                                headerHeightPx * headerFraction * pullToRefreshState.distanceFraction.coerceIn(0f, 1f)
                        },
                )
            },
        ) {
            Crossfade(
                targetState = state.isInitialLoading && state.items.isEmpty(),
                animationSpec = if (reduceMotion) tween(0) else tween(durationMillis = 180),
                label = "browse_loading",
            ) { loading ->
                if (loading) {
                    val skeletonPulse = rememberSkeletonPulse(reduceMotion)
                    PullableCenterBox(
                        modifier = Modifier.fillMaxSize(),
                        alignment = Alignment.TopCenter,
                    ) {
                        LazyVerticalGrid(
                            columns = BROWSE_GRID_CELLS,
                            horizontalArrangement = Arrangement.spacedBy(BROWSE_GRID_H_SPACING),
                            verticalArrangement = Arrangement.spacedBy(BROWSE_GRID_V_SPACING),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = headerHeightDp + 14.dp,
                                bottom = 14.dp,
                            ),
                            userScrollEnabled = false,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(count = 6, key = { "skeleton_$it" }, contentType = { "skeleton" }) {
                                BrowseSkeletonCard(pulse = skeletonPulse)
                            }
                        }
                    }
                } else {
                    when {
                        state.initialError != null && state.items.isEmpty() -> {
                            PullableCenterBox(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                                FanaStatusMessage(
                                    text = state.initialError,
                                    modifier = Modifier.padding(24.dp),
                                    actionLabel = "Retry",
                                    onAction = onRefresh,
                                )
                            }
                        }

                        state.items.isEmpty() -> {
                            PullableCenterBox(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                                FanaStatusMessage(
                                    text = if (state.searchQuery.isNotBlank()) {
                                        "No titles matching \"${state.searchQuery.trim()}\""
                                    } else {
                                        "No titles found"
                                    },
                                    textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        else -> {
                            LazyVerticalGrid(
                                state = gridState,
                                columns = BROWSE_GRID_CELLS,
                                horizontalArrangement = Arrangement.spacedBy(BROWSE_GRID_H_SPACING),
                                verticalArrangement = Arrangement.spacedBy(BROWSE_GRID_V_SPACING),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = headerHeightDp + 14.dp,
                                    bottom = 14.dp
                                ),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                if (state.initialError != null) {
                                    item(
                                        key = "refresh_error",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "refresh_error",
                                    ) {
                                        FanaInlineBanner(
                                            message = state.initialError,
                                            actionLabel = "Retry",
                                            onAction = onRefresh,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                                items(
                                    items = state.items,
                                    key = { "${it.sourceId}|${it.id}" },
                                    contentType = { "manga_card" },
                                ) { manga ->
                                    MangaCoverCard(
                                        manga = manga,
                                        imageLoader = imageLoader,
                                        onClick = { onOpenManga(manga) },
                                    )
                                }
                                if (state.isAppending) {
                                    item(
                                        key = "append_loading",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "append_loading",
                                    ) {
                                        FanaLoadingRow(
                                            text = "Loading more…",
                                            modifier = Modifier.padding(vertical = 12.dp),
                                        )
                                    }
                                } else if (state.appendError != null) {
                                    item(
                                        key = "append_error",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "append_error",
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = state.appendError,
                                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                            )
                                            OutlinedButton(onClick = onRetryAppend, modifier = Modifier.height(48.dp)) {
                                                Text("Retry")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = -headerHeightPx * (1f - headerFraction)
                    alpha = headerFraction
                },
        ) {
            MinimalHeaderBar(
                title = sourceName,
                reduceMotion = reduceMotion,
                isLoadingBarVisible = state.isRefreshing || state.isInitialLoading,
                onBack = onBackToSources,
                searchExpanded = state.searchExpanded,
                searchQuery = state.searchQuery,
                searchPlaceholder = "Search $sourceName…",
                onSearchExpandedChange = onSearchExpandChange,
                onSearchQueryChange = onSearchChange,
                onSearchSubmit = onSearchSubmit,
            ) {
                HeaderIconButton(
                    icon = AppIcons.Search,
                    contentDescription = "Search",
                    onClick = { onSearchExpandChange(true) },
                    tint = MaterialTheme.colorScheme.onSurface,
                )
                RefreshIconButton(
                    isRefreshing = browseBusy,
                    onClick = onRefresh,
                    contentDescription = "Refresh titles",
                )
                HeaderIconButton(
                    icon = AppIcons.Settings,
                    contentDescription = "Settings",
                    onClick = onOpenSettings,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
