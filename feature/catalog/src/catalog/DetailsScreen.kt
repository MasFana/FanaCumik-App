package com.masfana.fanacumik.catalog

import androidx.compose.animation.AnimatedContent
import com.masfana.fanacumik.app.rememberNotice
import kotlinx.coroutines.flow.Flow
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.ImageUrls
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.isValidHttpsImageUrl
import com.masfana.fanacumik.design.FanaConfirmDialog
import com.masfana.fanacumik.design.FanaInlineBanner
import com.masfana.fanacumik.design.FanaSkeleton
import com.masfana.fanacumik.design.FanaSkeletonText
import com.masfana.fanacumik.design.HeaderIconButton
import com.masfana.fanacumik.design.MinimalHeaderBar
import com.masfana.fanacumik.design.PullToRefreshHost
import com.masfana.fanacumik.design.RefreshIconButton
import com.masfana.fanacumik.design.rememberSkeletonPulse
import com.masfana.fanacumik.vm.DetailsPrimaryAction
import com.masfana.fanacumik.vm.DetailsUiState
import com.masfana.fanacumik.vm.chapterHeroKey
import kotlinx.coroutines.flow.first

private val CHAPTER_FILTERS = listOf("All", "Unread", "Saved")

/** The shape a chapter row draws: a label line, a date line, and the trailing 48 dp action box. */
@Composable
private fun ChapterSkeletonRow(pulse: () -> Float) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            FanaSkeletonText(
                style = MaterialTheme.typography.bodyLarge,
                pulse = pulse,
                widthFraction = 0.5f,
            )
            FanaSkeletonText(
                style = MaterialTheme.typography.bodySmall,
                pulse = pulse,
                widthFraction = 0.3f,
            )
        }
        FanaSkeleton(modifier = Modifier.size(48.dp), pulse = pulse)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DetailsScreen(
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
    // "All" ignores the history map, so keep it out of the keys: a history-only change must not re-filter.
    val visibleChapters = remember(
        state.chapters,
        chapterSortNewestFirst,
        chapterFilter,
        state.historyByChapterId.takeIf { chapterFilter != "All" },
    ) {
        val filtered = when (chapterFilter) {
            "Unread" -> state.chapters.filter { state.historyByChapterId[it.id]?.completed != true }
            "Saved" -> state.chapters.filter { localProgressFor(it.id)?.isCompleted == true }
            else -> state.chapters
        }
        if (chapterSortNewestFirst) filtered else filtered.asReversed()
    }
    val latestLocalProgressFor by rememberUpdatedState(localProgressFor)
    // One pass over chapters: both counts share the same progress lookups.
    val downloadCounts by remember(state.chapters) {
        derivedStateOf {
            val lookup = latestLocalProgressFor
            var running = 0
            var completed = 0
            for (chapter in state.chapters) {
                val progress = lookup(chapter.id)
                if (progress?.isRunning == true) running++
                if (progress?.isCompleted == true) completed++
            }
            running to completed
        }
    }
    val runningDownloadCount = downloadCounts.first
    val completedDownloadCount = downloadCounts.second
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
                            isLoadingBarVisible = state.isRefreshing || state.isLoading,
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
                            isLoadingBarVisible = state.isRefreshing || state.isLoading,
                            onBack = onBack,
                        ) {
                            RefreshIconButton(
                                isRefreshing = state.isRefreshing || state.isLoading,
                                onClick = onRefresh,
                                contentDescription = "Refresh details",
                            )
                            HeaderIconButton(
                                icon = AppIcons.Settings,
                                contentDescription = "Settings",
                                onClick = onOpenSettings,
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
                            FanaInlineBanner(
                                message = state.error,
                                actionLabel = "Retry",
                                onAction = onRefresh,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            )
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
                            reduceMotion = reduceMotion,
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
                                    // A source's description reads as its own text; lead it with the
                                    // series title so the paragraph names what it describes.
                                    text = if (title.isBlank()) details.description else "[$title] ${details.description}",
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
                            val skeletonPulse = rememberSkeletonPulse(reduceMotion)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem(
                                        fadeInSpec = if (reduceMotion) null else tween(180),
                                        placementSpec = null,
                                        fadeOutSpec = if (reduceMotion) null else tween(180),
                                    ),
                            ) {
                                // The loaded description block, clamped to the 4 lines it shows.
                                Column(modifier = Modifier.padding(bottom = 12.dp)) {
                                    repeat(4) { line ->
                                        FanaSkeletonText(
                                            style = MaterialTheme.typography.bodyMedium,
                                            pulse = skeletonPulse,
                                            widthFraction = if (line == 3) 0.6f else 1f,
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                                Spacer(Modifier.height(12.dp))
                                FanaSkeletonText(
                                    style = MaterialTheme.typography.titleMedium,
                                    pulse = skeletonPulse,
                                    widthFraction = 0.4f,
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                ) {
                                    FanaSkeleton(modifier = Modifier.height(34.dp).width(96.dp), pulse = skeletonPulse)
                                    FanaSkeleton(modifier = Modifier.height(34.dp).width(44.dp), pulse = skeletonPulse)
                                    FanaSkeleton(modifier = Modifier.height(34.dp).width(60.dp), pulse = skeletonPulse)
                                    FanaSkeleton(modifier = Modifier.height(34.dp).width(56.dp), pulse = skeletonPulse)
                                    FanaSkeleton(modifier = Modifier.height(34.dp).width(56.dp), pulse = skeletonPulse)
                                }
                                repeat(5) {
                                    ChapterSkeletonRow(pulse = skeletonPulse)
                                    HorizontalDivider(
                                        thickness = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                }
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
                                for (filterOption in CHAPTER_FILTERS) {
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
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = if (reduceMotion) null else tween(180),
                                        placementSpec = null,
                                        fadeOutSpec = if (reduceMotion) null else tween(180),
                                    ),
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
                                    onToggleRead = { onSetChaptersRead(setOf(chapter.id), cp?.completed != true) },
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
        FanaConfirmDialog(
            title = "Delete saved chapter?",
            message = "Delete offline pages for ${formatChapterLabel(ch)} from device storage?",
            confirmLabel = "Delete",
            onDismiss = { confirmDeleteLocalChapter = null },
            onConfirm = { onDeleteChapterLocal(ch.id) },
        )
    }

    if (confirmDeleteLocalSeries) {
        FanaConfirmDialog(
            title = "Delete saved chapters?",
            message = "Delete all offline saved chapters for ${title.ifBlank { "this series" }}?",
            confirmLabel = "Delete",
            onDismiss = { confirmDeleteLocalSeries = false },
            onConfirm = onDeleteSeriesLocal,
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun DetailsChapterRow(
    modifier: Modifier = Modifier,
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
    onToggleRead: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val label = remember(chapter) { formatChapterLabel(chapter) }
    val isRead = cp?.completed == true
    val toggleRead = rememberUpdatedState(onToggleRead)
    val dismissState = rememberSwipeToDismissBoxState(
        // Refusing every dismissal IS the spring-back; the row reports the flip in its status line.
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) toggleRead.value()
            false
        },
    )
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
        // Opaque, so the swipe hint drawn behind the row cannot show through.
        val rowBackground = if (selectionMode && selected) {
            lerp(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.secondaryContainer, 0.55f)
        } else {
            MaterialTheme.colorScheme.background
        }
        SwipeToDismissBox(
            modifier = modifier,
            state = dismissState,
            enableDismissFromStartToEnd = false,
            enableDismissFromEndToStart = !selectionMode,
            backgroundContent = {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (isRead) AppIcons.MarkUnread else AppIcons.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (isRead) "Mark unread" else "Mark read",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            },
        ) {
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
                                CustomAccessibilityAction(if (isRead) "Mark unread" else "Mark read") {
                                    onToggleRead()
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
    reduceMotion: Boolean,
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
                    if (details == null) {
                        // Stand-ins for the metadata rows that only exist once details arrive,
                        // in the same styles and gaps.
                        val pulse = rememberSkeletonPulse(reduceMotion)
                        FanaSkeletonText(
                            style = MaterialTheme.typography.bodyMedium,
                            pulse = pulse,
                            widthFraction = 0.55f,
                        )
                        FanaSkeletonText(
                            style = MaterialTheme.typography.labelMedium,
                            pulse = pulse,
                            widthFraction = 0.35f,
                        )
                        FanaSkeleton(
                            modifier = Modifier.fillMaxWidth(0.5f).height(24.dp),
                            pulse = pulse,
                        )
                    }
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
