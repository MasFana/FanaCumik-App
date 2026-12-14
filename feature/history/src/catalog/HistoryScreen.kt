package com.masfana.fanacumik.catalog

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.masfana.fanacumik.app.AppIcons
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.Source
import com.masfana.fanacumik.design.FanaConfirmDialog
import com.masfana.fanacumik.design.FanaLabelChip
import com.masfana.fanacumik.design.FanaSkeleton
import com.masfana.fanacumik.design.FanaSkeletonText
import com.masfana.fanacumik.design.FanaStatusMessage
import com.masfana.fanacumik.design.FanaTheme
import com.masfana.fanacumik.design.HeaderIconButton
import com.masfana.fanacumik.design.MinimalHeaderBar
import com.masfana.fanacumik.design.PullToRefreshHost
import com.masfana.fanacumik.design.PullableCenterBox
import com.masfana.fanacumik.design.RefreshIconButton
import com.masfana.fanacumik.design.rememberSkeletonPulse
import com.masfana.fanacumik.platform.currentTimeMillis
import com.masfana.fanacumik.vm.HistoryUiState
import kotlinx.coroutines.flow.distinctUntilChanged

// The history row's measurements, shared by the real row and its placeholder so the two cannot drift apart.
private val HistoryRowMinHeight = 84.dp
private val HistoryRowPaddingH = 16.dp
private val HistoryRowPaddingV = 10.dp
private val HistoryRowSpacing = 14.dp
private val HistoryCoverWidth = 48.dp
private val HistoryCoverHeight = 72.dp
private val HistoryTextSpacing = 4.dp
private val HistoryChipHeight = 20.dp
private val HistoryProgressHeight = 2.dp
private val HistoryResumeHeight = 36.dp

// The bucket header the loaded list leads with, and the gap between its items.
private val HistoryListSpacing = 8.dp
private val HistoryBucketHeaderPaddingTop = 8.dp
private val HistoryBucketHeaderPaddingBottom = 4.dp

