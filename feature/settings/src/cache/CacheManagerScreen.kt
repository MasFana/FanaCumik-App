package com.masfana.fanacumik.cache

import androidx.compose.foundation.background
import com.masfana.fanacumik.app.rememberNotice
import kotlinx.coroutines.flow.Flow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy as CoilCachePolicy
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import com.masfana.fanacumik.app.AppIcons
import com.masfana.fanacumik.design.FanaConfirmDialog
import com.masfana.fanacumik.design.FanaStatusMessage
import com.masfana.fanacumik.design.FanaTheme
import com.masfana.fanacumik.design.PullToRefreshHost
import com.masfana.fanacumik.design.PullableCenterBox
import com.masfana.fanacumik.design.RefreshIconButton
import com.masfana.fanacumik.catalog.formatBytes
import com.masfana.fanacumik.catalog.formatChapterNumber
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.ImageUrls
import com.masfana.fanacumik.data.Source
import com.masfana.fanacumik.data.isValidHttpsImageUrl
import com.masfana.fanacumik.reader.ReaderLiveTileStats
import com.masfana.fanacumik.vm.CacheManagerUiState

private enum class CacheManagerTab(val label: String) {
    SERIES("Series"),
    OTHER("Covers & API"),
}

private sealed interface PendingCacheDelete {
    data object ClearAutoCaches : PendingCacheDelete
    data object ClearLocalChapters : PendingCacheDelete
    data object ClearAllCaches : PendingCacheDelete
    data class Series(val series: CachedSeriesGroup) : PendingCacheDelete
    data class Chapter(val series: CachedSeriesGroup, val chapter: CachedChapterGroup) : PendingCacheDelete
    data class Image(
        val series: CachedSeriesGroup,
        val chapter: CachedChapterGroup,
        val image: CachedImageEntry,
    ) : PendingCacheDelete

    data class OtherCategory(val category: OtherCacheCategory) : PendingCacheDelete
    data class OtherEntry(val entry: CachedOtherEntry) : PendingCacheDelete
}

