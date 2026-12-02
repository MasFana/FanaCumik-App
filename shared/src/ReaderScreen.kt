package com.masfana.fanacumik

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val ReaderCanvasColor = Color(0xFF101115)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
internal fun ReaderScreen(
    state: ReaderUiState,
    settings: ReaderSettings,
    isAndroid: Boolean,
    imageController: ReaderImageController,
    settingsOpen: Boolean,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onBack: () -> Unit,
    onRetryManifest: () -> Unit,
    onSelectChapter: (Chapter) -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onRetryAutoNext: () -> Unit,
    onUpdateImagePlan: (visibleIndices: List<Int>, centerIndex: Float, targetSize: ImageTargetSize) -> Unit,
    onRetryPageSlot: (ReaderPageSlot) -> Unit,
    onVisiblePositionChanged: (pageIndex: Int, offsetFraction: Float, scrollPx: Float, threshold24DpPx: Float, isLeadingReady: Boolean) -> Unit,
    onForwardEndReached: (lastPageReady: Boolean) -> Unit,
    onBacktrackedFromEnd: () -> Unit,
    onRestoreCompleted: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
    onAutoScrollPlayingChange: (Boolean) -> Unit,
    onChaptersOverlayChange: (Boolean) -> Unit,
    onJumpToPage: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    onCycleReaderMode: () -> Unit,
    onToggleFullscreenShortcut: () -> Unit,
    onAppBackgrounded: () -> Unit,
    onUpdateWebtoonImagePlan: (flatPages: List<String>, visibleFlatPageIndices: List<Int>, viewportCenterFlatPageIndex: Float, targetSize: ImageTargetSize) -> Unit,
    onWebtoonActivePositionChanged: (chapterIndex: Int, pageIndex: Int, offsetFraction: Float, scrollPx: Float, threshold24DpPx: Float, isLeadingReady: Boolean) -> Unit,
    onLoadNextWebtoonSegment: () -> Unit,
    onRetryWebtoonSegment: (chapterId: String) -> Unit,
) {
    val mangaKey = state.mangaKey ?: return
    val currentChapter = state.currentChapter
    val pageStates by imageController.pageStates.collectAsState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var showJumpDialog by remember { mutableStateOf(false) }
    var dockOpen by remember(mangaKey) { mutableStateOf(false) }
    var dockInitialized by remember(mangaKey) { mutableStateOf(false) }
    var controlHasFocus by remember { mutableStateOf(false) }

    val chromeTracker = remember { ChromeVisibilityTracker() }
    val viewportFocusRequester = remember { FocusRequester() }

    ReaderPlatformEffect(
        fullscreen = settings.fullscreen,
        keepScreenOn = isAndroid && settings.keepScreenOn,
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                onAppBackgrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    PlatformBackHandler(enabled = true) {
        when {
            showJumpDialog -> showJumpDialog = false
            state.showChaptersOverlay -> onChaptersOverlayChange(false)
            settingsOpen -> onBack()
            else -> onBack()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ReaderCanvasColor)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.F11, Key.F -> {
                        if (!showJumpDialog && !settingsOpen) {
                            onToggleFullscreenShortcut()
                            true
                        } else false
                    }
                    Key.M -> {
                        if (!showJumpDialog && !settingsOpen) {
                            onCycleReaderMode()
                            true
                        } else false
                    }
                    Key.Escape -> {
                        when {
                            showJumpDialog -> {
                                showJumpDialog = false
                                true
                            }
                            state.showChaptersOverlay -> {
                                onChaptersOverlayChange(false)
                                true
                            }
                            settingsOpen -> false
                            !state.chromeVisible -> {
                                onChromeVisibleChange(true)
                                true
                            }
                            else -> {
                                onBack()
                                true
                            }
                        }
                    }
                    Key.Tab -> {
                        if (!state.chromeVisible && !showJumpDialog && !settingsOpen && !state.showChaptersOverlay) {
                            onChromeVisibleChange(true)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            },
    ) {
        val wideDockCapable = maxWidth >= 960.dp
        LaunchedEffect(wideDockCapable) {
            if (!dockInitialized) {
                dockInitialized = true
                dockOpen = wideDockCapable && !settings.fullscreen
            }
        }

        val effectiveChaptersOpen = if (wideDockCapable) dockOpen else state.showChaptersOverlay
        val modalOpen = showJumpDialog || settingsOpen || (!wideDockCapable && state.showChaptersOverlay)
        val suspendAutoHide = modalOpen || controlHasFocus || state.zoomActive || state.manifestError != null

        Row(modifier = Modifier.fillMaxSize()) {
            // Stable reader viewport container (chrome overlays inside, never resizing art viewport)
            // Stable edge-to-edge reader viewport container (chrome overlays inside, never resizing art viewport)
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .focusRequester(viewportFocusRequester)
                    .focusable(),
            ) {
                val rawWidthPx = with(density) { maxWidth.roundToPx() }.coerceAtLeast(128)
                val rawHeightPx = with(density) { maxHeight.roundToPx() }.coerceAtLeast(128)
                var committedTargetSize by remember {
                    mutableStateOf(computeBucketedImageSize(rawWidthPx, rawHeightPx, state.mode))
                }
                LaunchedEffect(rawWidthPx, rawHeightPx, state.mode) {
                    val next = computeBucketedImageSize(rawWidthPx, rawHeightPx, state.mode)
                    if (next != committedTargetSize) {
                        delay(150L)
                        committedTargetSize = next
                    }
                }

                when {
                    state.isLoadingManifest && state.pages.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(color = Color.White)
                                Text("Loading chapter", color = Color.White)
                            }
                        }
                    }
                    state.manifestError != null && state.pages.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(state.manifestError, color = Color.White)
                                Button(onClick = onRetryManifest, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                    state.pages.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("No readable pages for this chapter", color = Color.White)
                        }
                    }
                    state.mode == ReaderMode.WEBTOON -> {
                        WebtoonReaderViewport(
                            state = state,
                            settings = settings,
                            targetSize = committedTargetSize,
                            viewportHeightPx = rawHeightPx,
                            pageStates = pageStates,
                            suspendAutoHide = suspendAutoHide,
                            chromeTracker = chromeTracker,
                            onUpdateImagePlan = onUpdateImagePlan,
                            onRetryPageSlot = onRetryPageSlot,
                            onVisiblePositionChanged = onVisiblePositionChanged,
                            onForwardEndReached = onForwardEndReached,
                            onBacktrackedFromEnd = onBacktrackedFromEnd,
                            onRestoreCompleted = onRestoreCompleted,
                            onChromeVisibleChange = onChromeVisibleChange,
                            onToggleChrome = onToggleChrome,
                            onAutoScrollPlayingChange = onAutoScrollPlayingChange,
                            onZoomChange = onZoomChange,
                            onNextChapterManual = onNextChapter,
                            onRetryAutoNext = onRetryAutoNext,
                            onUpdateWebtoonImagePlan = onUpdateWebtoonImagePlan,
                            onWebtoonActivePositionChanged = onWebtoonActivePositionChanged,
                            onLoadNextWebtoonSegment = onLoadNextWebtoonSegment,
                            onRetryWebtoonSegment = onRetryWebtoonSegment,
                        )
                    }
                    else -> {
                        PagedReaderViewport(
                            state = state,
                            settings = settings,
                            targetSize = committedTargetSize,
                            pageStates = pageStates,
                            suspendAutoHide = suspendAutoHide,
                            chromeTracker = chromeTracker,
                            onUpdateImagePlan = onUpdateImagePlan,
                            onRetryPageSlot = onRetryPageSlot,
                            onVisiblePositionChanged = onVisiblePositionChanged,
                            onForwardEndReached = onForwardEndReached,
                            onBacktrackedFromEnd = onBacktrackedFromEnd,
                            onRestoreCompleted = onRestoreCompleted,
                            onChromeVisibleChange = onChromeVisibleChange,
                            onToggleChrome = onToggleChrome,
                            onZoomChange = onZoomChange,
                            onAutoScrollPlayingChange = onAutoScrollPlayingChange,
                            onNextChapterManual = onNextChapter,
                            onRetryAutoNext = onRetryAutoNext,
                        )
                    }
                }

                // Thin reading progress bar along bottom edge
                if (state.pages.isNotEmpty()) {
                    val targetFraction = ((state.currentPageIndex + 1).toFloat() / state.pages.size.toFloat()).coerceIn(0f, 1f)
                    val progressFraction by animateFloatAsState(
                        targetValue = targetFraction,
                        animationSpec = if (settings.reduceMotion) tween(0) else tween(150),
                        label = "reader_progress",
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .background(Color.White.copy(alpha = 0.12f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progressFraction)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }

                // Overlaid reader chrome (top bar slides up, bottom bar slides down; removed from tree/hit-test when hidden)
                ReaderChromeOverlay(
                    visible = state.chromeVisible,
                    state = state,
                    mangaKey = mangaKey,
                    currentChapter = currentChapter,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    reduceMotion = settings.reduceMotion,
                    fullscreen = settings.fullscreen,
                    onBack = onBack,
                    onToggleChapters = {
                        if (wideDockCapable) {
                            dockOpen = !dockOpen
                        } else {
                            onChaptersOverlayChange(!state.showChaptersOverlay)
                        }
                    },
                    onPreviousChapter = onPreviousChapter,
                    onNextChapter = onNextChapter,
                    onToggleAutoScroll = {
                        val currentUrl = state.pages.getOrNull(state.currentPageIndex)
                        val ready = currentUrl != null && pageStates[
                            ReaderImageKey(currentUrl, committedTargetSize.width, committedTargetSize.height),
                        ] is PageImageState.Ready
                        if (state.autoScrollPlaying) {
                            onAutoScrollPlayingChange(false)
                        } else if (ready) {
                            onAutoScrollPlayingChange(true)
                        }
                    },
                    onToggleZoom = { onZoomChange(!state.zoomActive) },
                    onCycleMode = onCycleReaderMode,
                    onToggleFullscreen = onToggleFullscreenShortcut,
                    onJumpToPage = onJumpToPage,
                    onOpenJump = {
                        onAutoScrollPlayingChange(false)
                        showJumpDialog = true
                    },
                    onOpenSettings = onOpenSettings,
                    onRetryManifest = onRetryManifest,
                    onControlFocusChange = { controlHasFocus = it },
                )
            }

            if (wideDockCapable && effectiveChaptersOpen) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.width(280.dp).fillMaxHeight().safeDrawingPadding(),
                ) {
                    ReaderChapterListContent(
                        chapters = state.chapters,
                        currentChapterId = currentChapter?.id,
                        historyByChapterId = state.historyByChapterId,
                        onSelectChapter = onSelectChapter,
                        onClose = { dockOpen = false },
                    )
                }
            }
        }

        if (!wideDockCapable && state.showChaptersOverlay) {
            ModalBottomSheet(onDismissRequest = { onChaptersOverlayChange(false) }) {
                ReaderChapterListContent(
                    chapters = state.chapters,
                    currentChapterId = currentChapter?.id,
                    historyByChapterId = state.historyByChapterId,
                    onSelectChapter = onSelectChapter,
                    onClose = { onChaptersOverlayChange(false) },
                )
            }
        }

        if (showJumpDialog && state.pages.isNotEmpty()) {
            JumpToPageDialog(
                currentPageOneBased = state.currentPageIndex + 1,
                pageCount = state.pages.size,
                onDismiss = { showJumpDialog = false },
                onConfirm = { oneBased ->
                    showJumpDialog = false
                    onJumpToPage(oneBased - 1)
                },
            )
        }
    }
}

