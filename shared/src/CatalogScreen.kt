package com.masfana.fanacumik

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale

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

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${((kb * 10).toInt() / 10.0)} KB"
    val mb = kb / 1024.0
    return "${((mb * 10).toInt() / 10.0)} MB"
}

@Composable
internal fun SourcesScreen(
    state: BrowseUiState,
    imageLoader: ImageLoader,
    reduceMotion: Boolean,
    onSelectSource: (String) -> Unit,
    onRetrySources: () -> Unit,
    onContinueReading: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        topBar = {
            MinimalHeaderBar(
                title = "Fana Cumik",
                reduceMotion = reduceMotion,
                onBack = null,
            ) {
                IconButton(onClick = onOpenHistory, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.History, contentDescription = "History", tint = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            when {
                state.sourcesLoading && state.sources.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                                    val sourceName = state.sources.firstOrNull { it.id == latest.sourceId }?.name ?: latest.sourceId
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(onClick = onContinueReading)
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
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = latest.mangaTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val progress = if (latest.completed) {
                                                "${latest.chapterTitle} · Read"
                                            } else {
                                                "${latest.chapterTitle} · Page ${latest.pageIndex + 1} of ${latest.pageCount}"
                                            }
                                            Text(
                                                text = progress,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        val trimmedCh = latest.chapterTitle.trim()
                                        val shortCh = if (trimmedCh.startsWith("Chapter ", ignoreCase = true)) {
                                            "Ch. ${trimmedCh.substring(8)}"
                                        } else {
                                            trimmedCh
                                        }
                                        val resumeLabel = when {
                                            shortCh.isEmpty() -> "Resume"
                                            shortCh.startsWith("Ch.") -> "Resume $shortCh"
                                            else -> "Resume · $shortCh"
                                        }
                                        Button(
                                            onClick = onContinueReading,
                                            modifier = Modifier.widthIn(max = 156.dp).height(40.dp),
                                        ) {
                                            Text(resumeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

    LaunchedEffect(gridState.canScrollBackward, state.searchExpanded) {
        if (!gridState.canScrollBackward || state.searchExpanded) {
            headerVisible = true
            if (state.searchExpanded) chromeTracker.reset()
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

    LaunchedEffect(gridState.firstVisibleItemIndex, gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index, items.size) {
        val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
        if (items.isNotEmpty() && lastVisible >= (items.lastIndex - 5)) {
            onLoadNextPage()
        }
    }

    val showHeader = headerVisible || state.searchExpanded || state.items.isEmpty()
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .nestedScroll(nestedScroll),
        topBar = {
            AnimatedVisibility(
                visible = showHeader,
                enter = if (reduceMotion) EnterTransition.None else expandVertically(
                    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                ) + fadeIn(tween(150)),
                exit = if (reduceMotion) ExitTransition.None else shrinkVertically(
                    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                ) + fadeOut(tween(120)),
            ) {
                MinimalHeaderBar(
                    title = sourceName,
                    reduceMotion = reduceMotion,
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
                    IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp)) {
                        Icon(AppIcons.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                        Icon(AppIcons.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (state.isRefreshing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }

            when {
                state.isInitialLoading && state.items.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.items, key = { "${it.sourceId}|${it.id}" }) { manga ->
                            MangaCoverCard(
                                manga = manga,
                                imageLoader = imageLoader,
                                onClick = { onOpenManga(manga) },
                            )
                        }
                        if (state.isAppending) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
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
                            item(span = { GridItemSpan(maxLineSpan) }) {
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
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            if (isValidHttpsImageUrl(manga.cover)) {
                val request = remember(platformContext, manga.cover) {
                    ImageRequest.Builder(platformContext)
                        .data(ImageUrls.resolve(manga.cover))
                        .size(360, 540)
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun DetailsScreen(
    state: DetailsUiState,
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
) {
    val mangaKey = state.mangaKey ?: return
    val details = state.details
    val title = details?.title ?: state.seedTitle
    val cover = details?.cover ?: state.seedCover
    val focusRequesters = remember(mangaKey) { mutableMapOf<String, FocusRequester>() }
    var descriptionExpanded by remember(mangaKey) { mutableStateOf(false) }

    LaunchedEffect(lastOpenedChapterId, state.chapters.size) {
        if (lastOpenedChapterId != null) {
            focusRequesters[lastOpenedChapterId]?.let { requester ->
                runCatching { requester.requestFocus() }
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        topBar = {
            MinimalHeaderBar(
                title = title.ifBlank { "Details" },
                reduceMotion = reduceMotion,
                onBack = onBack,
            ) {
                IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                    Icon(AppIcons.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val wide = maxWidth >= 600.dp
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier.widthIn(max = 880.dp).fillMaxSize(),
            ) {
                if (state.isStaleSavedData) {
                    item(key = "stale_banner") {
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

                state.unavailableNotice?.let { notice ->
                    item(key = "unavailable_notice") {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        ) {
                            Text(
                                text = notice,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }

                item(key = "header") {
                    DetailsHeader(
                        title = title,
                        cover = cover,
                        details = details,
                        primaryAction = state.primaryAction,
                        imageLoader = imageLoader,
                        wide = wide,
                        onPrimaryAction = onPrimaryAction,
                    )
                    Spacer(Modifier.height(14.dp))
                }

                if (details != null && details.description.isNotBlank()) {
                    item(key = "description") {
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
                    item(key = "details_loading") {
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
                    item(key = "details_error") {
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
                    item(key = "chapters_heading") {
                        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Chapters (${state.chapters.size})",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Spacer(Modifier.height(6.dp))
                    }

                    if (state.chapters.isEmpty()) {
                        item(key = "no_chapters") {
                            Text(
                                text = "No chapters available",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                    } else {
                        items(state.chapters, key = { it.id }) { chapter ->
                            val cp = state.historyByChapterId[chapter.id]
                            val requester = focusRequesters.getOrPut(chapter.id) { FocusRequester() }
                            val label = formatChapterLabel(chapter)
                            val statusText = when {
                                cp == null -> null
                                cp.completed -> "Read"
                                else -> "Page ${cp.pageIndex + 1} of ${cp.pageCount}"
                            }
                            val a11y = buildString {
                                append(label)
                                if (chapter.ago.isNotBlank()) append(", ${chapter.ago}")
                                if (chapter.date.isNotBlank()) append(", ${chapter.date}")
                                if (statusText != null) append(", $statusText")
                            }
                            val heroKey = chapterHeroKey(mangaKey.sourceId, mangaKey.mangaId, chapter.id)
                            with(sharedTransitionScope) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .focusRequester(requester)
                                        .focusable()
                                        .clickable { onOpenChapter(chapter) }
                                        .semantics { contentDescription = a11y }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp)
                                            .sharedBounds(
                                                sharedContentState = rememberSharedContentState(key = heroKey),
                                                animatedVisibilityScope = animatedVisibilityScope,
                                                boundsTransform = { _, _ ->
                                                    if (reduceMotion) tween(0) else spring(
                                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                                        stiffness = Spring.StiffnessMediumLow,
                                                    )
                                                },
                                            ),
                                    ) {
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
                                    if (statusText != null) {
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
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
    imageLoader: ImageLoader,
    wide: Boolean,
    onPrimaryAction: (DetailsPrimaryAction) -> Unit,
) {
    val platformContext = LocalPlatformContext.current
    val coverBox: @Composable (Modifier) -> Unit = { mod ->
        Box(
            modifier = mod
                .aspectRatio(2f / 3f)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            if (isValidHttpsImageUrl(cover)) {
                val request = remember(platformContext, cover) {
                    ImageRequest.Builder(platformContext)
                        .data(ImageUrls.resolve(cover))
                        .size(480, 720)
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

    val infoBlock: @Composable (Modifier) -> Unit = { mod ->
        Column(modifier = mod, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = title.ifBlank { "Untitled" },
                style = MaterialTheme.typography.headlineSmall,
            )
            if (details != null) {
                val metaParts = buildList {
                    if (details.authors.isNotEmpty()) add(details.authors.joinToString(", "))
                    if (details.status.isNotBlank()) add(details.status)
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (details.genres.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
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
            if (primaryAction != null) {
                Button(
                    onClick = { onPrimaryAction(primaryAction) },
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(primaryAction.label)
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        coverBox(Modifier.width(if (wide) 160.dp else 112.dp))
        infoBlock(Modifier.weight(1f))
    }
}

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
    onDeleteEntry: (HistoryCheckpoint) -> Unit,
    onClearHistory: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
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

    LaunchedEffect(listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index, filteredItems.size) {
        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
        if (state.hasMore && state.searchQuery.isBlank() && filteredItems.isNotEmpty() && last >= filteredItems.lastIndex - 5) {
            onLoadMore()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        topBar = {
            MinimalHeaderBar(
                title = "History",
                reduceMotion = reduceMotion,
                onBack = onBack,
                searchExpanded = state.searchExpanded,
                searchQuery = state.searchQuery,
                searchPlaceholder = "Search history…",
                onSearchExpandedChange = onSearchExpandChange,
                onSearchQueryChange = onSearchChange,
                onSearchSubmit = {},
            ) {
                if (state.items.isNotEmpty()) {
                    IconButton(onClick = { onSearchExpandChange(true) }, modifier = Modifier.size(48.dp)) {
                        Icon(AppIcons.Search, contentDescription = "Search history", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    TextButton(
                        onClick = { confirmClear = true },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text("Clear")
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            when {
                state.isLoading && state.items.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Chapters you read will appear here",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                filteredItems.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No history matching \"${state.searchQuery.trim()}\"",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
                    ) {
                        itemsIndexed(
                            filteredItems,
                            key = { _, it -> "${it.sourceId}|${it.mangaId}|${it.chapterId}" },
                        ) { idx, entry ->
                            val shape = when {
                                filteredItems.size == 1 -> RoundedCornerShape(12.dp)
                                idx == 0 -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                                idx == filteredItems.lastIndex -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                                else -> RectangleShape
                            }
                            val sourceName = sourceNames[entry.sourceId] ?: entry.sourceId
                            Surface(
                                tonalElevation = 1.dp,
                                color = MaterialTheme.colorScheme.surface,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                shape = shape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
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
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Text(
                                                text = entry.mangaTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = entry.chapterTitle,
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
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                                Text(
                                                    text = if (entry.completed) {
                                                        "Read"
                                                    } else {
                                                        "Page ${entry.pageIndex + 1} of ${entry.pageCount}"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (entry.completed) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { onDeleteEntry(entry) },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                AppIcons.Delete,
                                                contentDescription = "Delete history entry",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    if (idx < filteredItems.lastIndex) {
                                        HorizontalDivider(
                                            thickness = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant,
                                            modifier = Modifier.padding(start = 78.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (state.isLoadingMore && state.searchQuery.isBlank()) {
                            item(key = "history_loading_more") {
                                Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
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

@Composable
private fun SideCoverThumb(
    coverUrl: String,
    title: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) {
    val platformContext = LocalPlatformContext.current
    val monogram = remember(title) { title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "" }
    Box(
        modifier = modifier
            .aspectRatio(2f / 3f)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (monogram.isNotEmpty()) {
            Text(
                text = monogram,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isValidHttpsImageUrl(coverUrl)) {
            androidx.compose.runtime.key(coverUrl) {
                val request = remember(platformContext, coverUrl) {
                    ImageRequest.Builder(platformContext)
                        .data(ImageUrls.resolve(coverUrl))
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
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSheet(
    sheetState: SettingsSheetUiState,
    settings: ReaderSettings,
    readerMode: ReaderMode,
    isAndroid: Boolean,
    onDismiss: () -> Unit,
    onAutoNextChange: (Boolean) -> Unit,
    onPrefetchChange: (Boolean) -> Unit,
    onAutoScrollSecondsChange: (Int) -> Unit,
    onAutoHideChange: (Boolean) -> Unit,
    onReduceMotionChange: (Boolean) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    onReaderModeChange: (ReaderMode) -> Unit,
    onClearCaches: () -> Unit,
    onCacheEnabledChange: (Boolean) -> Unit = {},
    onMaxCacheSizeMbChange: (Int) -> Unit = {},
) {
    if (!sheetState.open) return
    var confirmClearCache by remember { mutableStateOf(false) }

    val speedUnitLabel = when {
        !sheetState.showPerMangaMode -> "seconds per page or screen"
        readerMode == ReaderMode.WEBTOON -> "seconds per screen"
        else -> "seconds per page"
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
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
                item {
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

            item {
                SettingsSectionHeader("Reading")
                SettingToggleRow("Auto-next chapter", "Advance automatically when a chapter ends", settings.autoNext, onAutoNextChange)
                Spacer(Modifier.height(4.dp))
                Text("Auto-scroll speed", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "${settings.autoScrollSeconds} $speedUnitLabel",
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
            }

            item {
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(8.dp))
                SettingsSectionHeader("Display & Motion")
                SettingToggleRow("Auto-hide controls", "Hide reader bars during reading", settings.autoHideControls, onAutoHideChange)
                SettingToggleRow("Fullscreen", "Hide system bars or window chrome while reading", settings.fullscreen, onFullscreenChange)
                SettingToggleRow("Reduce motion", "Disable transition and chrome animations", settings.reduceMotion, onReduceMotionChange)
                if (isAndroid) {
                    SettingToggleRow("Keep screen on", "Keep display awake while reading", settings.keepScreenOn, onKeepScreenOnChange)
                }
            }

            item {
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(8.dp))
                SettingsSectionHeader("Storage & Network")
                SettingToggleRow("Prefetch", "Warm upcoming pages and next chapter", settings.prefetch, onPrefetchChange)
                SettingToggleRow("Cache", "Store metadata and images on disk", settings.cacheEnabled, onCacheEnabledChange)
                Spacer(Modifier.height(4.dp))
                Text("Max cache size", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "${settings.maxCacheSizeMb} MB",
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
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Clear cache", style = MaterialTheme.typography.bodyLarge)
                        val sizeText = sheetState.cacheSizeBytes?.let { "Cached files: ${formatBytes(it)}" } ?: "Calculating cache size…"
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
                sheetState.cacheFeedback?.let { feedback ->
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

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("Clear cached images and metadata?") },
            text = { Text("Cached pages can be evicted at any time. Your settings and reading history will be kept.") },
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
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MinimalHeaderBar(
    title: String,
    reduceMotion: Boolean,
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
        AnimatedContent(
            targetState = searchExpanded && onSearchExpandedChange != null && onSearchQueryChange != null,
            transitionSpec = {
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) togetherWith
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
                        Icon(AppIcons.ArrowBack, contentDescription = "Close search", tint = MaterialTheme.colorScheme.onSurface)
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
                            Icon(AppIcons.Close, contentDescription = "Clear search", tint = MaterialTheme.colorScheme.onSurface)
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
                            Icon(AppIcons.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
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
    }
}
