package com.masfana.fanacumik.catalog

import androidx.compose.animation.AnimatedContent
import com.masfana.fanacumik.app.rememberNotice
import kotlinx.coroutines.flow.Flow
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import com.masfana.fanacumik.app.AppIcons
import com.masfana.fanacumik.cache.ChapterDownloadProgress
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.ImageUrls
import com.masfana.fanacumik.data.MAX_DNS_ENDPOINTS
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.Source
import com.masfana.fanacumik.data.isValidHttpsImageUrl
import com.masfana.fanacumik.data.parseDnsEndpoints
import com.masfana.fanacumik.platform.currentTimeMillis
import com.masfana.fanacumik.reader.ChromeVisibilityTracker
import com.masfana.fanacumik.reader.ImageScaleType
import com.masfana.fanacumik.reader.ReaderMode
import com.masfana.fanacumik.reader.ReaderSettings
import com.masfana.fanacumik.vm.BrowseUiState
import com.masfana.fanacumik.vm.DetailsPrimaryAction
import com.masfana.fanacumik.vm.DetailsUiState
import com.masfana.fanacumik.vm.HistoryUiState
import com.masfana.fanacumik.vm.SettingsSheetUiState
import com.masfana.fanacumik.vm.chapterHeroKey
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun formatChapterNumber(number: Double): String {
    val asLong = number.toLong()
    return if (number == asLong.toDouble()) asLong.toString() else number.toString()
}

internal fun formatChapterLabel(chapter: Chapter): String {
    val numText = formatChapterNumber(chapter.number)
    val rawTitle = chapter.title.trim()
    return when {
        rawTitle.isEmpty() -> "Chapter $numText"
        rawTitle.equals("Chapter $numText", ignoreCase = true) ||
                rawTitle.equals("Ch. $numText", ignoreCase = true) ||
                rawTitle.equals(numText, ignoreCase = true) -> "Chapter $numText"

        rawTitle.startsWith("Chapter $numText", ignoreCase = true) -> rawTitle
        else -> "Chapter $numText · $rawTitle"
    }
}

internal fun formatHistoryChapterProgress(entry: HistoryCheckpoint): String {
    val num = entry.chapterNumber
    val total = entry.chapterTotal
    if (num != null && num >= 0.0) {
        val numText = formatChapterNumber(num)
        // A total below the chapter number means the two came from different chapter listings, so
        // print the chapter alone instead of an impossible "Ch. 590/46".
        val base = if (total != null && total >= num) "Ch. $numText/$total" else "Ch. $numText"
        val rawTitle = entry.chapterTitle.trim()
        val isRedundant = rawTitle.isEmpty() ||
            rawTitle.equals("Chapter $numText", ignoreCase = true) ||
            rawTitle.equals("Ch. $numText", ignoreCase = true) ||
            rawTitle.equals(numText, ignoreCase = true)
        return if (isRedundant) base else "$base · $rawTitle"
    }
    return entry.chapterTitle
}

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${((kb * 10).toInt() / 10.0)} KB"
    val mb = kb / 1024.0
    return "${((mb * 10).toInt() / 10.0)} MB"
}

private const val DAY_MS = 86_400_000L

internal fun historyBucket(updatedAtMs: Long, nowMs: Long): String {
    val todayDay = nowMs / DAY_MS
    val entryDay = updatedAtMs / DAY_MS
    val dayDiff = todayDay - entryDay
    return when {
        dayDiff <= 0L -> "Today"
        dayDiff == 1L -> "Yesterday"
        dayDiff <= 8L -> "Previous 7 days"
        else -> "Older"
    }
}