/** The shape a history row draws: a 48 dp cover, the title block, and the Resume button. */
@Composable
private fun HistorySkeletonRow(pulse: () -> Float) {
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
                .defaultMinSize(minHeight = HistoryRowMinHeight)
                .padding(horizontal = HistoryRowPaddingH, vertical = HistoryRowPaddingV),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HistoryRowSpacing),
        ) {
            FanaSkeleton(modifier = Modifier.width(HistoryCoverWidth).height(HistoryCoverHeight), pulse = pulse)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HistoryTextSpacing)) {
                FanaSkeletonText(
                    style = MaterialTheme.typography.titleSmall,
                    pulse = pulse,
                    widthFraction = 0.7f,
                )
                FanaSkeletonText(
                    style = MaterialTheme.typography.bodySmall,
                    pulse = pulse,
                    widthFraction = 0.45f,
                )
                FanaSkeleton(
                    modifier = Modifier.fillMaxWidth(0.35f).height(HistoryChipHeight),
                    pulse = pulse,
                    shape = RoundedCornerShape(FanaTheme.radii.chip),
                )
                FanaSkeleton(modifier = Modifier.fillMaxWidth().height(HistoryProgressHeight), pulse = pulse)
            }
            FanaSkeleton(
                modifier = Modifier.width(76.dp).height(HistoryResumeHeight),
                pulse = pulse,
                shape = ButtonDefaults.shape,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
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

    val searchQuery by rememberUpdatedState(state.searchQuery)
    // Lowercased titles are rebuilt only when the list changes; a keystroke just rescans them.
    val searchEntries = remember(state.items) {
        state.items.map { Triple(it, it.mangaTitle.lowercase(), it.chapterTitle.lowercase()) }
    }
    val filteredItems by remember(searchEntries) {
        derivedStateOf {
            val q = searchQuery.trim().lowercase()
            if (q.isEmpty()) {
                searchEntries.map { it.first }
            } else {
                searchEntries.filter { (_, title, chapter) -> title.contains(q) || chapter.contains(q) }
                    .map { it.first }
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
                isLoadingBarVisible = state.isLoading || state.isRefreshing || state.isSyncingChapters,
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
                    HeaderIconButton(
                        icon = AppIcons.Search,
                        contentDescription = "Search history",
                        onClick = { onSearchExpandChange(true) },
                    )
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
                val loadingFirstPage = state.isLoading && state.items.isEmpty()
                Crossfade(
                    targetState = loadingFirstPage,
                    animationSpec = if (reduceMotion) tween(0) else tween(durationMillis = 180),
                    label = "history_loading",
                ) { loading ->
                    if (loading) {
                        val skeletonPulse = rememberSkeletonPulse(reduceMotion)
                        PullableCenterBox(modifier = Modifier.fillMaxSize(), alignment = Alignment.TopCenter) {
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 760.dp)
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(HistoryListSpacing),
                            ) {
                                // Same box and padding as the loaded list's bucket header.
                                Column(
                                    modifier = Modifier.padding(
                                        top = HistoryBucketHeaderPaddingTop,
                                        bottom = HistoryBucketHeaderPaddingBottom,
                                    ),
                                ) {
                                    FanaSkeletonText(
                                        style = MaterialTheme.typography.labelMedium,
                                        pulse = skeletonPulse,
                                        widthFraction = 0.3f,
                                    )
                                }
                                repeat(6) { HistorySkeletonRow(pulse = skeletonPulse) }
                            }
                        }
                    } else {
                        when {
                            state.error != null && state.items.isEmpty() -> {
                                PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                                    FanaStatusMessage(state.error, actionLabel = "Retry", onAction = onRetry)
                                }
                            }

                            state.items.isEmpty() -> {
                                PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                                    FanaStatusMessage(
                                        "Chapters you read will appear here",
                                        textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            filteredItems.isEmpty() -> {
                                PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                                    FanaStatusMessage(
                                        "No history matching \"${state.searchQuery.trim()}\"",
                                        textColor = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                    verticalArrangement = Arrangement.spacedBy(HistoryListSpacing),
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
                                                    .padding(top = HistoryBucketHeaderPaddingTop, bottom = HistoryBucketHeaderPaddingBottom)
                                                    .semantics { heading() },
                                            )
                                        }
                                        items(
                                            items = entries,
                                            key = { "${it.sourceId}|${it.mangaId}|${it.chapterId}" },
                                            contentType = { "history_entry" },
                                        ) { entry ->
                                            val sourceName = sourceNames[entry.sourceId] ?: entry.sourceId
                                            val chapterProgress = remember(entry) { formatHistoryChapterProgress(entry) }
                                            val relativeTime = remember(entry.updatedAtMs, nowMs) {
                                                formatRelativeTime(entry.updatedAtMs, nowMs)
                                            }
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
                                                            .defaultMinSize(minHeight = HistoryRowMinHeight)
                                                            .clickable { onOpenEntry(entry) }
                                                            .focusable()
                                                            // The delete button is gone; a screen reader still gets the action.
                                                            .semantics {
                                                                customActions = listOf(
                                                                    CustomAccessibilityAction("Delete history entry") {
                                                                        onDeleteEntry(entry)
                                                                        true
                                                                    },
                                                                )
                                                            }
                                                            .padding(horizontal = HistoryRowPaddingH, vertical = HistoryRowPaddingV),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(HistoryRowSpacing),
                                                    ) {
                                                        SideCoverThumb(
                                                            coverUrl = entry.coverUrl,
                                                            title = entry.mangaTitle,
                                                            imageLoader = imageLoader,
                                                            modifier = Modifier.width(HistoryCoverWidth),
                                                        )
                                                        Column(
                                                            modifier = Modifier.weight(1f),
                                                            verticalArrangement = Arrangement.spacedBy(HistoryTextSpacing),
                                                        ) {
                                                            Text(
                                                                text = entry.mangaTitle,
                                                                style = MaterialTheme.typography.titleSmall,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            Text(
                                                                text = chapterProgress,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            Row(
                                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                            ) {
                                                                FanaLabelChip(sourceName)
                                                                Text(
                                                                    text = relativeTime,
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
                                                                modifier = Modifier.fillMaxWidth().height(HistoryProgressHeight),
                                                            )
                                                        }
                                                        FilledTonalButton(
                                                            onClick = { onResumeEntry(entry) },
                                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                                            modifier = Modifier.height(HistoryResumeHeight),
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
        }
    }

    if (confirmClear) {
        FanaConfirmDialog(
            title = "Clear reading history?",
            message = "This removes all saved reading checkpoints. Cached images and settings stay intact.",
            confirmLabel = "Clear",
            onDismiss = { confirmClear = false },
            onConfirm = onClearHistory,
        )
    }
}