@Composable
private fun PagedReaderViewport(
    state: ReaderUiState,
    settings: ReaderSettings,
    targetSize: ImageTargetSize,
    pageStates: Map<ReaderImageKey, PageImageState>,
    suspendAutoHide: Boolean,
    chromeTracker: ChromeVisibilityTracker,
    onUpdateImagePlan: (List<Int>, Float, ImageTargetSize) -> Unit,
    onRetryPageSlot: (ReaderPageSlot) -> Unit,
    onVisiblePositionChanged: (Int, Float, Float, Float, Boolean) -> Unit,
    onForwardEndReached: (Boolean) -> Unit,
    onBacktrackedFromEnd: () -> Unit,
    onRestoreCompleted: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
    onAutoScrollPlayingChange: (Boolean) -> Unit,
    onNextChapterManual: () -> Unit,
    onRetryAutoNext: () -> Unit,
) {
    val chapter = state.currentChapter ?: return
    val pages = state.pages
    val pagerState = rememberPagerState(
        initialPage = state.currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
        pageCount = { pages.size },
    )
    val scope = rememberCoroutineScope()
    val platformContext = LocalPlatformContext.current
    val density = LocalDensity.current
    val threshold24DpPx = with(density) { 24.dp.toPx() }
    val latestPageStates by rememberUpdatedState(pageStates)
    val latestState by rememberUpdatedState(state)
    val latestSettings by rememberUpdatedState(settings)
    val latestOnAutoScrollPlayingChange by rememberUpdatedState(onAutoScrollPlayingChange)
    val latestOnForwardEndReached by rememberUpdatedState(onForwardEndReached)
    val latestOnChromeVisibleChange by rememberUpdatedState(onChromeVisibleChange)
    val latestTargetSize by rememberUpdatedState(targetSize)
    var lastSettledPage by remember(chapter.id, state.mode) { mutableStateOf(pagerState.currentPage) }
    var panOffset by remember(chapter.id, pagerState.currentPage, state.zoomActive) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(state.restoreGeneration, state.restoreTarget) {
        val target = state.restoreTarget ?: return@LaunchedEffect
        val clamped = target.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        if (pagerState.currentPage != clamped) {
            pagerState.scrollToPage(clamped)
        }
        lastSettledPage = clamped
        if (!target.isRereadPending) {
            onRestoreCompleted()
        }
    }

    LaunchedEffect(pagerState, chapter.id, targetSize, settings.prefetch, pages) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page ->
                onUpdateImagePlan(listOf(page), page.toFloat(), targetSize)
            }
    }

    // Track user page turns for auto-hide, zoom reset, backtrack from end, and checkpoint saving
    LaunchedEffect(pagerState, pages, targetSize) {
        snapshotFlow {
            Triple(pagerState.settledPage, pagerState.isScrollInProgress, latestPageStates)
        }.collect { (settled, scrolling, map) ->
            if (scrolling) {
                onZoomChange(false)
            }
            val delta = settled - lastSettledPage
            if (delta != 0) {
                onZoomChange(false)
                if (delta < 0) onBacktrackedFromEnd()
                val nextChrome = chromeTracker.onPagedTurn(
                    logicalPageDelta = delta,
                    autoHideEnabled = latestSettings.autoHideControls,
                    suspended = suspendAutoHide,
                    currentlyVisible = latestState.chromeVisible,
                )
                if (nextChrome != latestState.chromeVisible) {
                    latestOnChromeVisibleChange(nextChrome)
                }
                lastSettledPage = settled
            }
            val url = pages.getOrNull(settled)
            val ready = url != null && map[ReaderImageKey(url, targetSize.width, targetSize.height)] is PageImageState.Ready
            if (ready) {
                onVisiblePositionChanged(settled, 0f, 0f, threshold24DpPx, true)
            }
        }
    }

    // Detect forward swipe attempt past last page
    LaunchedEffect(pagerState, pages, targetSize) {
        var sawForwardPullAtEnd = false
        snapshotFlow {
            Triple(pagerState.currentPage, pagerState.currentPageOffsetFraction, pagerState.isScrollInProgress)
        }.collect { (cur, offsetFrac, scrolling) ->
            if (cur == pages.lastIndex && scrolling && offsetFrac > 0.02f) {
                sawForwardPullAtEnd = true
            } else if (!scrolling && sawForwardPullAtEnd && cur == pages.lastIndex) {
                sawForwardPullAtEnd = false
                val url = pages.getOrNull(cur)
                val ready = url != null && latestPageStates[ReaderImageKey(url, targetSize.width, targetSize.height)] is PageImageState.Ready
                latestOnForwardEndReached(ready)
            }
        }
    }

    // Paged auto-scroll timer
    LaunchedEffect(state.autoScrollPlaying, pagerState.settledPage, settings.autoScrollSeconds, pages, targetSize) {
        if (!state.autoScrollPlaying) return@LaunchedEffect
        val settled = pagerState.settledPage
        val url = pages.getOrNull(settled) ?: return@LaunchedEffect
        val key = ReaderImageKey(url, targetSize.width, targetSize.height)
        val curState = snapshotFlow { latestPageStates[key] }
            .first { it is PageImageState.Ready || it is PageImageState.Error }
        if (curState is PageImageState.Error) {
            latestOnAutoScrollPlayingChange(false)
            return@LaunchedEffect
        }
        delay(latestSettings.autoScrollSeconds * 1000L)
        if (!latestState.autoScrollPlaying) return@LaunchedEffect
        if (settled < pages.lastIndex) {
            val nextUrl = pages[settled + 1]
            val nextState = latestPageStates[ReaderImageKey(nextUrl, latestTargetSize.width, latestTargetSize.height)]
            if (nextState is PageImageState.Error) {
                latestOnAutoScrollPlayingChange(false)
            } else {
                pagerState.animateScrollToPage(settled + 1)
            }
        } else {
            latestOnForwardEndReached(true)
        }
    }

    fun stepPage(delta: Int) {
        latestOnAutoScrollPlayingChange(false)
        val target = pagerState.currentPage + delta
        if (target < 0) return
        if (target >= pages.size) {
            val url = pages.getOrNull(pages.lastIndex)
            val ready = url != null && latestPageStates[ReaderImageKey(url, latestTargetSize.width, latestTargetSize.height)] is PageImageState.Ready
            latestOnForwardEndReached(ready)
            return
        }
        if (delta < 0) onBacktrackedFromEnd()
        scope.launch {
            if (latestSettings.reduceMotion) {
                pagerState.scrollToPage(target)
            } else {
                pagerState.animateScrollToPage(target)
            }
        }
    }

    val pagedNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && (available.x != 0f || available.y != 0f)) {
                    if (latestState.autoScrollPlaying) {
                        latestOnAutoScrollPlayingChange(false)
                    }
                }
                return Offset.Zero
            }
        }
    }

    val isRtl = state.mode == ReaderMode.PAGED_RTL
    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(pagedNestedScroll)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val isInteraction = event.type == PointerEventType.Press ||
                            event.type == PointerEventType.Scroll ||
                            (event.type == PointerEventType.Move && event.changes.any { it.pressed })
                        if (isInteraction && latestState.autoScrollPlaying) {
                            latestOnAutoScrollPlayingChange(false)
                        }
                    }
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        stepPage(if (isRtl) 1 else -1)
                        true
                    }
                    Key.DirectionRight, Key.Spacebar -> {
                        stepPage(if (isRtl && event.key == Key.DirectionRight) -1 else 1)
                        true
                    }
                    else -> false
                }
            },
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            HorizontalPager(
                state = pagerState,
                reverseLayout = isRtl,
                beyondViewportPageCount = 0,
                userScrollEnabled = !state.zoomActive,
                key = { idx -> "${chapter.id}:$idx" },
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val url = pages[index]
                val key = ReaderImageKey(url, targetSize.width, targetSize.height)
                val imgState = pageStates[key] ?: PageImageState.Idle

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("Previous page") {
                                    stepPage(-1)
                                    true
                                },
                                CustomAccessibilityAction("Next page") {
                                    stepPage(1)
                                    true
                                },
                                CustomAccessibilityAction("Show controls") {
                                    onChromeVisibleChange(true)
                                    true
                                },
                            )
                        }
                        .pointerInput(index, state.zoomActive) {
                            detectTapGestures(
                                onDoubleTap = {
                                    onAutoScrollPlayingChange(false)
                                    onZoomChange(!state.zoomActive)
                                },
                                onTap = { tapOffset ->
                                    onAutoScrollPlayingChange(false)
                                    if (state.zoomActive) {
                                        onToggleChrome()
                                    } else {
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val relX = tapOffset.x / w
                                        when {
                                            relX < 0.28f -> stepPage(if (isRtl) 1 else -1)
                                            relX > 0.72f -> stepPage(if (isRtl) -1 else 1)
                                            else -> onToggleChrome()
                                        }
                                    }
                                },
                            )
                        }
                        .then(
                            if (state.zoomActive) {
                                Modifier.pointerInput(index, state.zoomActive) {
                                    detectTransformGestures { _, pan, _, _ ->
                                        val maxPanX = size.width * 0.5f
                                        val maxPanY = size.height * 0.5f
                                        panOffset = Offset(
                                            x = (panOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                            y = (panOffset.y + pan.y).coerceIn(-maxPanY, maxPanY),
                                        )
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (imgState) {
                            PageImageState.Idle, PageImageState.Loading -> {
                                CircularProgressIndicator(color = Color.White)
                            }
                            is PageImageState.Error -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(24.dp),
                                ) {
                                    Text(imgState.message, color = Color.White)
                                    Button(
                                        onClick = { onRetryPageSlot(ReaderPageSlot(chapter.id, index)) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    ) {
                                        Text("Retry page ${index + 1}")
                                    }
                                }
                            }
                            is PageImageState.Ready -> {
                                val scale = if (state.zoomActive) 2f else 1f
                                Image(
                                    painter = imgState.image.asPainter(platformContext),
                                    contentDescription = "Page ${index + 1} of ${pages.size}",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                            translationX = if (state.zoomActive) panOffset.x else 0f
                                            translationY = if (state.zoomActive) panOffset.y else 0f
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (state.chapterEndReached) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(16.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                ChapterEndPanel(
                    state = state,
                    settings = settings,
                    onNextChapter = onNextChapterManual,
                    onRetryAutoNext = onRetryAutoNext,
                    onDismissEnd = onBacktrackedFromEnd,
                )
            }
        }
    }
}

@Composable
private fun WebtoonReaderViewport(
    state: ReaderUiState,
    settings: ReaderSettings,
    targetSize: ImageTargetSize,
    viewportHeightPx: Int,
    pageStates: Map<ReaderImageKey, PageImageState>,
    suspendAutoHide: Boolean,
    chromeTracker: ChromeVisibilityTracker,
    onUpdateImagePlan: (List<Int>, Float, ImageTargetSize) -> Unit,
    onRetryPageSlot: (ReaderPageSlot) -> Unit,
    onVisiblePositionChanged: (Int, Float, Float, Float, Boolean) -> Unit,
    onForwardEndReached: (Boolean) -> Unit,
    onBacktrackedFromEnd: () -> Unit,
    onRestoreCompleted: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
    onAutoScrollPlayingChange: (Boolean) -> Unit,
    onNextChapterManual: () -> Unit,
    onRetryAutoNext: () -> Unit,
    onUpdateWebtoonImagePlan: (flatPages: List<String>, visibleFlatPageIndices: List<Int>, viewportCenterFlatPageIndex: Float, targetSize: ImageTargetSize) -> Unit,
    onWebtoonActivePositionChanged: (chapterIndex: Int, pageIndex: Int, offsetFraction: Float, scrollPx: Float, threshold24DpPx: Float, isLeadingReady: Boolean) -> Unit,
    onLoadNextWebtoonSegment: () -> Unit,
    onRetryWebtoonSegment: (chapterId: String) -> Unit,
) {
    val chapter = state.currentChapter ?: return
    val segments = remember(state.webtoonSegments, state.currentChapter, state.currentChapterIndex, state.pages) {
        if (state.webtoonSegments.isNotEmpty()) {
            state.webtoonSegments
        } else if (state.pages.isNotEmpty()) {
            listOf(ReaderChapterSegment(chapterIndex = state.currentChapterIndex, chapter = chapter, pages = state.pages))
        } else {
            emptyList()
        }
    }
    val lastSeg = segments.lastOrNull()
    val hasMoreChaptersAfterLast = lastSeg != null && (lastSeg.chapterIndex - 1) in state.chapters.indices
    val flatItems = remember(segments, hasMoreChaptersAfterLast) {
        buildWebtoonFlatItems(segments, hasMoreChaptersAfterLast)
    }
    val flatPages = remember(flatItems) {
        flatItems.filterIsInstance<WebtoonFlatItem.Page>().map { it.url }
    }
    val flatIndexToPageIndex = remember(flatItems) {
        buildMap {
            var p = 0
            flatItems.forEachIndexed { idx, item ->
                if (item is WebtoonFlatItem.Page) {
                    put(idx, p)
                    p++
                }
            }
        }
    }

    val listState = rememberLazyListState()
    val platformContext = LocalPlatformContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val threshold24DpPx = with(density) { 24.dp.toPx() }
    val autoScrollStepper = remember { WebtoonAutoScrollStepper() }

    var cumulativeScrollPx by remember(state.mangaKey) { mutableFloatStateOf(0f) }
    var userMovedDuringRestore by remember(state.restoreGeneration) { mutableStateOf(false) }
    var zoomPanX by remember(chapter.id, state.zoomActive) { mutableFloatStateOf(0f) }

    val latestFlatItems by rememberUpdatedState(flatItems)
    val latestFlatPages by rememberUpdatedState(flatPages)
    val latestFlatIndexToPageIndex by rememberUpdatedState(flatIndexToPageIndex)
    val latestPageStates by rememberUpdatedState(pageStates)
    val latestState by rememberUpdatedState(state)
    val latestSettings by rememberUpdatedState(settings)
    val latestSegments by rememberUpdatedState(segments)
    val latestTargetSize by rememberUpdatedState(targetSize)
    val latestOnAutoScrollPlayingChange by rememberUpdatedState(onAutoScrollPlayingChange)
    val latestOnForwardEndReached by rememberUpdatedState(onForwardEndReached)
    val latestOnLoadNextWebtoonSegment by rememberUpdatedState(onLoadNextWebtoonSegment)
    val latestOnBacktrackedFromEnd by rememberUpdatedState(onBacktrackedFromEnd)
    val latestOnChromeVisibleChange by rememberUpdatedState(onChromeVisibleChange)

    // Initial restore jump + single measured offset correction
    LaunchedEffect(state.restoreGeneration, state.restoreTarget) {
        val target = state.restoreTarget ?: return@LaunchedEffect
        val targetFlatIdx = snapshotFlow {
            val items = latestFlatItems
            val chIdx = latestState.currentChapterIndex
            val seg = latestSegments.firstOrNull { it.chapterIndex == chIdx }
            val pageCount = seg?.pages?.size ?: latestState.pages.size
            if (pageCount <= 0) {
                -1
            } else {
                val clamped = target.pageIndex.coerceIn(0, pageCount - 1)
                resolveWebtoonScrollTarget(items, chIdx, clamped)
            }
        }.first { it >= 0 }
        listState.scrollToItem(targetFlatIdx, 0)
        if (target.isRereadPending) return@LaunchedEffect

        if (target.offsetFraction > 0f) {
            val measuredHeight = snapshotFlow {
                val layout = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetFlatIdx }
                val pageItem = latestFlatItems.getOrNull(targetFlatIdx) as? WebtoonFlatItem.Page
                val url = pageItem?.url
                val sz = latestTargetSize
                val ready = url != null && latestPageStates[ReaderImageKey(url, sz.width, sz.height)] is PageImageState.Ready
                if (ready && layout != null && layout.size > 1) layout.size else null
            }.first { it != null }
            if (measuredHeight != null && !userMovedDuringRestore) {
                val px = computeRestoreScrollOffsetPx(target.offsetFraction, measuredHeight)
                listState.scrollToItem(targetFlatIdx, px)
                onRestoreCompleted()
            }
        } else {
            onRestoreCompleted()
        }
    }

    // Plan visible image targets and trigger next segment loading
    LaunchedEffect(listState, targetSize, settings.prefetch) {
        snapshotFlow {
            val pagesNow = latestFlatPages
            val indexMap = latestFlatIndexToPageIndex
            val visibleInfos = listState.layoutInfo.visibleItemsInfo
            val visibleFlatIndices = visibleInfos.map { it.index }
            val visiblePageIndices = visibleFlatIndices.mapNotNull { indexMap[it] }
            val centerIdx = if (visiblePageIndices.isEmpty()) 0f else visiblePageIndices.average().toFloat()
            val center = kotlin.math.round(centerIdx * 4f) / 4f
            val lastVisibleFlatIdx = visibleFlatIndices.maxOrNull() ?: -1
            Triple(visiblePageIndices, center, lastVisibleFlatIdx to pagesNow.size)
        }
            .distinctUntilChanged()
            .collect { (visiblePageIndices, center, lastAndSize) ->
                val (lastVisibleFlatIdx, _) = lastAndSize
                val pagesNow = latestFlatPages
                val itemsNow = latestFlatItems
                if (visiblePageIndices.isNotEmpty() && pagesNow.isNotEmpty()) {
                    onUpdateWebtoonImagePlan(pagesNow, visiblePageIndices, center, targetSize)
                }
                val triggerMargin = if (latestSettings.prefetch) 3 else 1
                if (lastVisibleFlatIdx >= 0 && itemsNow.isNotEmpty() && lastVisibleFlatIdx >= itemsNow.lastIndex - triggerMargin) {
                    latestOnLoadNextWebtoonSegment()
                }
            }
    }

    // Capture checkpoints on leading ready item and update active chapter
    LaunchedEffect(listState, targetSize) {
        snapshotFlow {
            val items = latestFlatItems
            val states = latestPageStates
            val metrics = listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                val pageItem = items.getOrNull(info.index) as? WebtoonFlatItem.Page ?: return@mapNotNull null
                val ready = states[ReaderImageKey(pageItem.url, targetSize.width, targetSize.height)] is PageImageState.Ready
                WebtoonVisibleItemMetrics(
                    index = info.index,
                    offsetPx = info.offset,
                    sizePx = info.size,
                    isReady = ready,
                )
            }
            Triple(metrics, listState.canScrollForward, cumulativeScrollPx)
        }.collect { (metrics, canForward, scrollPx) ->
            val captured = captureWebtoonCheckpoint(metrics)
            if (captured != null) {
                val pageItem = latestFlatItems.getOrNull(captured.pageIndex) as? WebtoonFlatItem.Page
                if (pageItem != null) {
                    onWebtoonActivePositionChanged(
                        pageItem.chapterIndex,
                        pageItem.pageIndex,
                        captured.offsetFraction,
                        scrollPx,
                        threshold24DpPx,
                        true,
                    )
                }
            }
            if (canForward && latestState.chapterEndReached) {
                latestOnBacktrackedFromEnd()
            }
        }
    }

    // Webtoon frame-accurate auto-scroll
    LaunchedEffect(state.autoScrollPlaying, settings.autoScrollSeconds, viewportHeightPx, targetSize) {
        if (!state.autoScrollPlaying) {
            autoScrollStepper.reset()
            return@LaunchedEffect
        }
        autoScrollStepper.reset()
        var lastNanos = 0L
        while (latestState.autoScrollPlaying) {
            withFrameNanos { frameNanos ->
                val deltaNanos = if (lastNanos == 0L) 0L else (frameNanos - lastNanos)
                lastNanos = frameNanos
                val items = latestFlatItems
                val states = latestPageStates
                val curSettings = latestSettings
                val curState = latestState
                val curSegments = latestSegments
                val sz = latestTargetSize

                val visibleInfos = listState.layoutInfo.visibleItemsInfo
                val hasError = visibleInfos.any { info ->
                    val pageItem = items.getOrNull(info.index) as? WebtoonFlatItem.Page ?: return@any false
                    states[ReaderImageKey(pageItem.url, sz.width, sz.height)] is PageImageState.Error
                }
                if (hasError) {
                    latestOnAutoScrollPlayingChange(false)
                    return@withFrameNanos
                }

                val lastVisibleFlatIdx = visibleInfos.maxOfOrNull { it.index } ?: -1
                val lastVisibleFlat = items.getOrNull(lastVisibleFlatIdx)
                val nextFlat = if (lastVisibleFlatIdx >= 0) items.getOrNull(lastVisibleFlatIdx + 1) else null

                val dividerItem = (lastVisibleFlat as? WebtoonFlatItem.Divider)
                    ?: (nextFlat as? WebtoonFlatItem.Divider)

                var nextSlotLoading = false
                if (!curSettings.autoNext && lastVisibleFlat is WebtoonFlatItem.Divider) {
                    latestOnAutoScrollPlayingChange(false)
                    return@withFrameNanos
                }
                if (dividerItem != null && curSettings.autoNext) {
                    val seg = dividerItem.nextSegment
                    when {
                        seg.isLoading -> {
                            nextSlotLoading = true
                        }
                        seg.error != null || seg.isUnavailable -> {
                            latestOnAutoScrollPlayingChange(false)
                            return@withFrameNanos
                        }
                        else -> {
                            val firstUrl = seg.pages.firstOrNull()
                            val firstState = if (firstUrl != null) {
                                states[ReaderImageKey(firstUrl, sz.width, sz.height)]
                            } else null
                            if (firstState is PageImageState.Error) {
                                latestOnAutoScrollPlayingChange(false)
                                return@withFrameNanos
                            }
                            if (firstState == null || firstState is PageImageState.Idle || firstState is PageImageState.Loading) {
                                nextSlotLoading = true
                            }
                        }
                    }
                } else if (nextFlat is WebtoonFlatItem.Page) {
                    val nextState = states[ReaderImageKey(nextFlat.url, sz.width, sz.height)]
                    if (nextState == null || nextState is PageImageState.Idle || nextState is PageImageState.Loading) {
                        nextSlotLoading = true
                    }
                }

                val segLast = curSegments.lastOrNull()
                val hasMoreAfterLast = segLast != null && (segLast.chapterIndex - 1) in curState.chapters.indices
                if (!listState.canScrollForward) {
                    if (!hasMoreAfterLast) {
                        val lastUrl = latestFlatPages.lastOrNull()
                        val lastReady = lastUrl != null && states[ReaderImageKey(lastUrl, sz.width, sz.height)] is PageImageState.Ready
                        latestOnForwardEndReached(lastReady)
                        latestOnAutoScrollPlayingChange(false)
                    } else if (!curSettings.autoNext) {
                        latestOnAutoScrollPlayingChange(false)
                    } else {
                        latestOnLoadNextWebtoonSegment()
                    }
                    return@withFrameNanos
                }

                val stepPx = autoScrollStepper.stepFrame(
                    deltaNanos = deltaNanos,
                    viewportHeightPx = viewportHeightPx,
                    secondsPerScreen = curSettings.autoScrollSeconds,
                    nextSlotLoading = nextSlotLoading,
                )
                if (stepPx > 0) {
                    val consumed = listState.dispatchRawDelta(stepPx.toFloat())
                    cumulativeScrollPx += consumed
                    if (!listState.canScrollForward) {
                        if (!hasMoreAfterLast) {
                            val lastUrl = latestFlatPages.lastOrNull()
                            val lastReady = lastUrl != null && states[ReaderImageKey(lastUrl, sz.width, sz.height)] is PageImageState.Ready
                            latestOnForwardEndReached(lastReady)
                            latestOnAutoScrollPlayingChange(false)
                        } else if (curSettings.autoNext) {
                            latestOnLoadNextWebtoonSegment()
                        }
                    }
                }
            }
        }
    }

    val nestedScroll = remember(suspendAutoHide) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    userMovedDuringRestore = true
                    latestOnAutoScrollPlayingChange(false)
                    val forwardDelta = -available.y
                    cumulativeScrollPx += forwardDelta
                    val curState = latestState
                    val nextChrome = chromeTracker.onWebtoonScrollDelta(
                        deltaPx = forwardDelta,
                        density = density.density,
                        autoHideEnabled = latestSettings.autoHideControls,
                        suspended = suspendAutoHide,
                        currentlyVisible = curState.chromeVisible,
                    )
                    if (nextChrome != curState.chromeVisible) {
                        latestOnChromeVisibleChange(nextChrome)
                    }
                    if (forwardDelta < -12f) {
                        latestOnBacktrackedFromEnd()
                    }
                    if (forwardDelta > 0f && !listState.canScrollForward) {
                        val segLast = latestSegments.lastOrNull()
                        val hasMoreAfterLast = segLast != null && (segLast.chapterIndex - 1) in curState.chapters.indices
                        if (hasMoreAfterLast) {
                            latestOnLoadNextWebtoonSegment()
                        } else {
                            val lastUrl = latestFlatPages.lastOrNull()
                            val sz = latestTargetSize
                            val lastReady = lastUrl != null && latestPageStates[
                                ReaderImageKey(lastUrl, sz.width, sz.height),
                            ] is PageImageState.Ready
                            latestOnForwardEndReached(lastReady)
                        }
                    }
                }
                return Offset.Zero
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(nestedScroll)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val isInteraction = event.type == PointerEventType.Press ||
                            event.type == PointerEventType.Scroll ||
                            (event.type == PointerEventType.Move && event.changes.any { it.pressed })
                        if (isInteraction && latestState.autoScrollPlaying) {
                            latestOnAutoScrollPlayingChange(false)
                        }
                    }
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.PageDown, Key.DirectionDown, Key.Spacebar -> {
                        latestOnAutoScrollPlayingChange(false)
                        scope.launch {
                            if (!listState.canScrollForward) {
                                val segLast = latestSegments.lastOrNull()
                                val hasMoreAfterLast = segLast != null && (segLast.chapterIndex - 1) in latestState.chapters.indices
                                if (hasMoreAfterLast) {
                                    latestOnLoadNextWebtoonSegment()
                                } else {
                                    val lastUrl = latestFlatPages.lastOrNull()
                                    val sz = latestTargetSize
                                    val lastReady = lastUrl != null && latestPageStates[
                                        ReaderImageKey(lastUrl, sz.width, sz.height),
                                    ] is PageImageState.Ready
                                    latestOnForwardEndReached(lastReady)
                                }
                            } else if (latestSettings.reduceMotion) {
                                listState.scrollBy(viewportHeightPx * 0.85f)
                            } else {
                                listState.animateScrollBy(viewportHeightPx * 0.85f)
                            }
                        }
                        true
                    }
                    Key.PageUp, Key.DirectionUp -> {
                        latestOnAutoScrollPlayingChange(false)
                        latestOnBacktrackedFromEnd()
                        scope.launch {
                            if (latestSettings.reduceMotion) {
                                listState.scrollBy(-viewportHeightPx * 0.85f)
                            } else {
                                listState.animateScrollBy(-viewportHeightPx * 0.85f)
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(state.zoomActive) {
                detectTapGestures(
                    onDoubleTap = {
                        latestOnAutoScrollPlayingChange(false)
                        onZoomChange(!state.zoomActive)
                    },
                    onTap = {
                        latestOnAutoScrollPlayingChange(false)
                        onToggleChrome()
                    },
                )
            }
            .then(
                if (state.zoomActive) {
                    Modifier.pointerInput(chapter.id, state.zoomActive) {
                        detectHorizontalDragGestures { _, dragAmount ->
                            val maxPan = size.width * 0.5f
                            zoomPanX = (zoomPanX + dragAmount).coerceIn(-maxPan, maxPan)
                        }
                    }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        val zoomScale = if (state.zoomActive) 2f else 1f
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 112.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = if (state.zoomActive) zoomPanX else 0f
                },
        ) {
            items(
                items = flatItems,
                key = { item ->
                    when (item) {
                        is WebtoonFlatItem.Page -> "page:${item.chapter.id}:${item.pageIndex}"
                        is WebtoonFlatItem.Divider -> "divider:${item.prevChapter.id}:${item.nextSegment.chapter.id}"
                        is WebtoonFlatItem.EndFooter -> "end_footer:${item.lastChapter.id}"
                    }
                },
            ) { item ->
                when (item) {
                    is WebtoonFlatItem.Page -> {
                        val key = ReaderImageKey(item.url, targetSize.width, targetSize.height)
                        val imgState = pageStates[key] ?: PageImageState.Idle
                        val aspect = if (imgState is PageImageState.Ready) {
                            imgState.widthPx.toFloat() / imgState.heightPx.toFloat().coerceAtLeast(1f)
                        } else {
                            2f / 3f
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(aspect)
                                .background(Color(0xFF1B1B22)),
                            contentAlignment = Alignment.Center,
                        ) {
                            when (imgState) {
                                PageImageState.Idle, PageImageState.Loading -> {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        CircularProgressIndicator(color = Color.White)
                                        Text(
                                            text = "Page ${item.pageIndex + 1} / ${item.pageCount}",
                                            color = Color.White.copy(alpha = 0.7f),
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                                is PageImageState.Error -> {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.padding(16.dp),
                                    ) {
                                        Text(imgState.message, color = Color.White)
                                        Button(
                                            onClick = { onRetryPageSlot(ReaderPageSlot(item.chapter.id, item.pageIndex)) },
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                        ) {
                                            Text("Retry page ${item.pageIndex + 1}")
                                        }
                                    }
                                }
                                is PageImageState.Ready -> {
                                    if (imgState.hdTiles.isNotEmpty()) {
                                        Column(modifier = Modifier.fillMaxSize()) {
                                            imgState.hdTiles.forEachIndexed { tileIdx, tile ->
                                                Image(
                                                    bitmap = tile,
                                                    contentDescription = if (tileIdx == 0) "Page ${item.pageIndex + 1} of ${item.pageCount}" else null,
                                                    contentScale = ContentScale.FillWidth,
                                                    filterQuality = FilterQuality.High,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .aspectRatio(tile.width.toFloat() / tile.height.toFloat()),
                                                )
                                            }
                                        }
                                    } else {
                                        Image(
                                            painter = imgState.image.asPainter(platformContext),
                                            contentDescription = "Page ${item.pageIndex + 1} of ${item.pageCount}",
                                            contentScale = ContentScale.FillWidth,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    is WebtoonFlatItem.Divider -> {
                        ChapterTransitionDivider(
                            prevChapter = item.prevChapter,
                            nextSegment = item.nextSegment,
                            onRetry = { onRetryWebtoonSegment(item.nextSegment.chapter.id) },
                        )
                    }
                    is WebtoonFlatItem.EndFooter -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "End of available chapters",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterTransitionDivider(
    prevChapter: Chapter,
    nextSegment: ReaderChapterSegment,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalDivider(color = Color.White.copy(alpha = 0.16f))
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Finished: ${formatChapterLabel(prevChapter)}",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.65f),
        )
        Text(
            text = "Next: ${formatChapterLabel(nextSegment.chapter)}",
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
        )
        when {
            nextSegment.isLoading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "Loading chapter…",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                }
            }
            nextSegment.isUnavailable -> {
                Text(
                    text = "No readable pages for this chapter",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.72f),
                )
            }
            nextSegment.error != null -> {
                Text(
                    text = nextSegment.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.85f),
                )
                Button(
                    onClick = onRetry,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Retry")
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.16f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChapterEndPanel(
    state: ReaderUiState,
    settings: ReaderSettings,
    onNextChapter: () -> Unit,
    onRetryAutoNext: () -> Unit,
    onDismissEnd: (() -> Unit)?,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val headingText = when (state.autoNextStatus) {
                AutoNextStatus.LOADING -> "Loading next chapter"
                AutoNextStatus.FAILED -> state.autoNextError ?: "Could not load next chapter"
                AutoNextStatus.IDLE -> {
                    if (state.canManualNext) "Chapter complete" else "End of available chapters"
                }
            }
            Text(
                text = headingText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (state.autoNextStatus == AutoNextStatus.LOADING) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Preparing page 1…", color = MaterialTheme.colorScheme.onSurface)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.autoNextStatus == AutoNextStatus.FAILED) {
                    Button(onClick = onRetryAutoNext, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text("Retry next chapter")
                    }
                }
                if (state.canManualNext) {
                    Button(onClick = onNextChapter, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text("Next chapter")
                    }
                }
                if (onDismissEnd != null) {
                    OutlinedButton(onClick = onDismissEnd, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text("Stay on page")
                    }
                }
            }
            if (settings.autoNext && state.canManualNext && state.strictNewerIncompleteNext == null && state.autoNextStatus == AutoNextStatus.IDLE) {
                Text(
                    text = "Next entry requires manual selection (already read or same chapter number).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ReaderChromeOverlay(
    visible: Boolean,
    state: ReaderUiState,
    mangaKey: MangaKey,
    currentChapter: Chapter?,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    reduceMotion: Boolean,
    fullscreen: Boolean,
    onBack: () -> Unit,
    onToggleChapters: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onToggleAutoScroll: () -> Unit,
    onToggleZoom: () -> Unit,
    onCycleMode: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    onOpenJump: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetryManifest: () -> Unit,
    onControlFocusChange: (Boolean) -> Unit,
) {
    LaunchedEffect(visible) {
        if (!visible) onControlFocusChange(false)
    }
    val chapterTitle = currentChapter?.let { formatChapterLabel(it) } ?: "Chapter"
    val heroKey = currentChapter?.let { ch ->
        state.heroOriginKey?.takeIf { it == chapterHeroKey(mangaKey.sourceId, mangaKey.mangaId, ch.id) }
    }
    val barColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
    val slideSpring = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
    val fadeSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )

    var draggingPageIndex by remember(state.currentPageIndex, state.pages.size) {
        mutableStateOf<Int?>(null)
    }
    val displayedPageIndex = draggingPageIndex ?: state.currentPageIndex

    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visible = visible,
            enter = if (reduceMotion) EnterTransition.None else slideInVertically(slideSpring) { -it } + fadeIn(fadeSpring),
            exit = if (reduceMotion) ExitTransition.None else slideOutVertically(slideSpring) { -it } + fadeOut(fadeSpring),
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
        ) {
            Surface(
                color = barColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { onControlFocusChange(it.hasFocus) },
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = AppIcons.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        with(sharedTransitionScope) {
                            Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                                Text(
                                    text = state.mangaTitle.ifBlank { "Manga" },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = chapterTitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = if (heroKey != null) {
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
                                    },
                                )
                            }
                        }
                        IconButton(onClick = onToggleChapters, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = AppIcons.ChaptersList,
                                contentDescription = "Chapters",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = AppIcons.Settings,
                                contentDescription = "Settings",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    if (state.isStaleManifest) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Saved data",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            TextButton(onClick = onRetryManifest, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                                Text("Retry")
                            }
                        }
                    }
                    state.saveWarning?.let { warning ->
                        Text(
                            text = warning,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = visible,
            enter = if (reduceMotion) EnterTransition.None else slideInVertically(slideSpring) { it } + fadeIn(fadeSpring),
            exit = if (reduceMotion) ExitTransition.None else slideOutVertically(slideSpring) { it } + fadeOut(fadeSpring),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .onFocusChanged { onControlFocusChange(it.hasFocus) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        color = barColor,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = CircleShape,
                        tonalElevation = 1.dp,
                    ) {
                        IconButton(
                            onClick = onPreviousChapter,
                            enabled = state.canManualPrevious,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.SkipPrevious,
                                contentDescription = "Previous chapter",
                                tint = MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = if (state.canManualPrevious) 1f else 0.38f,
                                ),
                            )
                        }
                    }

                    if (state.pages.size > 1) {
                        val sliderLayoutDir = if (state.mode == ReaderMode.PAGED_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
                        Surface(
                            color = barColor,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = RoundedCornerShape(24.dp),
                            tonalElevation = 1.dp,
                            modifier = Modifier.weight(1f),
                        ) {
                            CompositionLocalProvider(LocalLayoutDirection provides sliderLayoutDir) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${displayedPageIndex + 1}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .clickable(onClick = onOpenJump)
                                            .padding(horizontal = 6.dp, vertical = 10.dp),
                                    )
                                    Slider(
                                        value = (displayedPageIndex + 1).toFloat(),
                                        onValueChange = { raw ->
                                            draggingPageIndex = (raw.roundToInt() - 1).coerceIn(0, state.pages.lastIndex)
                                        },
                                        onValueChangeFinished = {
                                            draggingPageIndex?.let(onJumpToPage)
                                            draggingPageIndex = null
                                        },
                                        valueRange = 1f..state.pages.size.toFloat(),
                                        colors = SliderDefaults.colors(
                                            thumbColor = MaterialTheme.colorScheme.primary,
                                            activeTrackColor = MaterialTheme.colorScheme.primary,
                                            inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.24f),
                                        ),
                                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                                    )
                                    Text(
                                        text = "${state.pages.size}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .clickable(onClick = onOpenJump)
                                            .padding(horizontal = 6.dp, vertical = 10.dp),
                                    )
                                }
                            }
                        }
                    } else if (state.pages.size == 1) {
                        Surface(
                            color = barColor,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = RoundedCornerShape(24.dp),
                            tonalElevation = 1.dp,
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(48.dp).clickable(onClick = onOpenJump),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Page 1 of 1",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }

                    Surface(
                        color = barColor,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = CircleShape,
                        tonalElevation = 1.dp,
                    ) {
                        IconButton(
                            onClick = onNextChapter,
                            enabled = state.canManualNext,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.SkipNext,
                                contentDescription = "Next chapter",
                                tint = MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = if (state.canManualNext) 1f else 0.38f,
                                ),
                            )
                        }
                    }
                }

                if (state.pages.isNotEmpty()) {
                    Surface(
                        color = barColor,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = RoundedCornerShape(20.dp),
                        tonalElevation = 1.dp,
                        modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReaderBarAction(
                                icon = if (state.mode == ReaderMode.WEBTOON) AppIcons.ScrollMode else AppIcons.PagedMode,
                                label = state.mode.shortLabel,
                                contentDescription = "Reading mode: ${state.mode.label}",
                                onClick = onCycleMode,
                            )
                            ReaderBarAction(
                                icon = if (state.autoScrollPlaying) AppIcons.Pause else AppIcons.Play,
                                label = if (state.autoScrollPlaying) "Pause" else "Auto",
                                contentDescription = if (state.autoScrollPlaying) "Pause auto-scroll" else "Play auto-scroll",
                                modifier = Modifier.semantics {
                                    stateDescription = if (state.autoScrollPlaying) "Playing" else "Paused"
                                },
                                onClick = onToggleAutoScroll,
                            )
                            ReaderBarAction(
                                icon = AppIcons.Zoom,
                                label = if (state.zoomActive) "2x" else "Zoom",
                                contentDescription = if (state.zoomActive) "Reset zoom" else "Zoom 2x",
                                onClick = onToggleZoom,
                            )
                            ReaderBarAction(
                                icon = if (fullscreen) AppIcons.FullscreenExit else AppIcons.Fullscreen,
                                label = if (fullscreen) "Exit" else "Full",
                                contentDescription = if (fullscreen) "Exit fullscreen" else "Enter fullscreen",
                                onClick = onToggleFullscreen,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderBarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 11.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun ReaderChapterListContent(
    chapters: List<Chapter>,
    currentChapterId: String?,
    historyByChapterId: Map<String, HistoryCheckpoint>,
    onSelectChapter: (Chapter) -> Unit,
    onClose: () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(currentChapterId, chapters.size) {
        val idx = chapters.indexOfFirst { it.id == currentChapterId }
        if (idx >= 0) {
            listState.scrollToItem(idx)
        }
    }

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Chapters", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClose, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Text("Close")
            }
        }
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            items(chapters, key = { it.id }) { chapter ->
                val isCurrent = chapter.id == currentChapterId
                val cp = historyByChapterId[chapter.id]
                val label = formatChapterLabel(chapter)
                val status = when {
                    isCurrent -> "Current"
                    cp?.completed == true -> "Read"
                    cp != null -> "Page ${cp.pageIndex + 1} of ${cp.pageCount}"
                    else -> null
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clickable { onSelectChapter(chapter) }
                        .semantics { selected = isCurrent }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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
                    if (status != null) {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun JumpToPageDialog(
    currentPageOneBased: Int,
    pageCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var text by remember { mutableStateOf(currentPageOneBased.toString()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val parsed = text.trim().toIntOrNull()
        if (parsed == null || parsed !in 1..pageCount) {
            error = "Enter a page number between 1 and $pageCount."
        } else {
            onConfirm(parsed)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jump to page") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = null
                    },
                    label = { Text("Page (1..$pageCount)") },
                    singleLine = true,
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                error?.let { msg ->
                    Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::submit) {
                Text("Go")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