private data class PreviewImageTarget(
    val series: CachedSeriesGroup,
    val chapter: CachedChapterGroup,
    val image: CachedImageEntry,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CacheManagerScreen(
    state: CacheManagerUiState,
    notices: Flow<String>,
    sources: List<Source>,
    imageLoader: ImageLoader,
    liveTiles: ReaderLiveTileStats,
    reduceMotion: Boolean,
    resolveLocalUri: (relPath: String) -> String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenCachedChapter: (CachedSeriesGroup, CachedChapterGroup, startPageIndex: Int) -> Unit,
    onDeleteSeries: (CachedSeriesGroup) -> Unit,
    onDeleteChapter: (CachedSeriesGroup, CachedChapterGroup) -> Unit,
    onDeleteImage: (CachedSeriesGroup, CachedChapterGroup, CachedImageEntry) -> Unit,
    onDeleteOtherCategory: (OtherCacheCategory) -> Unit,
    onDeleteOtherEntry: (CachedOtherEntry) -> Unit,
    onClearAutoCaches: () -> Unit,
    onClearLocalChapters: () -> Unit,
    onClearAllCaches: () -> Unit,
    onCleanDangling: () -> Unit = {},
    onSyncSeries: (CachedSeriesGroup) -> Unit = {},
) {
    val notice = rememberNotice(notices)
    var selectedTab by remember { mutableStateOf(CacheManagerTab.SERIES) }
    var searchQuery by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<PendingCacheDelete?>(null) }
    var previewTarget by remember { mutableStateOf<PreviewImageTarget?>(null) }
    val expandedSeries = remember { mutableStateMapOf<String, Boolean>() }
    val expandedChapters = remember { mutableStateMapOf<String, Boolean>() }
    val expandedOtherCategories = remember { mutableStateMapOf<OtherCacheCategory, Boolean>() }
    val sourceNameById = remember(sources) { sources.associate { it.id to it.name } }

    val snapshot = state.snapshot
    val isBusy = state.workingKey != null

    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        topBar = {
            CacheManagerTopBar(
                isRefreshing = state.isLoading || isBusy,
                searchExpanded = searchExpanded,
                searchQuery = searchQuery,
                onSearchExpandedChange = { expanded ->
                    searchExpanded = expanded
                    if (!expanded) searchQuery = ""
                },
                onSearchQueryChange = { searchQuery = it },
                onSearchSubmit = {},
                onBack = onBack,
                onRefresh = onRefresh,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // Top bar carries the hairline loading bar so toggling it never shifts layout.
            notice?.let { feedback ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            PullToRefreshHost(
                busy = state.isLoading,
                onRefresh = onRefresh,
                reduceMotion = reduceMotion,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    snapshot == null && state.isLoading -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            FanaStatusMessage("Inspecting cache…", loading = true)
                        }
                    }

                    snapshot == null -> {
                        PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                            FanaStatusMessage(
                                text = "Unable to inspect cache",
                                modifier = Modifier.padding(24.dp),
                                actionLabel = "Retry",
                                onAction = onRefresh,
                            )
                        }
                    }

                    else -> {
                        val filteredSeries = remember(snapshot.seriesGroups, searchQuery, sourceNameById) {
                            val q = searchQuery.trim()
                            if (q.isEmpty()) {
                                snapshot.seriesGroups
                            } else {
                                snapshot.seriesGroups.filter { series ->
                                    val sourceName = sourceNameById[series.sourceId] ?: series.sourceId
                                    series.title.contains(q, ignoreCase = true) ||
                                        series.mangaId.contains(q, ignoreCase = true) ||
                                        sourceName.contains(q, ignoreCase = true)
                                }
                            }
                        }
                        val otherByCategory = remember(snapshot.otherEntries) {
                            snapshot.otherEntries.groupBy { it.category }
                        }

                        LazyColumn(
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.widthIn(max = 880.dp).fillMaxSize(),
                                ) {
                                    item(key = "storage_summary", contentType = "storage_summary") {
                                        StorageSummaryCard(
                                            snapshot = snapshot,
                                            liveTiles = liveTiles,
                                            isBusy = isBusy,
                                            onClearAutoCaches = { pendingDelete = PendingCacheDelete.ClearAutoCaches },
                                            onClearLocalChapters = { pendingDelete = PendingCacheDelete.ClearLocalChapters },
                                            onClearAllCaches = { pendingDelete = PendingCacheDelete.ClearAllCaches },
                                            onCleanDangling = onCleanDangling,
                                        )
                                    }

                                    item(key = "filter_tabs", contentType = "filter_tabs") {
                                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                            CacheManagerTab.entries.forEachIndexed { idx, tab ->
                                                val count = when (tab) {
                                                    CacheManagerTab.SERIES -> snapshot.seriesGroups.size
                                                    CacheManagerTab.OTHER -> snapshot.otherEntries.size
                                                }
                                                SegmentedButton(
                                                    selected = selectedTab == tab,
                                                    onClick = { selectedTab = tab },
                                                    shape = SegmentedButtonDefaults.itemShape(
                                                        index = idx,
                                                        count = CacheManagerTab.entries.size,
                                                    ),
                                                    label = {
                                                        Text(
                                                            text = "${tab.label} ($count)",
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                    }

                                    when (selectedTab) {
                                        CacheManagerTab.SERIES -> {

                                            if (filteredSeries.isEmpty()) {
                                                item(key = "empty_series", contentType = "empty") {
                                                    EmptyCacheSectionCard(
                                                        message = if (snapshot.seriesGroups.isEmpty()) {
                                                            "No cached or downloaded series yet."
                                                        } else {
                                                            "No series match \"$searchQuery\"."
                                                        },
                                                    )
                                                }
                                            } else {
                                                filteredSeries.forEach { series ->
                                                    val seriesKey = "${series.sourceId}|${series.mangaId}"
                                                    item(
                                                        key = "series|$seriesKey",
                                                        contentType = "series_header",
                                                    ) {
                                                        val isExpanded = expandedSeries[seriesKey] == true
                                                        val sourceName = sourceNameById[series.sourceId] ?: series.sourceId
                                                        val isSyncing = state.workingKey == "sync_series|$seriesKey"
                                                        // Chapter rows live inside the header item: the list builder then
                                                        // reads no expansion state, so a toggle re-runs only this item.
                                                        // Shortcut: an expanded series composes all its chapters at once.
                                                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                                            CachedSeriesHeaderCard(
                                                                series = series,
                                                                sourceName = sourceName,
                                                                imageLoader = imageLoader,
                                                                expanded = isExpanded,
                                                                isBusy = isBusy,
                                                                isSyncing = isSyncing,
                                                                onToggleExpand = {
                                                                    expandedSeries[seriesKey] = !(expandedSeries[seriesKey] == true)
                                                                },
                                                                onDeleteSeries = {
                                                                    pendingDelete = PendingCacheDelete.Series(series)
                                                                },
                                                                onSyncSeries = { onSyncSeries(series) },
                                                            )
                                                            if (isExpanded) {
                                                                if (series.chapters.isEmpty()) {
                                                                    Surface(
                                                                        tonalElevation = 1.dp,
                                                                        shape = MaterialTheme.shapes.small,
                                                                        modifier = Modifier
                                                                            .fillMaxWidth()
                                                                            .padding(start = 16.dp),
                                                                    ) {
                                                                        Text(
                                                                            text = "API cache & cover only (${formatBytes(series.coverBytes + series.detailsMetadataBytes)})",
                                                                            style = MaterialTheme.typography.bodySmall,
                                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                                                        )
                                                                    }
                                                                } else {
                                                                    series.chapters.forEach { ch ->
                                                                        val chKey = "${ch.sourceId}|${ch.mangaId}|${ch.chapterId}"
                                                                        key("series_ch|$chKey") {
                                                                            val chExpanded = expandedChapters[chKey] == true
                                                                            Surface(
                                                                                tonalElevation = 1.dp,
                                                                                shape = MaterialTheme.shapes.small,
                                                                                modifier = Modifier
                                                                                    .fillMaxWidth()
                                                                                    .padding(start = 16.dp),
                                                                            ) {
                                                                                CachedChapterRow(
                                                                                    chapter = ch,
                                                                                    expanded = chExpanded,
                                                                                    imageLoader = imageLoader,
                                                                                    isBusy = isBusy,
                                                                                    resolveLocalUri = resolveLocalUri,
                                                                                    onToggleExpand = {
                                                                                        expandedChapters[chKey] = !(expandedChapters[chKey] == true)
                                                                                    },
                                                                                    onOpen = { onOpenCachedChapter(series, ch, 0) },
                                                                                    onPreviewImage = { img ->
                                                                                        previewTarget = PreviewImageTarget(series, ch, img)
                                                                                    },
                                                                                    onDeleteChapter = {
                                                                                        pendingDelete = PendingCacheDelete.Chapter(series, ch)
                                                                                    },
                                                                                    onDeleteImage = { img ->
                                                                                        pendingDelete = PendingCacheDelete.Image(series, ch, img)
                                                                                    },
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

                                        CacheManagerTab.OTHER -> {
                                            val populatedCategories = OtherCacheCategory.entries.filter { cat ->
                                                !otherByCategory[cat].isNullOrEmpty()
                                            }
                                            if (populatedCategories.isEmpty()) {
                                                item(key = "empty_other", contentType = "empty") {
                                                    EmptyCacheSectionCard(message = "No cover, API response, or disk overhead entries.")
                                                }
                                            } else {
                                                populatedCategories.forEach { category ->
                                                    val entries = otherByCategory[category].orEmpty()
                                                    item(
                                                        key = "other_cat|${category.name}",
                                                        contentType = "other_cat_header",
                                                    ) {
                                                        val isExpanded = expandedOtherCategories[category] == true
                                                        OtherCacheCategoryHeaderCard(
                                                            category = category,
                                                            entries = entries,
                                                            expanded = isExpanded,
                                                            isBusy = isBusy,
                                                            onToggleExpand = {
                                                                expandedOtherCategories[category] = !(expandedOtherCategories[category] == true)
                                                            },
                                                            onClearCategory = {
                                                                if (category == OtherCacheCategory.SYSTEM) {
                                                                    pendingDelete = PendingCacheDelete.ClearAutoCaches
                                                                } else {
                                                                    pendingDelete = PendingCacheDelete.OtherCategory(category)
                                                                }
                                                            },
                                                        )
                                                    }
                                                    if (expandedOtherCategories[category] == true) {
                                                        items(
                                                            items = entries,
                                                            key = { "other|${category.name}|${it.key}" },
                                                            contentType = { "other_entry" },
                                                        ) { entry ->
                                                            Surface(
                                                                tonalElevation = 1.dp,
                                                                shape = MaterialTheme.shapes.small,
                                                                modifier = Modifier.fillMaxWidth(),
                                                            ) {
                                                                OtherCacheEntryRow(
                                                                    entry = entry,
                                                                    imageLoader = imageLoader,
                                                                    isBusy = isBusy,
                                                                    onDelete = {
                                                                        pendingDelete = PendingCacheDelete.OtherEntry(entry)
                                                                    },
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

    previewTarget?.let { target ->
        CachedImagePreviewDialog(
            target = target,
            imageLoader = imageLoader,
            resolveLocalUri = resolveLocalUri,
            onDismiss = { previewTarget = null },
            onReadFromHere = {
                previewTarget = null
                onOpenCachedChapter(target.series, target.chapter, target.image.pageIndex)
            },
            onDeleteImage = {
                previewTarget = null
                pendingDelete = PendingCacheDelete.Image(target.series, target.chapter, target.image)
            },
        )
    }

    pendingDelete?.let { pending ->
        DeleteConfirmDialog(
            pending = pending,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                when (pending) {
                    PendingCacheDelete.ClearAutoCaches -> onClearAutoCaches()
                    PendingCacheDelete.ClearLocalChapters -> onClearLocalChapters()
                    PendingCacheDelete.ClearAllCaches -> onClearAllCaches()
                    is PendingCacheDelete.Series -> onDeleteSeries(pending.series)
                    is PendingCacheDelete.Chapter -> onDeleteChapter(pending.series, pending.chapter)
                    is PendingCacheDelete.Image -> onDeleteImage(pending.series, pending.chapter, pending.image)
                    is PendingCacheDelete.OtherCategory -> onDeleteOtherCategory(pending.category)
                    is PendingCacheDelete.OtherEntry -> onDeleteOtherEntry(pending.entry)
                }
            },
        )
    }
}

@Composable
private fun CacheManagerTopBar(
    isRefreshing: Boolean,
    searchExpanded: Boolean,
    searchQuery: String,
    onSearchExpandedChange: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 1.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
                }
                if (searchExpanded) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        placeholder = { Text("Filter cached series…") },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    if (searchQuery.isNotEmpty()) {
                                        onSearchQueryChange("")
                                    } else {
                                        onSearchExpandedChange(false)
                                    }
                                },
                            ) {
                                Icon(AppIcons.Close, contentDescription = "Clear or close search")
                            }
                        },
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    )
                } else {
                    Text(
                        text = "Cache Manager",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    )
                    IconButton(onClick = { onSearchExpandedChange(true) }, modifier = Modifier.size(48.dp)) {
                        Icon(AppIcons.Search, contentDescription = "Search cached series", tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
                RefreshIconButton(
                    isRefreshing = isRefreshing,
                    onClick = onRefresh,
                    contentDescription = "Refresh cache",
                )
            }
            if (isRefreshing) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageSummaryCard(
    snapshot: CacheSnapshot,
    liveTiles: ReaderLiveTileStats,
    isBusy: Boolean,
    onClearAutoCaches: () -> Unit,
    onClearLocalChapters: () -> Unit,
    onClearAllCaches: () -> Unit,
    onCleanDangling: () -> Unit,
) {
    val autoTotal = snapshot.autoImageBytes + snapshot.metadataBytes + snapshot.otherSystemBytes
    var maintenanceExpanded by remember { mutableStateOf(false) }
    val barDenominator = maxOf(snapshot.totalBytes, snapshot.maxCacheBytes, 1L).toFloat()

    Surface(
        tonalElevation = 1.dp,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = formatBytes(snapshot.totalBytes),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Auto-cache limit: ${formatBytes(snapshot.maxCacheBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                val segments = listOf(
                    snapshot.localBytes to MaterialTheme.colorScheme.primary,
                    snapshot.autoImageBytes to FanaTheme.colors.storageChartAutoImage,
                    snapshot.metadataBytes to FanaTheme.colors.storageChartMetadata,
                    snapshot.otherSystemBytes to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                )
                for ((bytes, color) in segments) {
                    if (bytes > 0L) {
                        val fraction = (bytes / barDenominator).coerceIn(0.01f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(fraction)
                                .background(color),
                        )
                    }
                }
                val usedFraction = (snapshot.totalBytes / barDenominator).coerceIn(0f, 1f)
                val remaining = (1f - usedFraction).coerceAtLeast(0f)
                if (remaining > 0.005f) {
                    Spacer(modifier = Modifier.weight(remaining))
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LegendPill("Saved chapters", formatBytes(snapshot.localBytes), MaterialTheme.colorScheme.primary)
                LegendPill("Auto images", formatBytes(snapshot.autoImageBytes), FanaTheme.colors.storageChartAutoImage)
                LegendPill("API cache", formatBytes(snapshot.metadataBytes), FanaTheme.colors.storageChartMetadata)
                LegendPill(
                    "Disk overhead",
                    formatBytes(snapshot.otherSystemBytes),
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                )
            }

            // Decoded tiles are RAM, not disk: a value that grows across a scroll session and
            // never returns to zero means pages that left the viewport kept their bitmaps.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (liveTiles.tiles == 0) {
                            "Reader RAM: no decoded tiles"
                        } else {
                            "Reader RAM: ${liveTiles.tiles} tiles · ${formatBytes(liveTiles.estimatedBytes)}"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = if (liveTiles.pages == 0) {
                            "Decoded page tiles held in memory, separate from the disk cache"
                        } else {
                            "Across ${liveTiles.pages} page${if (liveTiles.pages == 1) "" else "s"} · decoded, not on disk"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onCleanDangling,
                    enabled = !isBusy,
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Clean unused")
                }
                OutlinedButton(
                    onClick = onClearAutoCaches,
                    enabled = !isBusy && autoTotal > 0L,
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Clear auto-cache")
                }
            }

            TextButton(
                onClick = { maintenanceExpanded = !maintenanceExpanded },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Maintenance")
                    Icon(
                        imageVector = if (maintenanceExpanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        contentDescription = if (maintenanceExpanded) "Collapse maintenance" else "Expand maintenance",
                    )
                }
            }

            if (maintenanceExpanded) {
                Text(
                    text = "These actions delete offline chapters from this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (snapshot.supportsLocalDisk || snapshot.localBytes > 0L) {
                        OutlinedButton(
                            onClick = onClearLocalChapters,
                            enabled = !isBusy && snapshot.localBytes > 0L,
                            modifier = Modifier.height(40.dp),
                        ) {
                            Text("Clear saved")
                        }
                    }
                    OutlinedButton(
                        onClick = onClearAllCaches,
                        enabled = !isBusy && snapshot.totalBytes > 0L,
                        modifier = Modifier.height(40.dp),
                    ) {
                        Text("Clear all")
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendPill(
    label: String,
    value: String,
    color: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = "$label · $value",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyCacheSectionCard(message: String) {
    Surface(
        tonalElevation = 1.dp,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CachedSeriesHeaderCard(
    series: CachedSeriesGroup,
    sourceName: String,
    imageLoader: ImageLoader,
    expanded: Boolean,
    isBusy: Boolean,
    isSyncing: Boolean,
    onToggleExpand: () -> Unit,
    onDeleteSeries: () -> Unit,
    onSyncSeries: () -> Unit,
) {
    val totalBytesLabel = remember(series.totalBytes) { formatBytes(series.totalBytes) }
    Surface(
        tonalElevation = 1.dp,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OfflineCoverThumb(
                    coverUrl = series.coverUrl,
                    title = series.title.ifBlank { series.mangaId },
                    imageLoader = imageLoader,
                    modifier = Modifier.width(48.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = series.title.ifBlank { series.mangaId },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        val chapterSummary = buildList {
                            if (series.localChapterCount > 0) add("${series.localChapterCount} saved")
                            if (series.autoChapterCount > 0) add("${series.autoChapterCount} auto-cached")
                        }.joinToString(" · ").ifEmpty { "${series.chapters.size} chapters" }
                        Text(
                            text = chapterSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = totalBytesLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        contentDescription = if (expanded) "Collapse series" else "Expand series",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onSyncSeries,
                    enabled = !isBusy,
                    modifier = Modifier.size(40.dp),
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            imageVector = AppIcons.Refresh,
                            contentDescription = "Sync series chapters",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(
                    onClick = onDeleteSeries,
                    enabled = !isBusy,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Delete,
                        contentDescription = "Delete series cache",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

    }
}

@Composable
private fun CachedChapterRow(
    chapter: CachedChapterGroup,
    expanded: Boolean,
    imageLoader: ImageLoader,
    isBusy: Boolean,
    resolveLocalUri: (relPath: String) -> String?,
    onToggleExpand: () -> Unit,
    onOpen: () -> Unit,
    onPreviewImage: (CachedImageEntry) -> Unit,
    onDeleteChapter: () -> Unit,
    onDeleteImage: (CachedImageEntry) -> Unit,
) {
    val totalBytesLabel = remember(chapter.totalBytes) { formatBytes(chapter.totalBytes) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = chapter.images.isNotEmpty(), onClick = onToggleExpand),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = formatCachedChapterLabel(chapter),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Surface(
                        color = if (chapter.isLocalComplete) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (chapter.isLocalComplete) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            if (chapter.isLocalComplete) {
                                Icon(
                                    imageVector = AppIcons.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                            Text(
                                text = if (chapter.isLocalComplete) "Saved" else "Auto-cached",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val pagesLabel = if (chapter.isLocalComplete) "pages" else "pages auto-cached"
                    Text(
                        text = "${chapter.cachedPages}/${maxOf(chapter.totalPages, chapter.cachedPages)} $pagesLabel · $totalBytesLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    chapter.historyProgress?.let { hp ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = if (hp.completed) "Read" else "P.${hp.pageIndex + 1}/${hp.pageCount}",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onOpen,
                enabled = chapter.images.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) {
                Text("Read", style = MaterialTheme.typography.labelMedium)
            }

            if (chapter.images.isNotEmpty()) {
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        contentDescription = if (expanded) "Hide cached pages" else "Inspect cached pages",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            IconButton(
                onClick = onDeleteChapter,
                enabled = !isBusy,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Delete,
                    contentDescription = "Delete chapter cache",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (expanded && chapter.images.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            LazyRow(
                modifier = Modifier.fillMaxWidth().height(172.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                items(
                    items = chapter.images,
                    key = { it.pageIndex },
                    contentType = { "cached_page_tile" },
                ) { img ->
                    CachedPageThumbTile(
                        image = img,
                        imageLoader = imageLoader,
                        isBusy = isBusy,
                        resolveLocalUri = resolveLocalUri,
                        modifier = Modifier.width(88.dp),
                        onClick = { onPreviewImage(img) },
                        onDelete = { onDeleteImage(img) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CachedPageThumbTile(
    image: CachedImageEntry,
    imageLoader: ImageLoader,
    isBusy: Boolean,
    resolveLocalUri: (relPath: String) -> String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val platformContext = LocalPlatformContext.current
    val diskKey = image.diskKey
    val modelData = image.localRelPath?.let(resolveLocalUri) ?: image.localUri ?: diskKey ?: ImageUrls.resolve(image.url)
    val request = remember(platformContext, modelData, diskKey, image.isLocal) {
        ImageRequest.Builder(platformContext)
            .data(modelData)
            .apply {
                if (!image.isLocal && diskKey != null) {
                    diskCacheKey(diskKey)
                }
            }
            .diskCachePolicy(if (image.isLocal) CoilCachePolicy.DISABLED else CoilCachePolicy.READ_ONLY)
            .networkCachePolicy(CoilCachePolicy.DISABLED)
            .memoryCachePolicy(CoilCachePolicy.ENABLED)
            .size(220, 330)
            .scale(Scale.FIT)
            .precision(Precision.INEXACT)
            .build()
    }
    val sizeLabel = remember(image.bytes) { formatBytes(image.bytes) }
    val dimensionsLabel = remember(image.widthPx, image.heightPx) {
        if (image.widthPx > 0 && image.heightPx > 0) "${image.widthPx}×${image.heightPx}" else null
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = "Page ${image.pageIndex + 1}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .clickable(enabled = !isBusy, onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = "Delete page ${image.pageIndex + 1}",
                    tint = FanaTheme.colors.readerOnBackdrop,
                    modifier = Modifier.size(14.dp),
                )
            }
            Surface(
                color = Color.Black.copy(alpha = 0.66f),
                contentColor = FanaTheme.colors.readerOnBackdrop,
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
            ) {
                Text(
                    text = "P.${image.pageIndex + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = sizeLabel,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (dimensionsLabel != null) {
                Text(
                    text = dimensionsLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OtherCacheCategoryHeaderCard(
    category: OtherCacheCategory,
    entries: List<CachedOtherEntry>,
    expanded: Boolean,
    isBusy: Boolean,
    onToggleExpand: () -> Unit,
    onClearCategory: () -> Unit,
) {
    val categoryTitle = when (category) {
        OtherCacheCategory.COVER -> "Covers & Thumbnails"
        OtherCacheCategory.METADATA -> "API Response Cache"
        OtherCacheCategory.SYSTEM -> "Disk Overhead & Unindexed"
    }
    val totalBytes = remember(entries) { entries.sumOf { it.bytes } }

    Surface(
        tonalElevation = 1.dp,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpand)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = categoryTitle,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "${entries.size} items · ${formatBytes(totalBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onClearCategory,
                enabled = !isBusy,
            ) {
                Text(if (category == OtherCacheCategory.SYSTEM) "Clear auto-cache" else "Clear category")
            }
            IconButton(
                onClick = onToggleExpand,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                    contentDescription = if (expanded) "Collapse category" else "Expand category",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OtherCacheEntryRow(
    entry: CachedOtherEntry,
    imageLoader: ImageLoader,
    isBusy: Boolean,
    onDelete: () -> Unit,
) {
    val platformContext = LocalPlatformContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (entry.category == OtherCacheCategory.COVER) {
            val dk = entry.diskKey ?: entry.key
            val request = remember(platformContext, dk) {
                ImageRequest.Builder(platformContext)
                    .data(dk)
                    .diskCacheKey(dk)
                    .diskCachePolicy(CoilCachePolicy.READ_ONLY)
                    .networkCachePolicy(CoilCachePolicy.DISABLED)
                    .memoryCachePolicy(CoilCachePolicy.ENABLED)
                    .size(120, 180)
                    .scale(Scale.FILL)
                    .precision(Precision.INEXACT)
                    .build()
            }
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                AsyncImage(
                    model = request,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.label.ifBlank { entry.key },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.subtitle.isNotBlank()) {
                Text(
                    text = entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = formatBytes(entry.bytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (entry.category != OtherCacheCategory.SYSTEM) {
            IconButton(
                onClick = onDelete,
                enabled = !isBusy,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Delete,
                    contentDescription = "Delete cache entry",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OfflineCoverThumb(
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
            val resolved = ImageUrls.resolve(coverUrl)
            val request = remember(platformContext, resolved) {
                ImageRequest.Builder(platformContext)
                    .data(resolved)
                    .diskCacheKey(resolved)
                    .diskCachePolicy(CoilCachePolicy.READ_ONLY)
                    .networkCachePolicy(CoilCachePolicy.DISABLED)
                    .memoryCachePolicy(CoilCachePolicy.ENABLED)
                    .size(160, 240)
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

@Composable
private fun CachedImagePreviewDialog(
    target: PreviewImageTarget,
    imageLoader: ImageLoader,
    resolveLocalUri: (relPath: String) -> String?,
    onDismiss: () -> Unit,
    onReadFromHere: () -> Unit,
    onDeleteImage: () -> Unit,
) {
    val platformContext = LocalPlatformContext.current
    val img = target.image
    val diskKey = img.diskKey
    val modelData = img.localRelPath?.let(resolveLocalUri) ?: img.localUri ?: diskKey ?: ImageUrls.resolve(img.url)
    val request = remember(platformContext, modelData, diskKey, img.isLocal) {
        ImageRequest.Builder(platformContext)
            .data(modelData)
            .apply {
                if (!img.isLocal && diskKey != null) {
                    diskCacheKey(diskKey)
                }
            }
            .diskCachePolicy(if (img.isLocal) CoilCachePolicy.DISABLED else CoilCachePolicy.READ_ONLY)
            .networkCachePolicy(CoilCachePolicy.DISABLED)
            .memoryCachePolicy(CoilCachePolicy.ENABLED)
            .build()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = FanaTheme.colors.readerPreviewBackdrop,
            contentColor = FanaTheme.colors.readerOnBackdrop,
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "${formatCachedChapterLabel(target.chapter)} · Page ${img.pageIndex + 1}",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val dims = if (img.widthPx > 0 && img.heightPx > 0) "${img.widthPx}×${img.heightPx} · " else ""
                        val kind = if (img.isLocal) "Saved offline" else "Auto-cached"
                        Text(
                            text = "$kind · $dims${formatBytes(img.bytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = FanaTheme.colors.readerOnBackdropMuted,
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(AppIcons.Close, contentDescription = "Close preview", tint = FanaTheme.colors.readerOnBackdrop)
                    }
                }

                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = request,
                        imageLoader = imageLoader,
                        contentDescription = "Page ${img.pageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onDeleteImage, modifier = Modifier.height(44.dp)) {
                        Text("Delete image")
                    }
                    Button(onClick = onReadFromHere, modifier = Modifier.height(44.dp)) {
                        Text("Read from here")
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteConfirmDialog(
    pending: PendingCacheDelete,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val (title, message) = when (pending) {
        PendingCacheDelete.ClearAutoCaches ->
            "Clear auto-cache?" to "Removes auto-cached chapter pages, covers, and API responses. Saved offline chapters stay intact."
        PendingCacheDelete.ClearLocalChapters ->
            "Clear all saved chapters?" to "Deletes all manually saved offline chapters from device storage."
        PendingCacheDelete.ClearAllCaches ->
            "Clear all storage & cache?" to "Deletes all auto-cached files AND all saved offline chapters. Reading history and settings stay intact."
        is PendingCacheDelete.Series ->
            "Delete series storage?" to "Removes all auto-cached and saved offline files for \"${pending.series.title.ifBlank { pending.series.mangaId }}\"."
        is PendingCacheDelete.Chapter ->
            "Delete chapter cache?" to "Removes ${pending.chapter.cachedPages} cached pages for ${formatCachedChapterLabel(pending.chapter)}."
        is PendingCacheDelete.Image ->
            "Delete cached page?" to "Removes page ${pending.image.pageIndex + 1} (${formatBytes(pending.image.bytes)}) from storage."
        is PendingCacheDelete.OtherCategory -> {
            val label = when (pending.category) {
                OtherCacheCategory.COVER -> "covers & thumbnails"
                OtherCacheCategory.METADATA -> "API response cache"
                OtherCacheCategory.SYSTEM -> "disk overhead"
            }
            "Clear $label?" to "Removes all $label entries from disk cache."
        }
        is PendingCacheDelete.OtherEntry ->
            "Delete cache entry?" to "Removes \"${pending.entry.label.ifBlank { pending.entry.key }}\" (${formatBytes(pending.entry.bytes)})."
    }

    FanaConfirmDialog(
        title = title,
        message = message,
        confirmLabel = "Delete",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

private fun formatCachedChapterLabel(ch: CachedChapterGroup): String {
    val numText = formatChapterNumber(ch.chapterNumber)
    val raw = ch.chapterTitle.trim()
    return when {
        raw.isEmpty() -> if (ch.chapterNumber > 0.0) "Chapter $numText" else ch.chapterId
        raw.equals("Chapter $numText", ignoreCase = true) ||
            raw.equals("Ch. $numText", ignoreCase = true) ||
            raw.equals(numText, ignoreCase = true) -> "Chapter $numText"
        raw.startsWith("Chapter $numText", ignoreCase = true) -> raw
        ch.chapterNumber > 0.0 -> "Chapter $numText · $raw"
        else -> raw
    }
}