internal fun formatRelativeTime(updatedAtMs: Long, nowMs: Long): String {
    val diffMs = (nowMs - updatedAtMs).coerceAtLeast(0L)
    val seconds = diffMs / 1000L
    if (seconds < 60L) return "just now"
    val minutes = seconds / 60L
    if (minutes < 60L) return "${minutes}m ago"
    val hours = minutes / 60L
    if (hours < 24L) return "${hours}h ago"
    val days = hours / 24L
    return "${days}d ago"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourcesScreen(
    state: BrowseUiState,
    imageLoader: ImageLoader,
    reduceMotion: Boolean,
    onSelectSource: (String) -> Unit,
    onRetrySources: () -> Unit,
    onContinueReading: () -> Unit,
    onOpenContinueDetails: () -> Unit = onContinueReading,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        topBar = {
            MinimalHeaderBar(
                title = "Fana Cumik",
                reduceMotion = reduceMotion,
                isLoadingBarVisible = state.sourcesLoading && state.sources.isNotEmpty(),
                onBack = null,
            ) {
                RefreshIconButton(
                    isRefreshing = state.sourcesLoading,
                    onClick = onRetrySources,
                    contentDescription = "Refresh sources",
                )
                IconButton(onClick = onOpenHistory, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.History, contentDescription = "History", tint = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
    ) { innerPadding ->
        PullToRefreshHost(
            busy = state.sourcesLoading,
            onRefresh = onRetrySources,
            reduceMotion = reduceMotion,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                when {
                    state.sourcesLoading && state.sources.isEmpty() -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator()
                                Text("Loading sources…")
                            }
                        }
                    }

                    state.sourcesError != null && state.sources.isEmpty() -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(24.dp),
                            ) {
                                Text(state.sourcesError)
                                Button(onClick = onRetrySources, modifier = Modifier.height(48.dp)) {
                                    Text("Retry")
                                }
                            }
                        }
                    }

                    state.sources.isEmpty() -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("No sources available")
                                Button(onClick = onRetrySources, modifier = Modifier.height(48.dp)) {
                                    Text("Retry")
                                }
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                        ) {
                            state.latestHistory?.let { latest ->
                                item(key = "continue_reading") {
                                    Surface(
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        tonalElevation = 1.dp,
                                        shape = MaterialTheme.shapes.medium,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        val sourceName = state.sources.firstOrNull { it.id == latest.sourceId }?.name
                                            ?: latest.sourceId
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(onClick = onOpenContinueDetails)
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            SideCoverThumb(
                                                coverUrl = latest.coverUrl,
                                                title = latest.mangaTitle,
                                                imageLoader = imageLoader,
                                                modifier = Modifier.width(50.dp),
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = "Continue reading",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                    Surface(
                                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        shape = RoundedCornerShape(4.dp),
                                                    ) {
                                                        Text(
                                                            text = sourceName,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            maxLines = 1,
                                                            modifier = Modifier.padding(
                                                                horizontal = 6.dp,
                                                                vertical = 2.dp
                                                            ),
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = latest.mangaTitle,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                val chapterText = formatHistoryChapterProgress(latest)
                                                val progress = if (latest.completed) {
                                                    "$chapterText · Read"
                                                } else {
                                                    "$chapterText · Page ${latest.pageIndex + 1} of ${latest.pageCount}"
                                                }
                                                Text(
                                                    text = progress,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            val num = latest.chapterNumber
                                            val shortCh = if (num != null && num >= 0.0) {
                                                "Ch. ${formatChapterNumber(num)}"
                                            } else {
                                                val trimmedCh = latest.chapterTitle.trim()
                                                if (trimmedCh.startsWith("Chapter ", ignoreCase = true)) {
                                                    "Ch. ${trimmedCh.substring(8)}"
                                                } else {
                                                    trimmedCh
                                                }
                                            }
                                            val resumeVerb = if (latest.completed) "Continue" else "Resume"
                                            val resumeLabel = when {
                                                shortCh.isEmpty() -> resumeVerb
                                                shortCh.startsWith("Ch.") -> "$resumeVerb $shortCh"
                                                else -> "$resumeVerb · $shortCh"
                                            }
                                            Button(
                                                onClick = onContinueReading,
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                modifier = Modifier.widthIn(max = 124.dp).height(34.dp),
                                            ) {
                                                Text(
                                                    resumeLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "sources_group") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Sources",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
                                    )
                                    Surface(
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        tonalElevation = 1.dp,
                                        shape = MaterialTheme.shapes.medium,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            state.sources.forEachIndexed { idx, source ->
                                                val isLastUsed = source.id == state.selectedSourceId
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .defaultMinSize(minHeight = 56.dp)
                                                        .clickable { onSelectSource(source.id) }
                                                        .focusable()
                                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                                        Text(
                                                            text = source.name,
                                                            style = MaterialTheme.typography.bodyLarge,
                                                            fontWeight = if (isLastUsed) FontWeight.SemiBold else FontWeight.Normal,
                                                        )
                                                        if (isLastUsed) {
                                                            Text(
                                                                text = "Recent",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.primary,
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = AppIcons.ChevronRight,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                                if (idx < state.sources.lastIndex) {
                                                    HorizontalDivider(
                                                        thickness = 1.dp,
                                                        color = MaterialTheme.colorScheme.outlineVariant,
                                                        modifier = Modifier.padding(start = 16.dp),
                                                    )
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
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowseScreen(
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
            when {
                state.isInitialLoading && state.items.isEmpty() -> {
                    PullableCenterBox(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text("Loading titles…")
                        }
                    }
                }

                state.initialError != null && state.items.isEmpty() -> {
                    PullableCenterBox(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(24.dp),
                        ) {
                            Text(state.initialError)
                            Button(onClick = onRefresh, modifier = Modifier.height(48.dp)) {
                                Text("Retry")
                            }
                        }
                    }
                }

                state.items.isEmpty() -> {
                    PullableCenterBox(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                        Text(
                            text = if (state.searchQuery.isNotBlank()) {
                                "No titles matching \"${state.searchQuery.trim()}\""
                            } else {
                                "No titles found"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(136.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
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
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = state.initialError,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        )
                                        TextButton(onClick = onRefresh, modifier = Modifier.height(40.dp)) {
                                            Text("Retry")
                                        }
                                    }
                                }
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
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Loading more…")
                                }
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
                isLoadingBarVisible = state.isRefreshing,
                onBack = onBackToSources,
                searchExpanded = state.searchExpanded,
                searchQuery = state.searchQuery,
                searchPlaceholder = "Search $sourceName…",
                onSearchExpandedChange = onSearchExpandChange,
                onSearchQueryChange = onSearchChange,
                onSearchSubmit = onSearchSubmit,
            ) {
                IconButton(onClick = { onSearchExpandChange(true) }, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.onSurface)
                }
                RefreshIconButton(
                    isRefreshing = browseBusy,
                    onClick = onRefresh,
                    contentDescription = "Refresh titles",
                )
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun MangaCoverCard(
    manga: Manga,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    val platformContext = LocalPlatformContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .focusable()
            .padding(bottom = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            val validCover = remember(manga.cover) { isValidHttpsImageUrl(manga.cover) }
            if (validCover) {
                val request = remember(platformContext, manga.cover) {
                    ImageRequest.Builder(platformContext)
                        .data(ImageUrls.resolve(manga.cover))
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .build()
                }
                AsyncImage(
                    model = request,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = manga.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun DetailsScreen(
    state: DetailsUiState,
    notices: Flow<String>,
    listState: LazyListState,
    imageLoader: ImageLoader,
    reduceMotion: Boolean,
    lastOpenedChapterId: String?,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onPrimaryAction: (DetailsPrimaryAction) -> Unit,
    onOpenChapter: (Chapter) -> Unit,
    supportsLocalDisk: Boolean = true,
    onSetChaptersRead: (Set<String>, Boolean) -> Unit = { _, _ -> },
    onEnterChapterSelection: (String?) -> Unit = {},
    onToggleChapterSelection: (String) -> Unit = {},
    onSelectChapters: (Set<String>) -> Unit = {},
    onClearChapterSelection: () -> Unit = {},
    localProgressFor: (String) -> ChapterDownloadProgress? = { null },
    onCacheChapterLocal: (Chapter) -> Unit = {},
    onCacheChaptersLocal: (Set<String>) -> Unit = {},
    onCancelChapterLocal: (String) -> Unit = {},
    onDeleteChapterLocal: (String) -> Unit = {},
    onCacheSeriesLocal: () -> Unit = {},
    onCancelSeriesLocal: () -> Unit = {},
    onDeleteSeriesLocal: () -> Unit = {},
) {
    val mangaKey = state.mangaKey ?: return
    val notice = rememberNotice(notices)
    val details = state.details
    val title = details?.title ?: state.seedTitle
    val cover = details?.cover ?: state.seedCover
    var descriptionExpanded by remember(mangaKey) { mutableStateOf(false) }
    var confirmDeleteLocalChapter by remember(mangaKey) { mutableStateOf<Chapter?>(null) }
    var confirmDeleteLocalSeries by remember(mangaKey) { mutableStateOf(false) }
    var chapterSortNewestFirst by remember(mangaKey) { mutableStateOf(true) }
    var chapterFilter by remember(mangaKey) { mutableStateOf("All") }
    val selectingChapters = state.selectingChapters
    val selectedChapterIds = state.selectedChapterIds
    val visibleChapters = remember(state.chapters, chapterSortNewestFirst, chapterFilter, state.historyByChapterId) {
        val filtered = when (chapterFilter) {
            "Unread" -> state.chapters.filter { state.historyByChapterId[it.id]?.completed != true }
            "Saved" -> state.chapters.filter { localProgressFor(it.id)?.isCompleted == true }
            else -> state.chapters
        }
        if (chapterSortNewestFirst) filtered else filtered.asReversed()
    }
    val latestLocalProgressFor by rememberUpdatedState(localProgressFor)
    val runningDownloadCount by remember(state.chapters) {
        derivedStateOf {
            val lookup = latestLocalProgressFor
            state.chapters.count { lookup(it.id)?.isRunning == true }
        }
    }
    val completedDownloadCount by remember(state.chapters) {
        derivedStateOf {
            val lookup = latestLocalProgressFor
            state.chapters.count { lookup(it.id)?.isCompleted == true }
        }
    }
    val hasDownloadableSelection by remember(selectingChapters, selectedChapterIds) {
        derivedStateOf {
            if (!selectingChapters || !supportsLocalDisk || selectedChapterIds.isEmpty()) {
                false
            } else {
                val lookup = latestLocalProgressFor
                selectedChapterIds.any { id ->
                    val prog = lookup(id)
                    prog?.isRunning != true && prog?.isCompleted != true
                }
            }
        }
    }
    val firstChapterId = remember(state.chapters) { state.chapters.firstOrNull()?.id }
    val requestDeleteLocalChapter = remember { { ch: Chapter -> confirmDeleteLocalChapter = ch } }
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .onPreviewKeyEvent { event ->
                if (selectingChapters && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onClearChapterSelection()
                    true
                } else {
                    false
                }
            },
        topBar = {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wideTopBar = maxWidth >= 600.dp
                AnimatedContent(
                    targetState = selectingChapters,
                    transitionSpec = {
                        if (reduceMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(
                                spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            ) togetherWith fadeOut(tween(120))
                        }
                    },
                    label = "details_topbar_selection",
                ) { isSelecting ->
                    if (isSelecting) {
                        DetailsSelectionTopBar(
                            selectedCount = selectedChapterIds.size,
                            wide = wideTopBar,
                            supportsLocalDisk = supportsLocalDisk,
                            hasDownloadableSelection = hasDownloadableSelection,
                            isLoadingBarVisible = state.isRefreshing,
                            onExit = onClearChapterSelection,
                            onMarkRead = { onSetChaptersRead(selectedChapterIds, true) },
                            onMarkUnread = { onSetChaptersRead(selectedChapterIds, false) },
                            onDownloadSelected = { onCacheChaptersLocal(selectedChapterIds) },
                            onSelectAll = {
                                onSelectChapters(visibleChapters.mapTo(LinkedHashSet(visibleChapters.size)) { it.id })
                            },
                            onSelectAllUnread = {
                                val unread = LinkedHashSet<String>()
                                for (ch in visibleChapters) {
                                    if (state.historyByChapterId[ch.id]?.completed != true) unread.add(ch.id)
                                }
                                onSelectChapters(unread)
                            },
                            onClearSelection = { onSelectChapters(emptySet()) },
                        )
                    } else {
                        MinimalHeaderBar(
                            title = title.ifBlank { "Details" },
                            reduceMotion = reduceMotion,
                            isLoadingBarVisible = state.isRefreshing,
                            onBack = onBack,
                        ) {
                            RefreshIconButton(
                                isRefreshing = state.isRefreshing || state.isLoading,
                                onClick = onRefresh,
                                contentDescription = "Refresh details",
                            )
                            IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    AppIcons.Settings,
                                    contentDescription = "Settings",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        PullToRefreshHost(
            busy = state.isRefreshing || state.isLoading,
            onRefresh = onRefresh,
            reduceMotion = reduceMotion,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                val wide = maxWidth >= 600.dp
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    modifier = Modifier.widthIn(max = 880.dp).fillMaxSize(),
                ) {
                    if (state.error != null && details != null) {
                        item(key = "refresh_error", contentType = "refresh_error") {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = state.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    )
                                    TextButton(onClick = onRefresh, modifier = Modifier.height(40.dp)) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                    }

                    if (state.isStaleSavedData) {
                        item(key = "stale_banner", contentType = "stale_banner") {
                            Surface(
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                tonalElevation = 1.dp,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("Saved data", style = MaterialTheme.typography.bodySmall)
                                    OutlinedButton(onClick = onRefresh, modifier = Modifier.height(40.dp)) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                    }

                    notice?.let { message ->
                        item(key = "unavailable_notice", contentType = "unavailable_notice") {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            ) {
                                Text(
                                    text = message,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }

                    item(key = "header", contentType = "details_header") {
                        DetailsHeader(
                            title = title,
                            cover = cover,
                            details = details,
                            primaryAction = state.primaryAction,
                            chapterCount = state.chapters.size,
                            runningDownloadCount = runningDownloadCount,
                            completedDownloadCount = completedDownloadCount,
                            imageLoader = imageLoader,
                            wide = wide,
                            onPrimaryAction = onPrimaryAction,
                            onCacheSeriesLocal = onCacheSeriesLocal,
                            onCancelSeriesLocal = onCancelSeriesLocal,
                            onRequestDeleteSeriesLocal = { confirmDeleteLocalSeries = true },
                        )
                        Spacer(Modifier.height(14.dp))
                    }

                    if (details != null && details.description.isNotBlank()) {
                        item(key = "description", contentType = "details_description") {
                            Column(modifier = Modifier.padding(bottom = 12.dp)) {
                                Text(
                                    text = details.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (details.description.length > 180 || details.description.count { it == '\n' } >= 3) {
                                    TextButton(
                                        onClick = { descriptionExpanded = !descriptionExpanded },
                                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                                    ) {
                                        Text(if (descriptionExpanded) "Show less" else "Show more")
                                    }
                                }
                            }
                        }
                    }

                    if (state.isLoading && details == null) {
                        item(key = "details_loading", contentType = "details_loading") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Loading details…")
                            }
                        }
                    } else if (state.error != null && details == null) {
                        item(key = "details_error", contentType = "details_error") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(state.error)
                                Button(onClick = onRefresh, modifier = Modifier.height(48.dp)) {
                                    Text("Retry")
                                }
                            }
                        }
                    }

                    if (details != null) {
                        item(key = "chapters_heading", contentType = "chapters_heading") {
                            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "Chapters (${state.chapters.size})",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        item(key = "chapters_toolbar", contentType = "chapters_toolbar") {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { chapterSortNewestFirst = !chapterSortNewestFirst },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text(
                                        text = if (chapterSortNewestFirst) "Newest first" else "Oldest first",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                for (filterOption in listOf("All", "Unread", "Saved")) {
                                    FilterChip(
                                        selected = chapterFilter == filterOption,
                                        onClick = { chapterFilter = filterOption },
                                        label = { Text(filterOption) },
                                        modifier = Modifier.height(34.dp),
                                    )
                                }
                                if (!selectingChapters) {
                                    OutlinedButton(
                                        onClick = { onEnterChapterSelection(null) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Text("Select", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }

                        if (state.chapters.isEmpty()) {
                            item(key = "no_chapters", contentType = "no_chapters") {
                                Text(
                                    text = "No chapters available",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 16.dp),
                                )
                            }
                        } else if (visibleChapters.isEmpty()) {
                            item(key = "no_filtered_chapters", contentType = "no_chapters") {
                                Text(
                                    text = "No matching chapters",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 16.dp),
                                )
                            }
                        } else {
                            items(
                                items = visibleChapters,
                                key = { it.id },
                                contentType = { "chapter_row" },
                            ) { chapter ->
                                val cp = state.historyByChapterId[chapter.id]
                                val prog = localProgressFor(chapter.id)
                                val isLastOpened = chapter.id == lastOpenedChapterId
                                val attachSharedBounds = isLastOpened ||
                                        (lastOpenedChapterId == null && chapter.id == firstChapterId)
                                DetailsChapterRow(
                                    chapter = chapter,
                                    mangaKey = mangaKey,
                                    cp = cp,
                                    prog = prog,
                                    isLastOpened = isLastOpened,
                                    attachSharedBounds = attachSharedBounds,
                                    reduceMotion = reduceMotion,
                                    sharedTransitionScope = sharedTransitionScope,
                                    animatedVisibilityScope = animatedVisibilityScope,
                                    onOpenChapter = onOpenChapter,
                                    selectionMode = selectingChapters,
                                    selected = chapter.id in selectedChapterIds,
                                    onToggleSelected = onToggleChapterSelection,
                                    onEnterSelection = onEnterChapterSelection,
                                    onCacheChapterLocal = onCacheChapterLocal,
                                    onCancelChapterLocal = onCancelChapterLocal,
                                    onRequestDeleteLocalChapter = requestDeleteLocalChapter,
                                )
                                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDeleteLocalChapter?.let { ch ->
        AlertDialog(
            onDismissRequest = { confirmDeleteLocalChapter = null },
            title = { Text("Delete saved chapter?") },
            text = { Text("Delete offline pages for ${formatChapterLabel(ch)} from device storage?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteLocalChapter = null
                        onDeleteChapterLocal(ch.id)
                    },
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteLocalChapter = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (confirmDeleteLocalSeries) {
        AlertDialog(
            onDismissRequest = { confirmDeleteLocalSeries = false },
            title = { Text("Delete saved chapters?") },
            text = { Text("Delete all offline saved chapters for ${title.ifBlank { "this series" }}?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteLocalSeries = false
                        onDeleteSeriesLocal()
                    },
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteLocalSeries = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun DetailsChapterRow(
    chapter: Chapter,
    mangaKey: MangaKey,
    cp: HistoryCheckpoint?,
    prog: ChapterDownloadProgress?,
    isLastOpened: Boolean,
    attachSharedBounds: Boolean,
    reduceMotion: Boolean,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onOpenChapter: (Chapter) -> Unit,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelected: (String) -> Unit,
    onEnterSelection: (String) -> Unit,
    onCacheChapterLocal: (Chapter) -> Unit,
    onCancelChapterLocal: (String) -> Unit,
    onRequestDeleteLocalChapter: (Chapter) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val label = remember(chapter) { formatChapterLabel(chapter) }
    val statusText = remember(cp) {
        when {
            cp == null -> null
            cp.completed -> "Read"
            else -> "Page ${cp.pageIndex + 1} of ${cp.pageCount}"
        }
    }
    val localA11y = when {
        prog?.isRunning == true -> "Saving offline"
        prog?.isCompleted == true -> "Saved offline"
        prog?.error != null -> "Offline save failed"
        else -> null
    }
    val a11y = remember(chapter, cp, localA11y, selectionMode, selected) {
        buildString {
            append(label)
            if (chapter.ago.isNotBlank()) append(", ${chapter.ago}")
            if (chapter.date.isNotBlank()) append(", ${chapter.date}")
            if (statusText != null) append(", $statusText")
            if (localA11y != null) append(", $localA11y")
            if (selectionMode) append(if (selected) ", selected" else ", not selected")
        }
    }
    val focusModifier = if (isLastOpened) {
        val requester = remember(chapter.id) { FocusRequester() }
        LaunchedEffect(chapter.id) {
            runCatching { requester.requestFocus() }
        }
        Modifier.focusRequester(requester)
    } else {
        Modifier
    }
    with(sharedTransitionScope) {
        val sharedBoundsModifier = if (attachSharedBounds) {
            val heroKey = chapterHeroKey(mangaKey.sourceId, mangaKey.mangaId, chapter.id)
            Modifier.sharedBounds(
                sharedContentState = rememberSharedContentState(key = heroKey),
                animatedVisibilityScope = animatedVisibilityScope,
                boundsTransform = { _, _ ->
                    if (reduceMotion) tween(0) else spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                },
            )
        } else {
            Modifier
        }
        val rowBackground = if (selectionMode && selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0f)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clip(MaterialTheme.shapes.small)
                .background(rowBackground)
                .then(focusModifier)
                .focusable()
                .combinedClickable(
                    onClickLabel = if (selectionMode) "Toggle chapter selection" else "Read chapter",
                    onLongClickLabel = if (selectionMode) "Toggle chapter selection" else "Select chapter",
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (selectionMode) onToggleSelected(chapter.id) else onEnterSelection(chapter.id)
                    },
                    onClick = {
                        if (selectionMode) onToggleSelected(chapter.id) else onOpenChapter(chapter)
                    },
                )
                .semantics {
                    contentDescription = a11y
                    if (selectionMode) {
                        role = Role.Checkbox
                        this.selected = selected
                    } else {
                        customActions = listOf(
                            CustomAccessibilityAction("Select chapter") {
                                onEnterSelection(chapter.id)
                                true
                            },
                        )
                    }
                }
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp).then(sharedBoundsModifier)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (cp?.completed == true) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = chapter.ago.ifBlank { chapter.date },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (statusText != null) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
                if (!selectionMode) when {
                    prog?.isRunning == true -> {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .clickable { onCancelChapterLocal(chapter.id) }
                                .padding(horizontal = 6.dp)
                                .semantics { contentDescription = "Cancel offline save" },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            if (prog.totalPages > 0) {
                                Text(
                                    text = "${prog.downloadedPages}/${prog.totalPages}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    prog?.isCompleted == true -> {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .clickable { onRequestDeleteLocalChapter(chapter) }
                                .padding(horizontal = 6.dp)
                                .semantics { contentDescription = "Delete saved chapter" },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Saved",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    prog?.error != null -> {
                        IconButton(
                            onClick = { onCacheChapterLocal(chapter) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Refresh,
                                contentDescription = "Retry offline save",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    else -> {
                        IconButton(
                            onClick = { onCacheChapterLocal(chapter) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Download,
                                contentDescription = "Save chapter offline",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsHeader(
    title: String,
    cover: String,
    details: MangaDetails?,
    primaryAction: DetailsPrimaryAction?,
    chapterCount: Int,
    runningDownloadCount: Int,
    completedDownloadCount: Int,
    imageLoader: ImageLoader,
    wide: Boolean,
    onPrimaryAction: (DetailsPrimaryAction) -> Unit,
    onCacheSeriesLocal: () -> Unit,
    onCancelSeriesLocal: () -> Unit,
    onRequestDeleteSeriesLocal: () -> Unit,
) {
    val platformContext = LocalPlatformContext.current
    val coverBox: @Composable (Modifier) -> Unit = { mod ->
        Box(
            modifier = mod
                .aspectRatio(2f / 3f)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            val validCover = remember(cover) { isValidHttpsImageUrl(cover) }
            if (validCover) {
                val request = remember(platformContext, cover) {
                    ImageRequest.Builder(platformContext)
                        .data(ImageUrls.resolve(cover))
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .build()
                }
                AsyncImage(
                    model = request,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    val coverWidth = if (wide) 160.dp else 112.dp
    val coverHeight = coverWidth * 1.5f

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            coverBox(Modifier.width(coverWidth))
            Column(
                modifier = Modifier.weight(1f).heightIn(min = coverHeight),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = title.ifBlank { "Untitled" },
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (details != null && details.authors.isNotEmpty()) {
                        Text(
                            text = details.authors.joinToString(", "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (details != null && details.status.isNotBlank()) {
                        Text(
                            text = details.status,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (details != null && details.genres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            for (genre in details.genres) {
                                Surface(
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text(
                                        text = genre,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (primaryAction != null || chapterCount > 0) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (chapterCount > 0) {
                        when {
                            runningDownloadCount > 0 -> {
                                FilledTonalButton(
                                    onClick = onCancelSeriesLocal,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        "Saving ($completedDownloadCount/$chapterCount) · Cancel",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            completedDownloadCount >= chapterCount -> {
                                FilledTonalButton(
                                    onClick = onRequestDeleteSeriesLocal,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Icon(
                                        imageVector = AppIcons.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "Saved ($chapterCount)",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = onRequestDeleteSeriesLocal,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Delete,
                                        contentDescription = "Delete saved chapters",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            else -> {
                                OutlinedButton(
                                    onClick = onCacheSeriesLocal,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        if (completedDownloadCount > 0) {
                                            "Saved ($completedDownloadCount/$chapterCount)"
                                        } else {
                                            "Save offline"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    if (primaryAction != null) {
                        Button(
                            onClick = { onPrimaryAction(primaryAction) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(
                                primaryAction.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryScreen(
    state: HistoryUiState,
    sources: List<Source>,
    listState: LazyListState,
    imageLoader: ImageLoader,
    reduceMotion: Boolean,
    onBack: () -> Unit,
    onSearchExpandChange: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenEntry: (HistoryCheckpoint) -> Unit,
    onResumeEntry: (HistoryCheckpoint) -> Unit = onOpenEntry,
    onDeleteEntry: (HistoryCheckpoint) -> Unit,
    onClearHistory: () -> Unit,
    onRefresh: () -> Unit = onRetry,
    onOpenDownloads: () -> Unit = {},
    downloadedMangas: Set<MangaKey> = emptySet(),
) {
    var confirmClear by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    val sourceNames = remember(sources) { sources.associate { it.id to it.name } }

    val filteredItems = remember(state.items, state.searchQuery) {
        val q = state.searchQuery.trim()
        if (q.isEmpty()) {
            state.items
        } else {
            state.items.filter { entry ->
                entry.mangaTitle.contains(q, ignoreCase = true) ||
                        entry.chapterTitle.contains(q, ignoreCase = true)
            }
        }
    }

    LaunchedEffect(listState, filteredItems.size, state.hasMore, state.searchQuery) {
        if (!state.hasMore || state.searchQuery.isNotBlank() || filteredItems.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .distinctUntilChanged()
            .collect { last ->
                // A delete shrinks the list and re-emits here; only a user scroll may fetch more.
                if (last != null && listState.isScrollInProgress && last >= filteredItems.lastIndex - 5) {
                    onLoadMore()
                }
            }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        topBar = {
            MinimalHeaderBar(
                title = "History",
                reduceMotion = reduceMotion,
                isLoadingBarVisible = (state.isRefreshing || state.isSyncingChapters) && state.items.isNotEmpty(),
                onBack = onBack,
                searchExpanded = state.searchExpanded,
                searchQuery = state.searchQuery,
                searchPlaceholder = "Search history…",
                onSearchExpandedChange = onSearchExpandChange,
                onSearchQueryChange = onSearchChange,
                onSearchSubmit = {},
            ) {
                RefreshIconButton(
                    isRefreshing = state.isRefreshing || state.isLoading,
                    onClick = onRefresh,
                    contentDescription = "Refresh history",
                )
                if (state.items.isNotEmpty()) {
                    IconButton(onClick = { onSearchExpandChange(true) }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            AppIcons.Search,
                            contentDescription = "Search history",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                AppIcons.ExpandMore,
                                contentDescription = "More options",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Saved chapters") },
                                onClick = {
                                    menuExpanded = false
                                    onOpenDownloads()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Clear history") },
                                onClick = {
                                    menuExpanded = false
                                    confirmClear = true
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        PullToRefreshHost(
            busy = state.isRefreshing || state.isLoading,
            onRefresh = onRefresh,
            reduceMotion = reduceMotion,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                when {
                    state.isLoading && state.items.isEmpty() -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator()
                                Text("Loading history…")
                            }
                        }
                    }

                    state.error != null && state.items.isEmpty() -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(state.error)
                                Button(onClick = onRetry, modifier = Modifier.height(48.dp)) {
                                    Text("Retry")
                                }
                            }
                        }
                    }

                    state.items.isEmpty() -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = "Chapters you read will appear here",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    filteredItems.isEmpty() -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = "No history matching \"${state.searchQuery.trim()}\"",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    else -> {
                        val nowMs = remember(filteredItems) { currentTimeMillis() }
                        val bucketOrder = remember { listOf("Today", "Yesterday", "Previous 7 days", "Older") }
                        val groupedItems = remember(filteredItems, nowMs) {
                            val byBucket = filteredItems.groupBy { historyBucket(it.updatedAtMs, nowMs) }
                            bucketOrder.mapNotNull { name ->
                                val entries = byBucket[name]
                                if (entries.isNullOrEmpty()) null else name to entries
                            }
                        }
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
                        ) {
                            groupedItems.forEach { (bucketName, entries) ->
                                stickyHeader(key = "bucket|$bucketName") {
                                    Text(
                                        text = bucketName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.background)
                                            .padding(top = 8.dp, bottom = 4.dp)
                                            .semantics { heading() },
                                    )
                                }
                                items(
                                    items = entries,
                                    key = { "${it.sourceId}|${it.mangaId}|${it.chapterId}" },
                                    contentType = { "history_entry" },
                                ) { entry ->
                                    val sourceName = sourceNames[entry.sourceId] ?: entry.sourceId
                                    val dismissState = rememberSwipeToDismissBoxState()
                                    LaunchedEffect(dismissState.currentValue) {
                                        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
                                            onDeleteEntry(entry)
                                        }
                                    }
                                    SwipeToDismissBox(
                                        state = dismissState,
                                        enableDismissFromStartToEnd = false,
                                        enableDismissFromEndToStart = true,
                                        backgroundContent = {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(MaterialTheme.shapes.small)
                                                    .background(MaterialTheme.colorScheme.errorContainer)
                                                    .padding(horizontal = 20.dp),
                                                contentAlignment = Alignment.CenterEnd,
                                            ) {
                                                Icon(
                                                    imageVector = AppIcons.Delete,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                                )
                                            }
                                        },
                                    ) {
                                        Surface(
                                            tonalElevation = 1.dp,
                                            color = MaterialTheme.colorScheme.surface,
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                            shape = MaterialTheme.shapes.small,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 84.dp)
                                                    .clickable { onOpenEntry(entry) }
                                                    .focusable()
                                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                            ) {
                                                SideCoverThumb(
                                                    coverUrl = entry.coverUrl,
                                                    title = entry.mangaTitle,
                                                    imageLoader = imageLoader,
                                                    modifier = Modifier.width(48.dp),
                                                )
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Text(
                                                        text = entry.mangaTitle,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        text = formatHistoryChapterProgress(entry),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            shape = RoundedCornerShape(4.dp),
                                                        ) {
                                                            Text(
                                                                text = sourceName,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                maxLines = 1,
                                                                modifier = Modifier.padding(
                                                                    horizontal = 6.dp,
                                                                    vertical = 2.dp,
                                                                ),
                                                            )
                                                        }
                                                        Text(
                                                            text = formatRelativeTime(entry.updatedAtMs, nowMs),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                        if (MangaKey(entry.sourceId, entry.mangaId) in downloadedMangas) {
                                                            Icon(
                                                                imageVector = AppIcons.Download,
                                                                contentDescription = "Saved offline",
                                                                tint = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(14.dp),
                                                            )
                                                        }
                                                    }
                                                    val progress = if (entry.completed) {
                                                        1f
                                                    } else {
                                                        (entry.pageIndex + 1f) / entry.pageCount.coerceAtLeast(1)
                                                    }
                                                    LinearProgressIndicator(
                                                        progress = { progress.coerceIn(0f, 1f) },
                                                        modifier = Modifier.fillMaxWidth().height(2.dp),
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { onDeleteEntry(entry) },
                                                    modifier = Modifier.size(40.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = AppIcons.Delete,
                                                        contentDescription = "Delete history entry",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                }
                                                FilledTonalButton(
                                                    onClick = { onResumeEntry(entry) },
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                                    modifier = Modifier.height(36.dp),
                                                ) {
                                                    Text("Resume", maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (state.isLoadingMore && state.searchQuery.isBlank()) {
                                item(key = "loading_more", contentType = "loading_more") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear reading history?") },
            text = { Text("This removes all saved reading checkpoints. Cached images and settings stay intact.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearHistory()
                    },
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

// Pull-to-refresh only reacts to nested scroll, so full-screen empty/error states need a scrollable lane.
private const val REFRESH_INDICATOR_TIMEOUT_MS = 8_000L

@OptIn(ExperimentalMaterial3Api::class)
internal class ControlledPullToRefreshState(
    initialFraction: Float = 0f,
) : PullToRefreshState {
    private val anim = Animatable(initialFraction)
    private var dragFraction by mutableFloatStateOf(0f)
    private var dragging by mutableStateOf(false)

    override val distanceFraction: Float
        get() = if (dragging) dragFraction else anim.value

    override val isAnimating: Boolean
        get() = anim.isRunning

    fun updateDrag(fraction: Float) {
        dragging = true
        dragFraction = fraction
    }

    fun clearDragImmediately(): Float {
        val current = distanceFraction
        dragging = false
        dragFraction = 0f
        return current
    }

    suspend fun settleToThreshold(reduceMotion: Boolean) {
        if (dragging) {
            anim.snapTo(dragFraction)
            dragging = false
        }
        if (reduceMotion) {
            anim.snapTo(1f)
        } else {
            animateToThreshold()
        }
    }

    suspend fun settleToHidden(reduceMotion: Boolean) {
        if (dragging) {
            anim.snapTo(dragFraction)
            dragging = false
        }
        dragFraction = 0f
        if (reduceMotion) {
            anim.snapTo(0f)
        } else {
            animateToHidden()
        }
    }

    override suspend fun animateToThreshold() {
        anim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        )
    }

    override suspend fun animateToHidden() {
        anim.animateTo(
            targetValue = 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        )
    }

    override suspend fun snapTo(targetValue: Float) {
        dragging = false
        dragFraction = 0f
        anim.snapTo(targetValue)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberControlledPullToRefreshState(): ControlledPullToRefreshState =
    remember { ControlledPullToRefreshState() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullToRefreshHost(
    busy: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    pullState: ControlledPullToRefreshState = rememberControlledPullToRefreshState(),
    indicator: @Composable BoxScope.(isRefreshing: Boolean) -> Unit = { refreshing ->
        PullToRefreshDefaults.Indicator(
            state = pullState,
            isRefreshing = refreshing,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    },
    content: @Composable () -> Unit,
) {
    var pulled by remember { mutableStateOf(false) }
    val latestBusy by rememberUpdatedState(busy)
    val latestPulled by rememberUpdatedState(pulled)
    val latestReduceMotion by rememberUpdatedState(reduceMotion)
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val thresholdPx = remember(density) { with(density) { PullToRefreshDefaults.PositionalThreshold.toPx() } }

    // Owns raw pull distance directly so Desktop wheel scroll (which never dispatches onPreFling)
    // cannot leave M3's internal distancePulled/verticalOffset stuck > 0.
    val controller = remember(pullState, thresholdPx) {
        object {
            var touchPullAllowed = false
            var distancePulledPx = 0f

            fun adjustedOffsetPx(rawPx: Float): Float {
                val adjusted = rawPx * 0.5f
                if (adjusted <= thresholdPx) return adjusted
                val extra = ((adjusted / thresholdPx) - 1f).coerceIn(0f, 2f)
                val tension = extra - (extra * extra) / 4f
                return thresholdPx + thresholdPx * tension
            }

            fun releasePull() {
                if (distancePulledPx <= 0f) return
                val offsetPx = adjustedOffsetPx(distancePulledPx)
                distancePulledPx = 0f
                touchPullAllowed = false
                if (!latestPulled) {
                    if (offsetPx >= thresholdPx) {
                        pulled = true
                        latestOnRefresh()
                    } else {
                        scope.launch {
                            pullState.settleToHidden(latestReduceMotion)
                        }
                    }
                } else {
                    pullState.clearDragImmediately()
                }
            }
        }
    }

    val pullNestedScroll = remember(controller, pullState, thresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!controller.touchPullAllowed ||
                    latestPulled ||
                    pullState.isAnimating ||
                    source != NestedScrollSource.UserInput ||
                    available.y >= 0f ||
                    controller.distancePulledPx <= 0f
                ) {
                    return Offset.Zero
                }
                val newRaw = (controller.distancePulledPx + available.y).coerceAtLeast(0f)
                val consumedY = newRaw - controller.distancePulledPx
                controller.distancePulledPx = newRaw
                if (newRaw <= 0f) {
                    pullState.clearDragImmediately()
                } else {
                    pullState.updateDrag(controller.adjustedOffsetPx(newRaw) / thresholdPx)
                }
                return Offset(0f, consumedY)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!controller.touchPullAllowed ||
                    latestPulled ||
                    pullState.isAnimating ||
                    source != NestedScrollSource.UserInput ||
                    available.y <= 0f
                ) {
                    return Offset.Zero
                }
                val maxRaw = thresholdPx * 4f
                val newRaw = (controller.distancePulledPx + available.y).coerceAtMost(maxRaw)
                val consumedY = newRaw - controller.distancePulledPx
                controller.distancePulledPx = newRaw
                pullState.updateDrag(controller.adjustedOffsetPx(newRaw) / thresholdPx)
                return Offset(0f, consumedY)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                controller.releasePull()
                return Velocity.Zero
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            snapshotFlow { pulled }.first { it }
            controller.distancePulledPx = 0f
            pullState.settleToThreshold(latestReduceMotion)
            if (!latestBusy) delay(300L)
            if (latestBusy) {
                withTimeoutOrNull(REFRESH_INDICATOR_TIMEOUT_MS) {
                    snapshotFlow { latestBusy }.first { !it }
                }
            }
            controller.distancePulledPx = 0f
            pullState.settleToHidden(latestReduceMotion)
            pulled = false
        }
    }

    val showIndicator by remember(pullState) {
        derivedStateOf { pulled || pullState.distanceFraction > 0.001f }
    }

    Box(
        modifier = modifier
            .pointerInput(controller, pullState) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Scroll -> {
                                // Mouse wheel & trackpad scroll on Desktop never emit onPreFling;
                                // ignore them for pull-to-refresh so scrolling up never sticks an indicator.
                                controller.touchPullAllowed = false
                                if (!latestPulled && (controller.distancePulledPx > 0f || pullState.distanceFraction > 0f)) {
                                    controller.distancePulledPx = 0f
                                    val start = pullState.clearDragImmediately()
                                    if (start > 0f) {
                                        scope.launch {
                                            pullState.snapTo(start)
                                            pullState.settleToHidden(latestReduceMotion)
                                        }
                                    }
                                }
                            }

                            PointerEventType.Press -> {
                                controller.touchPullAllowed = event.changes.any { it.type == PointerType.Touch }
                            }

                            PointerEventType.Release, PointerEventType.Exit -> {
                                val anyTouchPressed = event.changes.any { it.pressed && it.type == PointerType.Touch }
                                if (!anyTouchPressed && controller.touchPullAllowed) {
                                    controller.touchPullAllowed = false
                                    if (controller.distancePulledPx > 0f) {
                                        scope.launch {
                                            withFrameNanos { }
                                            if (controller.distancePulledPx > 0f) {
                                                controller.releasePull()
                                            }
                                        }
                                    }
                                }
                            }

                            PointerEventType.Move -> {
                                if (controller.touchPullAllowed && event.changes.none { it.pressed }) {
                                    controller.touchPullAllowed = false
                                    if (controller.distancePulledPx > 0f) {
                                        controller.releasePull()
                                    }
                                }
                            }

                            else -> Unit
                        }
                    }
                }
            }
            .nestedScroll(pullNestedScroll),
    ) {
        content()
        if (showIndicator) {
            indicator(pulled)
        }
    }
}

@Composable
internal fun RefreshIconButton(
    isRefreshing: Boolean,
    onClick: () -> Unit,
    contentDescription: String = "Refresh",
    modifier: Modifier = Modifier.size(48.dp),
) {
    IconButton(
        onClick = onClick,
        enabled = !isRefreshing,
        modifier = modifier,
    ) {
        if (isRefreshing) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(20.dp)
                    .semantics { this.contentDescription = "$contentDescription in progress" },
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Icon(
                imageVector = AppIcons.Refresh,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun PullableCenterBox(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            Box(
                modifier = Modifier.fillParentMaxSize(),
                contentAlignment = Alignment.Center,
            ) { content() }
        }
    }
}

@Composable
private fun SideCoverThumb(
    coverUrl: String,
    title: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) {
    val platformContext = LocalPlatformContext.current
    val validCover = remember(coverUrl) { isValidHttpsImageUrl(coverUrl) }
    Box(
        modifier = modifier
            .aspectRatio(2f / 3f)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (validCover) {
            val request = remember(platformContext, coverUrl) {
                ImageRequest.Builder(platformContext)
                    .data(ImageUrls.resolve(coverUrl))
                    .scale(Scale.FILL)
                    .precision(Precision.INEXACT)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val monogram = remember(title) { title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "" }
            if (monogram.isNotEmpty()) {
                Text(
                    text = monogram,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSheet(
    sheetState: SettingsSheetUiState,
    notices: Flow<String>,
    settings: ReaderSettings,
    readerMode: ReaderMode,
    isAndroid: Boolean,
    supportsCustomDns: Boolean,
    onDismiss: () -> Unit,
    onAutoNextChange: (Boolean) -> Unit,
    onPrefetchChange: (Boolean) -> Unit,
    onAutoScrollSecondsChange: (Int) -> Unit,
    onAutoHideChange: (Boolean) -> Unit,
    onReduceMotionChange: (Boolean) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    onReaderModeChange: (ReaderMode) -> Unit,
    onImageScaleTypeChange: (ImageScaleType) -> Unit = {},
    onClearCaches: () -> Unit,
    onCacheEnabledChange: (Boolean) -> Unit = {},
    onMaxCacheSizeMbChange: (Int) -> Unit = {},
    onCacheOnUnmeteredOnlyChange: (Boolean) -> Unit = {},
    onClearCacheOnCloseChange: (Boolean) -> Unit = {},
    onOpenCacheManager: () -> Unit = {},
    onDnsEnabledChange: (Boolean) -> Unit = {},
    onDnsProviderChange: (DnsProvider) -> Unit = {},
    onDnsCustomEndpointsChange: (List<String>) -> Unit = {},
) {
    if (!sheetState.open) return
    val cacheFeedback = rememberNotice(notices)
    var confirmClearCache by remember { mutableStateOf(false) }

    val speedUnitLabel = when {
        !sheetState.showPerMangaMode -> "seconds per page or screen"
        readerMode == ReaderMode.WEBTOON -> "seconds per screen"
        else -> "seconds per page"
    }
    val focusManager = LocalFocusManager.current
    var speedInput by remember { mutableStateOf(settings.autoScrollSeconds.toString()) }
    var speedFieldFocused by remember { mutableStateOf(false) }
    var autoScrollSlider by remember(settings.autoScrollSeconds) {
        mutableFloatStateOf(
            settings.autoScrollSeconds.coerceIn(ReaderSettings.AUTO_SCROLL_MIN_SECONDS, 120).toFloat(),
        )
    }
    var maxCacheSlider by remember(settings.maxCacheSizeMb) {
        mutableFloatStateOf(
            settings.maxCacheSizeMb.coerceIn(ReaderSettings.MAX_CACHE_SIZE_MIN_MB, 2048).toFloat(),
        )
    }
    LaunchedEffect(settings.autoScrollSeconds) {
        val parsed = speedInput.toIntOrNull()
        if (parsed != settings.autoScrollSeconds) {
            speedInput = settings.autoScrollSeconds.toString()
        }
    }
    fun commitSpeedInput() {
        val parsed = speedInput.toIntOrNull()
        if (parsed != null) {
            val clamped = parsed.coerceIn(
                ReaderSettings.AUTO_SCROLL_MIN_SECONDS,
                ReaderSettings.AUTO_SCROLL_MAX_SECONDS,
            )
            speedInput = clamped.toString()
            if (clamped != settings.autoScrollSeconds) {
                onAutoScrollSecondsChange(clamped)
            }
        } else {
            speedInput = settings.autoScrollSeconds.toString()
        }
    }

    var dnsEndpointsInput by remember { mutableStateOf(settings.dnsCustomEndpoints.joinToString("\n")) }
    var dnsEndpointsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(settings.dnsCustomEndpoints) {
        if (parseDnsEndpoints(dnsEndpointsInput) != settings.dnsCustomEndpoints) {
            dnsEndpointsInput = settings.dnsCustomEndpoints.joinToString("\n")
        }
    }
    fun commitDnsEndpointsInput() {
        val parsed = parseDnsEndpoints(dnsEndpointsInput)
        dnsEndpointsInput = parsed.joinToString("\n")
        if (parsed != settings.dnsCustomEndpoints) {
            onDnsCustomEndpointsChange(parsed)
        }
    }

    var cacheSizeInput by remember { mutableStateOf(settings.maxCacheSizeMb.toString()) }
    var cacheSizeFocused by remember { mutableStateOf(false) }
    LaunchedEffect(settings.maxCacheSizeMb) {
        val parsed = cacheSizeInput.toIntOrNull()
        if (parsed != settings.maxCacheSizeMb) {
            cacheSizeInput = settings.maxCacheSizeMb.toString()
        }
    }
    fun commitCacheSizeInput() {
        val parsed = cacheSizeInput.toIntOrNull()
        if (parsed != null) {
            val clamped = parsed.coerceIn(
                ReaderSettings.MAX_CACHE_SIZE_MIN_MB,
                ReaderSettings.MAX_CACHE_SIZE_MAX_MB,
            )
            cacheSizeInput = clamped.toString()
            if (clamped != settings.maxCacheSizeMb) {
                onMaxCacheSizeMbChange(clamped)
            }
        } else {
            cacheSizeInput = settings.maxCacheSizeMb.toString()
        }
    }


    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Settings", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                        Text("Done")
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }

            if (sheetState.showPerMangaMode) {
                item(key = "reading_mode", contentType = "reading_mode") {
                    Surface(
                        tonalElevation = 1.dp,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                    SettingsSectionHeader("Reading Mode")
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (mode in ReaderMode.entries) {
                            FilterChip(
                                selected = readerMode == mode,
                                onClick = { onReaderModeChange(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.height(48.dp),
                            )
                        }
                    }
                        }
                    }
                }
            }

            item(key = "reading", contentType = "reading") {
                Surface(
                    tonalElevation = 1.dp,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                SettingsSectionHeader("Reading")
                SettingToggleRow(
                    "Auto-next chapter",
                    "Advance automatically when a chapter ends",
                    settings.autoNext,
                    onAutoNextChange
                )
                Spacer(Modifier.height(4.dp))
                Text("Auto-scroll speed", style = MaterialTheme.typography.bodyLarge)
                val speedSuffix =
                    if (settings.autoScrollSeconds !in ReaderSettings.AUTO_SCROLL_CHOICES) " (Custom)" else ""
                Text(
                    text = "${settings.autoScrollSeconds} $speedUnitLabel$speedSuffix",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (choice in ReaderSettings.AUTO_SCROLL_CHOICES) {
                        FilterChip(
                            selected = settings.autoScrollSeconds == choice,
                            onClick = { onAutoScrollSecondsChange(choice) },
                            label = { Text("${choice}s") },
                            modifier = Modifier.height(48.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                val parsedInput = speedInput.toIntOrNull()
                val speedInputError = speedInput.isNotEmpty() &&
                        (parsedInput == null || parsedInput !in ReaderSettings.AUTO_SCROLL_MIN_SECONDS..ReaderSettings.AUTO_SCROLL_MAX_SECONDS)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            onAutoScrollSecondsChange(
                                (settings.autoScrollSeconds - 1).coerceAtLeast(ReaderSettings.AUTO_SCROLL_MIN_SECONDS),
                            )
                        },
                        enabled = settings.autoScrollSeconds > ReaderSettings.AUTO_SCROLL_MIN_SECONDS,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Decrease auto-scroll seconds" },
                    ) {
                        Text("-")
                    }
                    Slider(
                        value = autoScrollSlider,
                        onValueChange = { autoScrollSlider = it },
                        onValueChangeFinished = {
                            val next = autoScrollSlider.roundToInt()
                                .coerceIn(ReaderSettings.AUTO_SCROLL_MIN_SECONDS, 120)
                            autoScrollSlider = next.toFloat()
                            if (next != settings.autoScrollSeconds) {
                                onAutoScrollSecondsChange(next)
                            }
                        },
                        valueRange = 1f..120f,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            onAutoScrollSecondsChange(
                                (settings.autoScrollSeconds + 1).coerceAtMost(ReaderSettings.AUTO_SCROLL_MAX_SECONDS),
                            )
                        },
                        enabled = settings.autoScrollSeconds < ReaderSettings.AUTO_SCROLL_MAX_SECONDS,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Increase auto-scroll seconds" },
                    ) {
                        Text("+")
                    }
                    OutlinedTextField(
                        value = speedInput,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }
                            speedInput = digits
                            val parsed = digits.toIntOrNull()
                            if (parsed != null && parsed in ReaderSettings.AUTO_SCROLL_MIN_SECONDS..ReaderSettings.AUTO_SCROLL_MAX_SECONDS) {
                                if (parsed != settings.autoScrollSeconds) {
                                    onAutoScrollSecondsChange(parsed)
                                }
                            }
                        },
                        singleLine = true,
                        isError = speedInputError,
                        suffix = { Text("s") },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                commitSpeedInput()
                                focusManager.clearFocus()
                            },
                        ),
                        modifier = Modifier
                            .width(84.dp)
                            .onFocusChanged { focusState ->
                                if (speedFieldFocused && !focusState.isFocused) {
                                    commitSpeedInput()
                                }
                                speedFieldFocused = focusState.isFocused
                            }
                            .semantics { contentDescription = "Custom auto-scroll seconds" },
                    )
                }
                if (speedInputError) {
                    Text(
                        text = "Enter ${ReaderSettings.AUTO_SCROLL_MIN_SECONDS}–${ReaderSettings.AUTO_SCROLL_MAX_SECONDS}s",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                    }
                }
            }

            item(key = "display_motion", contentType = "display_motion") {
                Surface(
                    tonalElevation = 1.dp,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                SettingsSectionHeader("Display & Motion")
                SettingToggleRow(
                    "Auto-hide controls",
                    "Hide reader bars during reading",
                    settings.autoHideControls,
                    onAutoHideChange
                )
                SettingToggleRow(
                    "Fullscreen",
                    "Hide system bars or window chrome while reading",
                    settings.fullscreen,
                    onFullscreenChange
                )
                SettingToggleRow(
                    "Reduce motion",
                    "Disable transition and chrome animations",
                    settings.reduceMotion,
                    onReduceMotionChange
                )
                if (isAndroid) {
                    SettingToggleRow(
                        "Keep screen on",
                        "Keep display awake while reading",
                        settings.keepScreenOn,
                        onKeepScreenOnChange
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text("Page fit", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "How paged pages fill the screen",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (type in ImageScaleType.entries) {
                        FilterChip(
                            selected = settings.imageScaleType == type,
                            onClick = { onImageScaleTypeChange(type) },
                            label = { Text(type.label) },
                            modifier = Modifier.height(48.dp),
                        )
                    }
                }
                    }
                }
            }

            item(key = "storage_network", contentType = "storage_network") {
                Surface(
                    tonalElevation = 1.dp,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                SettingsSectionHeader("Storage & Network")
                SettingToggleRow(
                    "Prefetch",
                    "Warm upcoming pages and next chapter",
                    settings.prefetch,
                    onPrefetchChange
                )
                SettingToggleRow(
                    "Auto-cache",
                    "Automatically cache read pages, covers, and API data on disk",
                    settings.cacheEnabled,
                    onCacheEnabledChange
                )
                SettingToggleRow(
                    "Auto-cache on Wi-Fi only",
                    "Write temporary disk cache only on unmetered networks; saved chapters still download",
                    settings.cacheOnUnmeteredOnly,
                    onCacheOnUnmeteredOnlyChange,
                )
                SettingToggleRow(
                    "Clear auto-cache on close",
                    "Clear temporary pages, covers, and API cache on exit; keep saved chapters",
                    settings.clearCacheOnClose,
                    onClearCacheOnCloseChange,
                )
                Spacer(Modifier.height(4.dp))
                Text("Max auto-cache size", style = MaterialTheme.typography.bodyLarge)
                val cacheSizeSuffix =
                    if (settings.maxCacheSizeMb !in ReaderSettings.MAX_CACHE_SIZE_CHOICES) " (Custom)" else ""
                Text(
                    text = "${settings.maxCacheSizeMb} MB$cacheSizeSuffix · Temporary cache limit (saved chapters excluded)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (choice in ReaderSettings.MAX_CACHE_SIZE_CHOICES) {
                        FilterChip(
                            selected = settings.maxCacheSizeMb == choice,
                            onClick = { onMaxCacheSizeMbChange(choice) },
                            label = { Text("$choice MB") },
                            modifier = Modifier.height(48.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                val parsedCacheInput = cacheSizeInput.toIntOrNull()
                val cacheSizeInputError = cacheSizeInput.isNotEmpty() &&
                        (parsedCacheInput == null || parsedCacheInput !in ReaderSettings.MAX_CACHE_SIZE_MIN_MB..ReaderSettings.MAX_CACHE_SIZE_MAX_MB)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            onMaxCacheSizeMbChange(
                                (settings.maxCacheSizeMb - 32).coerceAtLeast(ReaderSettings.MAX_CACHE_SIZE_MIN_MB),
                            )
                        },
                        enabled = settings.maxCacheSizeMb > ReaderSettings.MAX_CACHE_SIZE_MIN_MB,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Decrease max cache size" },
                    ) {
                        Text("-")
                    }
                    Slider(
                        value = maxCacheSlider,
                        onValueChange = { maxCacheSlider = it },
                        onValueChangeFinished = {
                            val next = maxCacheSlider.roundToInt()
                                .coerceIn(ReaderSettings.MAX_CACHE_SIZE_MIN_MB, 2048)
                            maxCacheSlider = next.toFloat()
                            if (next != settings.maxCacheSizeMb) {
                                onMaxCacheSizeMbChange(next)
                            }
                        },
                        valueRange = ReaderSettings.MAX_CACHE_SIZE_MIN_MB.toFloat()..2048f,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            onMaxCacheSizeMbChange(
                                (settings.maxCacheSizeMb + 32).coerceAtMost(ReaderSettings.MAX_CACHE_SIZE_MAX_MB),
                            )
                        },
                        enabled = settings.maxCacheSizeMb < ReaderSettings.MAX_CACHE_SIZE_MAX_MB,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Increase max cache size" },
                    ) {
                        Text("+")
                    }
                    OutlinedTextField(
                        value = cacheSizeInput,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }
                            cacheSizeInput = digits
                            val parsed = digits.toIntOrNull()
                            if (parsed != null && parsed in ReaderSettings.MAX_CACHE_SIZE_MIN_MB..ReaderSettings.MAX_CACHE_SIZE_MAX_MB) {
                                if (parsed != settings.maxCacheSizeMb) {
                                    onMaxCacheSizeMbChange(parsed)
                                }
                            }
                        },
                        singleLine = true,
                        isError = cacheSizeInputError,
                        suffix = { Text("MB") },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                commitCacheSizeInput()
                                focusManager.clearFocus()
                            },
                        ),
                        modifier = Modifier
                            .width(96.dp)
                            .onFocusChanged { focusState ->
                                if (cacheSizeFocused && !focusState.isFocused) {
                                    commitCacheSizeInput()
                                }
                                cacheSizeFocused = focusState.isFocused
                            }
                            .semantics { contentDescription = "Custom max cache size in MB" },
                    )
                }
                if (cacheSizeInputError) {
                    Text(
                        text = "Enter ${ReaderSettings.MAX_CACHE_SIZE_MIN_MB}–${ReaderSettings.MAX_CACHE_SIZE_MAX_MB} MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable(onClick = onOpenCacheManager)
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Manage storage & cache", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = sheetState.cacheSizeBytes?.let { formatBytes(it) }
                                ?: "Inspect saved chapters, auto-cached pages, covers, and API cache",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenCacheManager,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.Storage,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Manage")
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Clear auto-cache", style = MaterialTheme.typography.bodyLarge)
                        val sizeText = sheetState.cacheSizeBytes?.let {
                            "Total on disk: ${formatBytes(it)} · Keeps saved chapters"
                        } ?: "Calculating cache size…"
                        Text(
                            text = sizeText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = { confirmClearCache = true },
                        enabled = !sheetState.clearingCache,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(if (sheetState.clearingCache) "Clearing…" else "Clear cache")
                    }
                }
                cacheFeedback?.let { feedback ->
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                    }
                }
            }

            if (supportsCustomDns) {
                item(key = "dns", contentType = "dns") {
                    Surface(
                        tonalElevation = 1.dp,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            SettingsSectionHeader("DNS")
                            SettingToggleRow(
                                "Custom DNS (DoH)",
                                "Resolve the API and image hosts over HTTPS DNS instead of the device resolver",
                                settings.dnsEnabled,
                                onDnsEnabledChange,
                            )
                            if (settings.dnsEnabled) {
                                Spacer(Modifier.height(4.dp))
                                Text("Provider", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = "Cloudflare endpoints are IP literals, so they work even when the device resolver is broken; every provider falls back to the device resolver when unreachable",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    for (provider in DnsProvider.entries) {
                                        FilterChip(
                                            selected = settings.dnsProvider == provider,
                                            onClick = { onDnsProviderChange(provider) },
                                            label = { Text(provider.label) },
                                            modifier = Modifier.height(48.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                if (settings.dnsProvider == DnsProvider.CUSTOM) {
                                    val currentInput = rememberUpdatedState(dnsEndpointsInput)
                                    val savedEndpoints = rememberUpdatedState(settings.dnsCustomEndpoints)
                                    val saveEndpoints = rememberUpdatedState(onDnsCustomEndpointsChange)
                                    // Closing the sheet, switching provider, or toggling DNS off while the
                                    // field is focused must still keep what the user typed.
                                    DisposableEffect(Unit) {
                                        onDispose {
                                            val parsed = parseDnsEndpoints(currentInput.value)
                                            if (parsed != savedEndpoints.value) saveEndpoints.value(parsed)
                                        }
                                    }
                                    OutlinedTextField(
                                        value = dnsEndpointsInput,
                                        onValueChange = { dnsEndpointsInput = it },
                                        label = { Text("DoH endpoints") },
                                        placeholder = { Text("https://dns.example/dns-query") },
                                        minLines = 2,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Uri,
                                            imeAction = ImeAction.Done,
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                commitDnsEndpointsInput()
                                                focusManager.clearFocus()
                                            },
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { focusState ->
                                                if (dnsEndpointsFocused && !focusState.isFocused) {
                                                    commitDnsEndpointsInput()
                                                }
                                                dnsEndpointsFocused = focusState.isFocused
                                            }
                                            .semantics { contentDescription = "Custom DoH endpoints" },
                                    )
                                    Text(
                                        text = "One URL per line, https only, up to $MAX_DNS_ENDPOINTS. Must answer Google/Cloudflare-style JSON DNS.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                } else {
                                    Text(
                                        text = settings.dnsProvider.endpoints.joinToString("\n"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("Clear auto-cache?") },
            text = { Text("Removes auto-cached chapter pages, covers, and API responses. Saved offline chapters, reading history, and settings stay intact.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearCache = false
                        onClearCaches()
                    },
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MinimalHeaderBar(
    title: String,
    reduceMotion: Boolean,
    isLoadingBarVisible: Boolean = false,
    onBack: (() -> Unit)?,
    searchExpanded: Boolean = false,
    searchQuery: String = "",
    searchPlaceholder: String = "Search…",
    onSearchExpandedChange: ((Boolean) -> Unit)? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    onSearchSubmit: (() -> Unit)? = null,
    actions: @Composable () -> Unit,
) {
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 1.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            AnimatedContent(
                targetState = searchExpanded && onSearchExpandedChange != null && onSearchQueryChange != null,
                transitionSpec = {
                    if (reduceMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(
                            spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ) togetherWith
                                fadeOut(tween(120))
                    }
                },
                label = "header_search_transition",
            ) { isSearching ->
                if (isSearching) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { onSearchExpandedChange?.invoke(false) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                AppIcons.ArrowBack,
                                contentDescription = "Close search",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = searchPlaceholder,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { onSearchQueryChange?.invoke(it) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { onSearchSubmit?.invoke() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                            onSearchExpandedChange?.invoke(false)
                                            true
                                        } else false
                                    },
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchQueryChange?.invoke("") },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    AppIcons.Close,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onBack != null) {
                            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    AppIcons.ArrowBack,
                                    contentDescription = "Back",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        } else {
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(0.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            actions()
                        }
                    }
                }
            }
            if (isLoadingBarVisible) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun DetailsSelectionTopBar(
    selectedCount: Int,
    wide: Boolean,
    supportsLocalDisk: Boolean,
    hasDownloadableSelection: Boolean,
    isLoadingBarVisible: Boolean,
    onExit: () -> Unit,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    onDownloadSelected: () -> Unit,
    onSelectAll: () -> Unit,
    onSelectAllUnread: () -> Unit,
    onClearSelection: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val hasSelection = selectedCount > 0
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onExit, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = "Exit selection",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = "$selectedCount selected",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                if (wide) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TextButton(
                            onClick = onSelectAll,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("All")
                        }
                        TextButton(
                            onClick = onSelectAllUnread,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Unread")
                        }
                        TextButton(
                            onClick = onMarkRead,
                            enabled = hasSelection,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Mark read")
                        }
                        TextButton(
                            onClick = onMarkUnread,
                            enabled = hasSelection,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Mark unread")
                        }
                        if (supportsLocalDisk) {
                            TextButton(
                                onClick = onDownloadSelected,
                                enabled = hasDownloadableSelection,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("Download")
                            }
                        }
                        TextButton(
                            onClick = onExit,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Done")
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        IconButton(
                            onClick = onMarkRead,
                            enabled = hasSelection,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.CheckCircle,
                                contentDescription = "Mark selected read",
                            )
                        }
                        IconButton(
                            onClick = onMarkUnread,
                            enabled = hasSelection,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.MarkUnread,
                                contentDescription = "Mark selected unread",
                            )
                        }
                        if (supportsLocalDisk) {
                            IconButton(
                                onClick = onDownloadSelected,
                                enabled = hasDownloadableSelection,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = AppIcons.Download,
                                    contentDescription = "Download selected",
                                )
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = AppIcons.MoreVert,
                                    contentDescription = "Selection options",
                                )
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Select all") },
                                    onClick = {
                                        menuExpanded = false
                                        onSelectAll()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Select all unread") },
                                    onClick = {
                                        menuExpanded = false
                                        onSelectAllUnread()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Clear selection") },
                                    enabled = hasSelection,
                                    onClick = {
                                        menuExpanded = false
                                        onClearSelection()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Done") },
                                    onClick = {
                                        menuExpanded = false
                                        onExit()
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (isLoadingBarVisible) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.BottomCenter),
                )
            }
        }
    }
}
