package com.masfana.fanacumik.reader

import androidx.compose.animation.AnimatedVisibility
import com.masfana.fanacumik.app.rememberNotice
import kotlinx.coroutines.flow.Flow
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import com.masfana.fanacumik.app.AppIcons
import com.masfana.fanacumik.catalog.formatChapterLabel
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.design.FanaBottomSheet
import com.masfana.fanacumik.design.FanaTheme
import com.masfana.fanacumik.platform.PlatformBackHandler
import com.masfana.fanacumik.platform.ReaderPlatformEffect
import com.masfana.fanacumik.vm.AutoNextStatus
import com.masfana.fanacumik.vm.ReaderUiState
import com.masfana.fanacumik.vm.RestoreRequest
import com.masfana.fanacumik.vm.chapterHeroKey
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    notices: Flow<String>,
    settings: ReaderSettings,
    isAndroid: Boolean,
    isDesktop: Boolean,
    imageController: ReaderImageController,
    settingsOpen: Boolean,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onBack: () -> Unit,
    onRetryManifest: () -> Unit,
    onSelectChapter: (Chapter) -> Unit,
    onToggleChapterRead: (String) -> Unit,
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
    onAppBackgrounded: (pauseAutoScroll: Boolean) -> Unit,
    onUpdateWebtoonImagePlan: (List<String>, List<Int>, Float, ImageTargetSize, WebtoonImageWindow) -> Unit,
    onWebtoonActivePositionChanged: (chapterIndex: Int, pageIndex: Int, offsetFraction: Float, scrollPx: Float, threshold24DpPx: Float, isLeadingReady: Boolean) -> Unit,
    onLoadNextWebtoonSegment: () -> Unit,
    onRetryWebtoonSegment: (chapterId: String) -> Unit,
) {
    val mangaKey = state.mangaKey ?: return
    val saveWarning = rememberNotice(notices)
    val latestStateState = rememberUpdatedState(state)
    val currentChapter = state.currentChapter
    val pageStatesState = imageController.pageStates.collectAsState()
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

    DisposableEffect(lifecycleOwner, isDesktop) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                onAppBackgrounded(!isDesktop || event == Lifecycle.Event.ON_STOP)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.mode) {
        imageController.setHdTilesEnabled(state.mode == ReaderMode.WEBTOON)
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
            .background(FanaTheme.colors.readerBackdrop)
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
                            !latestStateState.value.chromeVisible -> {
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
                        if (!latestStateState.value.chromeVisible && !showJumpDialog && !settingsOpen && !state.showChaptersOverlay) {
                            onChromeVisibleChange(true)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            .then(
                if (isDesktop && state.autoScrollPlaying) {
                    Modifier.pointerInput(onAutoScrollPlayingChange) {
                        awaitPointerEventScope {
                            while (true) {
                                // Let the play/pause button handle the click before stopping.
                                if (awaitPointerEvent(PointerEventPass.Final).type == PointerEventType.Release) {
                                    onAutoScrollPlayingChange(false)
                                }
                            }
                        }
                    }
                } else Modifier,
            ),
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
        val suspendAutoHideBase = modalOpen || controlHasFocus || state.manifestError != null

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
                val rawWidthPx = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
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

                val manifestError = state.manifestError
                when {
                    state.isLoadingManifest && state.pages.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(color = FanaTheme.colors.readerOnBackdrop)
                                Text("Loading chapter", color = FanaTheme.colors.readerOnBackdrop)
                            }
                        }
                    }
                    manifestError != null && state.pages.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(manifestError, color = FanaTheme.colors.readerOnBackdrop)
                                Button(onClick = onRetryManifest, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                    state.pages.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("No readable pages for this chapter", color = FanaTheme.colors.readerOnBackdrop)
                        }
                    }
                    state.mode == ReaderMode.WEBTOON -> {
                        WebtoonReaderViewport(
                            chapter = currentChapter,
                            mangaKey = mangaKey,
                            currentChapterIndex = state.currentChapterIndex,
                            pages = state.pages,
                            webtoonSegments = state.webtoonSegments,
                            chaptersCount = state.chapters.size,
                            restore = state.restore,
                            stateState = latestStateState,
                            imageController = imageController,
                            settings = settings,
                            targetSize = committedTargetSize,
                            viewportWidthPx = rawWidthPx,
                            viewportHeightPx = rawHeightPx,
                            pageStatesState = pageStatesState,
                            suspendAutoHideBase = suspendAutoHideBase,
                            chromeTracker = chromeTracker,
                            onRetryPageSlot = onRetryPageSlot,
                            onForwardEndReached = onForwardEndReached,
                            onBacktrackedFromEnd = onBacktrackedFromEnd,
                            onRestoreCompleted = onRestoreCompleted,
                            onChromeVisibleChange = onChromeVisibleChange,
                            onToggleChrome = onToggleChrome,
                            onAutoScrollPlayingChange = onAutoScrollPlayingChange,
                            onZoomChange = onZoomChange,
                            onUpdateWebtoonImagePlan = onUpdateWebtoonImagePlan,
                            onWebtoonActivePositionChanged = onWebtoonActivePositionChanged,
                            onLoadNextWebtoonSegment = onLoadNextWebtoonSegment,
                            onRetryWebtoonSegment = onRetryWebtoonSegment,
                        )
                    }
                    else -> {
                        PagedReaderViewport(
                            chapter = currentChapter,
                            pages = state.pages,
                            mode = state.mode,
                            restore = state.restore,
                            stateState = latestStateState,
                            settings = settings,
                            targetSize = committedTargetSize,
                            pageStatesState = pageStatesState,
                            imageController = imageController,
                            suspendAutoHideBase = suspendAutoHideBase,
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
                ReaderProgressBar(
                    stateState = latestStateState,
                    reduceMotion = settings.reduceMotion,
                    modifier = Modifier.align(Alignment.BottomStart),
                )

                // Overlaid reader chrome (top bar slides up, bottom bar slides down; removed from tree/hit-test when hidden)
                ReaderChromeOverlay(
                    stateState = latestStateState,
                    mangaKey = mangaKey,
                    currentChapter = currentChapter,
                    saveWarning = saveWarning,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    reduceMotion = settings.reduceMotion,
                    fullscreen = settings.fullscreen,
                    onBack = onBack,
                    onToggleChapters = {
                        if (wideDockCapable) {
                            dockOpen = !dockOpen
                        } else {
                            onChaptersOverlayChange(!latestStateState.value.showChaptersOverlay)
                        }
                    },
                    onPreviousChapter = onPreviousChapter,
                    onNextChapter = onNextChapter,
                    onToggleAutoScroll = {
                        val cur = latestStateState.value
                        val currentUrl = cur.pages.getOrNull(cur.currentPageIndex)
                        val failed = currentUrl != null && pageStatesState.value[
                            ReaderImageKey(currentUrl, committedTargetSize.width, committedTargetSize.height),
                        ] is PageImageState.Error
                        // A page that is still decoding must not block playback: the loop holds until
                        // the slot past the viewport is loaded instead of the tap doing nothing.
                        if (cur.autoScrollPlaying) {
                            onAutoScrollPlayingChange(false)
                        } else if (!failed) {
                            onAutoScrollPlayingChange(true)
                        }
                    },
                    onToggleZoom = { onZoomChange(!latestStateState.value.zoomActive) },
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
                        onToggleChapterRead = onToggleChapterRead,
                        rowBackground = MaterialTheme.colorScheme.surface,
                        onClose = { dockOpen = false },
                    )
                }
            }
        }

        if (!wideDockCapable && state.showChaptersOverlay) {
            FanaBottomSheet(onDismiss = { onChaptersOverlayChange(false) }) {
                ReaderChapterListContent(
                    chapters = state.chapters,
                    currentChapterId = currentChapter?.id,
                    historyByChapterId = state.historyByChapterId,
                    onSelectChapter = onSelectChapter,
                    onToggleChapterRead = onToggleChapterRead,
                    rowBackground = FanaTheme.colors.canvasBackground,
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
    chapter: Chapter?,
    pages: List<String>,
    mode: ReaderMode,
    restore: RestoreRequest?,
    stateState: State<ReaderUiState>,
    settings: ReaderSettings,
    targetSize: ImageTargetSize,
    pageStatesState: State<Map<ReaderImageKey, PageImageState>>,
    imageController: ReaderImageController,
    suspendAutoHideBase: Boolean,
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
    val chapter = chapter ?: return
    val pagerState = rememberPagerState(
        initialPage = stateState.value.currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
        pageCount = { pages.size },
    )
    val scope = rememberCoroutineScope()
    val platformContext = LocalPlatformContext.current
    val density = LocalDensity.current
    val threshold24DpPx = with(density) { 24.dp.toPx() }
    val latestSettings by rememberUpdatedState(settings)
    val latestOnAutoScrollPlayingChange by rememberUpdatedState(onAutoScrollPlayingChange)
    val latestOnForwardEndReached by rememberUpdatedState(onForwardEndReached)
    val latestOnChromeVisibleChange by rememberUpdatedState(onChromeVisibleChange)
    val latestTargetSize by rememberUpdatedState(targetSize)
    val latestSuspendAutoHideBase by rememberUpdatedState(suspendAutoHideBase)
    var lastSettledPage by remember(chapter.id, mode) { mutableStateOf(pagerState.currentPage) }
    var panOffset by remember(chapter.id) { mutableStateOf(Offset.Zero) }
    val zoomActive by remember(stateState) { derivedStateOf { stateState.value.zoomActive } }

    LaunchedEffect(chapter.id) {
        snapshotFlow { stateState.value.zoomActive }
            .distinctUntilChanged()
            .collect { panOffset = Offset.Zero }
    }

    LaunchedEffect(restore) {
        val target = restore ?: return@LaunchedEffect
        val clamped = target.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        if (pagerState.currentPage != clamped) {
            pagerState.scrollToPage(clamped)
        }
        lastSettledPage = clamped
        panOffset = Offset.Zero
        if (!target.isRereadPending) {
            onRestoreCompleted()
        }
    }
    LaunchedEffect(pagerState, chapter.id, targetSize, settings.prefetch, pages) {
        snapshotFlow { pagerState.currentPage to stateState.value.autoScrollPlaying }
            .distinctUntilChanged()
            .collect { (page, playing) ->
                // Auto-play turns the page before the image is asked for otherwise, so the next one is requested with it.
                val indices = if (playing && page < pages.lastIndex) listOf(page, page + 1) else listOf(page)
                onUpdateImagePlan(indices, page.toFloat(), targetSize)
            }
    }

    // Track user page turns for auto-hide, zoom reset, backtrack from end, and checkpoint saving
    LaunchedEffect(pagerState, pages, targetSize) {
        snapshotFlow {
            val settled = pagerState.settledPage
            val url = pages.getOrNull(settled)
            val ready = url != null &&
                pageStatesState.value[ReaderImageKey(url, targetSize.width, targetSize.height)] is PageImageState.Ready
            Triple(settled, pagerState.isScrollInProgress, ready)
        }
            .distinctUntilChanged()
            .collect { (settled, scrolling, ready) ->
                if (scrolling) {
                    onZoomChange(false)
                }
                val delta = settled - lastSettledPage
                if (delta != 0) {
                    onZoomChange(false)
                    panOffset = Offset.Zero
                    if (delta < 0) onBacktrackedFromEnd()
                    val nextChrome = chromeTracker.onPagedTurn(
                        logicalPageDelta = delta,
                        autoHideEnabled = latestSettings.autoHideControls,
                        suspended = latestSuspendAutoHideBase || stateState.value.zoomActive,
                        currentlyVisible = stateState.value.chromeVisible,
                    )
                    if (nextChrome != stateState.value.chromeVisible) {
                        latestOnChromeVisibleChange(nextChrome)
                    }
                    lastSettledPage = settled
                }
                if (ready) {
                    onVisiblePositionChanged(settled, 0f, 0f, threshold24DpPx, true)
                }
            }
    }

    // Detect forward swipe attempt past last page
    LaunchedEffect(pagerState, pages, targetSize) {
        var sawForwardPullAtEnd = false
        snapshotFlow {
            Triple(
                pagerState.currentPage == pages.lastIndex,
                pagerState.currentPageOffsetFraction > 0.02f,
                pagerState.isScrollInProgress,
            )
        }
            .distinctUntilChanged()
            .collect { (atLastPage, pulledForward, scrolling) ->
                if (atLastPage && scrolling && pulledForward) {
                    sawForwardPullAtEnd = true
                } else if (!scrolling && sawForwardPullAtEnd && atLastPage) {
                    sawForwardPullAtEnd = false
                    val url = pages.getOrNull(pages.lastIndex)
                    val ready = url != null &&
                        pageStatesState.value[ReaderImageKey(url, targetSize.width, targetSize.height)] is PageImageState.Ready
                    latestOnForwardEndReached(ready)
                } else if (!atLastPage) {
                    sawForwardPullAtEnd = false
                }
            }
    }

    // Paged auto-scroll timer
    LaunchedEffect(pagerState, settings.autoScrollSeconds, pages, targetSize) {
        snapshotFlow {
            Triple(
                stateState.value.autoScrollPlaying,
                stateState.value.zoomActive,
                pagerState.settledPage,
            )
        }
            .distinctUntilChanged()
            .collectLatest { (playing, zoomed, settled) ->
                if (!playing || zoomed) return@collectLatest
                val url = pages.getOrNull(settled) ?: return@collectLatest
                val key = ReaderImageKey(url, targetSize.width, targetSize.height)
                val curState = snapshotFlow { pageStatesState.value[key] }
                    .first { it is PageImageState.Ready || it is PageImageState.Error }
                if (curState is PageImageState.Error) {
                    latestOnAutoScrollPlayingChange(false)
                    return@collectLatest
                }
                if (curState !is PageImageState.Ready) return@collectLatest
                val dwellMs = computePagedAutoScrollDelayMs(
                    baseSeconds = latestSettings.autoScrollSeconds,
                    imageWidthPx = curState.widthPx,
                    imageHeightPx = curState.heightPx,
                )
                delay(dwellMs)
                if (!stateState.value.autoScrollPlaying || stateState.value.zoomActive) return@collectLatest
                if (settled < pages.lastIndex) {
                    val nextUrl = pages[settled + 1]
                    val nextState = pageStatesState.value[ReaderImageKey(nextUrl, latestTargetSize.width, latestTargetSize.height)]
                    if (nextState is PageImageState.Error) {
                        latestOnAutoScrollPlayingChange(false)
                    } else {
                        pagerState.animateScrollToPage(settled + 1)
                    }
                } else {
                    latestOnForwardEndReached(true)
                }
            }
    }

    fun stepPage(delta: Int) {
        latestOnAutoScrollPlayingChange(false)
        val target = pagerState.currentPage + delta
        if (target < 0) return
        if (target >= pages.size) {
            val url = pages.getOrNull(pages.lastIndex)
            val ready = url != null && pageStatesState.value[ReaderImageKey(url, latestTargetSize.width, latestTargetSize.height)] is PageImageState.Ready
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
                    if (stateState.value.autoScrollPlaying) {
                        latestOnAutoScrollPlayingChange(false)
                    }
                }
                return Offset.Zero
            }
        }
    }

    val isRtl = mode == ReaderMode.PAGED_RTL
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
                        if (isInteraction && stateState.value.autoScrollPlaying) {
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
                userScrollEnabled = !zoomActive,
                key = { idx -> "${chapter.id}:$idx" },
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val url = pages[index]
                val key = remember(url, targetSize) { ReaderImageKey(url, targetSize.width, targetSize.height) }
                val imgState = collectPageImageState(imageController, key)
                val scaleType = settings.imageScaleType

                Box(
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
                        .pointerInput(index) {
                            detectTapGestures(
                                onDoubleTap = {
                                    onAutoScrollPlayingChange(false)
                                    onZoomChange(!stateState.value.zoomActive)
                                },
                                onTap = { tapOffset ->
                                    onAutoScrollPlayingChange(false)
                                    if (stateState.value.zoomActive) {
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
                            if (zoomActive) {
                                Modifier.pointerInput(index) {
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
                    when (imgState) {
                        PageImageState.Idle, PageImageState.Loading -> {
                            CircularProgressIndicator(color = FanaTheme.colors.readerOnBackdrop)
                        }
                        is PageImageState.Error -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(24.dp),
                            ) {
                                Text(imgState.message, color = FanaTheme.colors.readerOnBackdrop)
                                Button(
                                    onClick = { onRetryPageSlot(ReaderPageSlot(chapter.id, index)) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                ) {
                                    Text("Retry page ${index + 1}")
                                }
                            }
                        }
                        is PageImageState.Ready -> {
                            val baseImage = imgState.image
                            val hdTiles = imgState.hdTiles
                            val zoomModifier = Modifier.graphicsLayer {
                                val zoomed = stateState.value.zoomActive
                                val scale = if (zoomed) 2f else 1f
                                scaleX = scale
                                scaleY = scale
                                translationX = if (zoomed) panOffset.x else 0f
                                translationY = if (zoomed) panOffset.y else 0f
                            }
                            val effectiveScaleType = if (
                                scaleType == ImageScaleType.FIT_WIDTH &&
                                (imgState.widthPx <= 0 || imgState.heightPx <= 0)
                            ) {
                                ImageScaleType.FIT_SCREEN
                            } else {
                                scaleType
                            }
                            if (baseImage == null && hdTiles.isNotEmpty()) {
                                val aspect = hdTileStripAspectRatio(hdTiles)
                                if (effectiveScaleType == ImageScaleType.FIT_WIDTH) {
                                    val vScroll = remember(chapter.id, index) { ScrollState(0) }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(zoomModifier)
                                            .verticalScroll(vScroll),
                                    ) {
                                        HdTileStrip(
                                            tiles = hdTiles,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(aspect),
                                            contentDescription = "Page ${index + 1} of ${pages.size}",
                                        )
                                    }
                                } else {
                                    BoxWithConstraints(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(zoomModifier),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        val boxAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
                                        val stripModifier = if (boxAspect > aspect) {
                                            Modifier.fillMaxHeight().aspectRatio(aspect)
                                        } else {
                                            Modifier.fillMaxWidth().aspectRatio(aspect)
                                        }
                                        HdTileStrip(
                                            tiles = hdTiles,
                                            modifier = stripModifier,
                                            contentDescription = "Page ${index + 1} of ${pages.size}",
                                        )
                                    }
                                }
                            } else if (baseImage != null) {
                                val painter = remember(baseImage) {
                                    baseImage.asPainter(platformContext, filterQuality = FilterQuality.Medium)
                                }
                                if (effectiveScaleType == ImageScaleType.FIT_WIDTH) {
                                    val vScroll = remember(chapter.id, index) { ScrollState(0) }
                                    val aspect = (imgState.widthPx.toFloat() / imgState.heightPx.toFloat())
                                        .takeIf { it.isFinite() && it > 0f } ?: 0.66f
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(zoomModifier)
                                            .verticalScroll(vScroll),
                                    ) {
                                        Image(
                                            painter = painter,
                                            contentDescription = "Page ${index + 1} of ${pages.size}",
                                            contentScale = ContentScale.FillWidth,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(aspect),
                                        )
                                    }
                                } else {
                                    val contentScale = when (effectiveScaleType) {
                                        ImageScaleType.FIT_SCREEN -> ContentScale.Fit
                                        ImageScaleType.STRETCH -> ContentScale.FillBounds
                                        ImageScaleType.FIT_HEIGHT -> ContentScale.FillHeight
                                        ImageScaleType.ORIGINAL_SIZE -> ContentScale.None
                                        ImageScaleType.FIT_WIDTH -> ContentScale.Fit
                                    }
                                    Image(
                                        painter = painter,
                                        contentDescription = "Page ${index + 1} of ${pages.size}",
                                        contentScale = contentScale,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(zoomModifier),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        ChapterEndOverlayHost(
            stateState = stateState,
            settings = settings,
            onNextChapter = onNextChapterManual,
            onRetryAutoNext = onRetryAutoNext,
            onDismissEnd = onBacktrackedFromEnd,
        )
    }
}

@Composable
private fun WebtoonReaderViewport(
    chapter: Chapter?,
    mangaKey: MangaKey,
    currentChapterIndex: Int,
    pages: List<String>,
    webtoonSegments: List<ReaderChapterSegment>,
    chaptersCount: Int,
    restore: RestoreRequest?,
    stateState: State<ReaderUiState>,
    settings: ReaderSettings,
    targetSize: ImageTargetSize,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    imageController: ReaderImageController,
    pageStatesState: State<Map<ReaderImageKey, PageImageState>>,
    suspendAutoHideBase: Boolean,
    chromeTracker: ChromeVisibilityTracker,
    onRetryPageSlot: (ReaderPageSlot) -> Unit,
    onForwardEndReached: (Boolean) -> Unit,
    onBacktrackedFromEnd: () -> Unit,
    onRestoreCompleted: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
    onAutoScrollPlayingChange: (Boolean) -> Unit,
    onUpdateWebtoonImagePlan: (List<String>, List<Int>, Float, ImageTargetSize, WebtoonImageWindow) -> Unit,
    onWebtoonActivePositionChanged: (chapterIndex: Int, pageIndex: Int, offsetFraction: Float, scrollPx: Float, threshold24DpPx: Float, isLeadingReady: Boolean) -> Unit,
    onLoadNextWebtoonSegment: () -> Unit,
    onRetryWebtoonSegment: (chapterId: String) -> Unit,
) {
    val chapter = chapter ?: return
    val segments = remember(webtoonSegments, chapter, currentChapterIndex, pages) {
        if (webtoonSegments.isNotEmpty()) {
            webtoonSegments
        } else if (pages.isNotEmpty()) {
            listOf(ReaderChapterSegment(chapterIndex = currentChapterIndex, chapter = chapter, content = SegmentContent.Ready(pages)))
        } else {
            emptyList()
        }
    }
    val lastSeg = segments.lastOrNull()
    val hasMoreChaptersAfterLast = lastSeg != null && (lastSeg.chapterIndex - 1) in 0 until chaptersCount
    val flatItems = remember(segments, hasMoreChaptersAfterLast) {
        buildWebtoonFlatItems(segments, hasMoreChaptersAfterLast)
    }
    val (flatPages, flatIndexToPageIndex) = remember(flatItems) {
        val pageUrls = ArrayList<String>(flatItems.size)
        val indexMap = HashMap<Int, Int>(flatItems.size)
        for (idx in flatItems.indices) {
            val item = flatItems[idx]
            if (item is WebtoonFlatItem.Page) {
                indexMap[idx] = pageUrls.size
                pageUrls.add(item.url)
            }
        }
        pageUrls to indexMap
    }
    val flatImageKeys = remember(flatItems, targetSize) {
        ArrayList<ReaderImageKey?>(flatItems.size).apply {
            for (idx in flatItems.indices) {
                val item = flatItems[idx]
                add(
                    if (item is WebtoonFlatItem.Page) {
                        ReaderImageKey(item.url, targetSize.width, targetSize.height)
                    } else {
                        null
                    },
                )
            }
        }
    }
    val lastPageImageKey = remember(flatPages, targetSize) {
        flatPages.lastOrNull()?.let { ReaderImageKey(it, targetSize.width, targetSize.height) }
    }

    val listState = rememberLazyListState()
    val platformContext = LocalPlatformContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val threshold24DpPx = with(density) { 24.dp.toPx() }
    val autoScrollStepper = remember { WebtoonAutoScrollStepper() }

    val cumulativeScrollPx = remember { FloatHolder() }
    val userMovedDuringRestore = remember { BooleanHolder() }
    var zoomPanX by remember(chapter.id) { mutableFloatStateOf(0f) }
    val zoomActive by remember(stateState) { derivedStateOf { stateState.value.zoomActive } }

    LaunchedEffect(chapter.id) {
        snapshotFlow { stateState.value.zoomActive }
            .distinctUntilChanged()
            .collect { zoomPanX = 0f }
    }

    LaunchedEffect(mangaKey) {
        cumulativeScrollPx.value = 0f
    }

    val latestFlatItems by rememberUpdatedState(flatItems)
    val latestFlatPages by rememberUpdatedState(flatPages)
    val latestFlatIndexToPageIndex by rememberUpdatedState(flatIndexToPageIndex)
    val latestFlatImageKeys by rememberUpdatedState(flatImageKeys)
    val latestLastPageImageKey by rememberUpdatedState(lastPageImageKey)
    val latestSettings by rememberUpdatedState(settings)
    val latestSegments by rememberUpdatedState(segments)
    val latestTargetSize by rememberUpdatedState(targetSize)
    val latestSuspendAutoHideBase by rememberUpdatedState(suspendAutoHideBase)
    val latestOnAutoScrollPlayingChange by rememberUpdatedState(onAutoScrollPlayingChange)
    val latestOnForwardEndReached by rememberUpdatedState(onForwardEndReached)
    val latestOnLoadNextWebtoonSegment by rememberUpdatedState(onLoadNextWebtoonSegment)
    val latestOnBacktrackedFromEnd by rememberUpdatedState(onBacktrackedFromEnd)
    val latestOnChromeVisibleChange by rememberUpdatedState(onChromeVisibleChange)

    // Initial restore jump + single measured offset correction
    LaunchedEffect(restore) {
        userMovedDuringRestore.value = false
        val target = restore ?: return@LaunchedEffect
        val targetFlatIdx = snapshotFlow {
            val items = latestFlatItems
            val cur = stateState.value
            val chIdx = cur.currentChapterIndex
            val seg = latestSegments.firstOrNull { it.chapterIndex == chIdx }
            val pageCount = seg?.pages?.size ?: cur.pages.size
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
                val key = latestFlatImageKeys.getOrNull(targetFlatIdx)
                val pageState = key?.let { pageStatesState.value[it] }
                when {
                    // A failed page never reports a size; finish the restore instead of waiting forever.
                    pageState is PageImageState.Error -> 0
                    pageState is PageImageState.Ready &&
                        layout != null && layout.size > 1 -> layout.size
                    else -> null
                }
            }.first { it != null }
            if (measuredHeight != null && measuredHeight > 0 && !userMovedDuringRestore.value) {
                val px = computeRestoreScrollOffsetPx(target.offsetFraction, measuredHeight)
                listState.scrollToItem(targetFlatIdx, px)
            }
            onRestoreCompleted()
        } else {
            onRestoreCompleted()
        }
    }

    // Plan visible image targets, trigger next segment loading, and capture checkpoints on leading ready item
    LaunchedEffect(listState, targetSize, settings.prefetch, settings.dataSaver, viewportWidthPx) {
        var lastPlanFirst = Int.MIN_VALUE
        var lastPlanLast = Int.MIN_VALUE
        var lastPlanPagesCount = -1
        var lastPlanCenterFlat = Int.MIN_VALUE
        var lastPlanAheadPx = -1
        var lastPlanAspectVersion = -1
        var lastPlanPlaying = false
        snapshotFlow {
            val items = latestFlatItems
            val imageKeys = latestFlatImageKeys
            val layout = listState.layoutInfo
            val visibleInfos = layout.visibleItemsInfo
            val lastVisible = visibleInfos.lastOrNull()
            val firstVisibleFlatIdx = visibleInfos.firstOrNull()?.index ?: -1
            val lastVisibleFlatIdx = lastVisible?.index ?: -1
            val viewportCenterPx = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
            val coveredAhead = lastVisible?.let { (it.offset + it.size - layout.viewportEndOffset).coerceAtLeast(0) } ?: 0
            val aheadPx = (lookAheadScreens(settings.dataSaver) * layout.viewportSize.height - coveredAhead).coerceAtLeast(0)
            // A tall panel can cover several screens by itself. Bucket changes to avoid a plan per frame.
            val aheadStep = (layout.viewportSize.height / 8).coerceAtLeast(1)
            var leadingInfo: LazyListItemInfo? = null
            var firstPageInfo: LazyListItemInfo? = null
            var centerFlatIdx = -1
            var bestCenterDist = Float.MAX_VALUE
            for (i in visibleInfos.indices) {
                val info = visibleInfos[i]
                if (items.getOrNull(info.index) is WebtoonFlatItem.Page) {
                    if (firstPageInfo == null) firstPageInfo = info
                    if (leadingInfo == null && info.offset + info.size > 0) {
                        leadingInfo = info
                    }
                    val dist = kotlin.math.abs((info.offset + info.size / 2f) - viewportCenterPx)
                    if (dist < bestCenterDist) {
                        bestCenterDist = dist
                        centerFlatIdx = info.index
                    }
                }
            }
            val resolvedLeading = leadingInfo ?: firstPageInfo
            val leadingIndex = resolvedLeading?.index ?: -1
            val leadingKey = if (leadingIndex >= 0) imageKeys.getOrNull(leadingIndex) else null
            val leadingReady = leadingKey != null && pageStatesState.value[leadingKey] is PageImageState.Ready
            WebtoonViewportSnapshotKey(
                firstVisibleFlatIndex = firstVisibleFlatIdx,
                lastVisibleFlatIndex = lastVisibleFlatIdx,
                centerFlatIndex = centerFlatIdx,
                flatPagesCount = latestFlatPages.size,
                aheadPx = aheadPx - aheadPx % aheadStep,
                leadingIndex = leadingIndex,
                offsetBucket = (resolvedLeading?.offset ?: 0) / 128,
                canScrollForward = listState.canScrollForward,
                leadingReady = leadingReady,
                autoScrollPlaying = stateState.value.autoScrollPlaying,
            )
        }.combine(imageController.aspectRatioVersion) { key, version -> key to version }
            .collect { (key, version) ->
                val items = latestFlatItems
                val visibleInfos = listState.layoutInfo.visibleItemsInfo
                if (key.firstVisibleFlatIndex != lastPlanFirst ||
                    key.lastVisibleFlatIndex != lastPlanLast ||
                    key.centerFlatIndex != lastPlanCenterFlat ||
                    key.flatPagesCount != lastPlanPagesCount ||
                    key.aheadPx != lastPlanAheadPx ||
                    version != lastPlanAspectVersion ||
                    // Starting playback must re-plan: the slot past the viewport is what a hold waits on,
                    // and a held scroll changes nothing else, so a stale plan would freeze the playback.
                    key.autoScrollPlaying != lastPlanPlaying
                ) {
                    lastPlanFirst = key.firstVisibleFlatIndex
                    lastPlanLast = key.lastVisibleFlatIndex
                    lastPlanCenterFlat = key.centerFlatIndex
                    lastPlanPagesCount = key.flatPagesCount
                    lastPlanAheadPx = key.aheadPx
                    lastPlanAspectVersion = version
                    lastPlanPlaying = key.autoScrollPlaying
                    val pagesNow = latestFlatPages
                    val indexMap = latestFlatIndexToPageIndex
                    val visiblePageIndices = ArrayList<Int>(visibleInfos.size)
                    var pageIndexSum = 0
                    for (i in visibleInfos.indices) {
                        val pageIdx = indexMap[visibleInfos[i].index] ?: continue
                        visiblePageIndices.add(pageIdx)
                        pageIndexSum += pageIdx
                    }
                    val center = (indexMap[key.centerFlatIndex]?.toFloat())
                        ?: if (visiblePageIndices.isEmpty()) 0f else kotlin.math.round((pageIndexSum.toFloat() / visiblePageIndices.size.toFloat()) * 4f) / 4f
                    if (visiblePageIndices.isNotEmpty() && pagesNow.isNotEmpty()) {
                        // Auto-scroll needs the slot past the viewport before it reaches it, or it holds on an Idle page.
                        val planPageIndices = if (stateState.value.autoScrollPlaying) {
                            val nextPage = indexMap[visibleInfos.lastOrNull()?.index?.plus(1) ?: -1]
                            if (nextPage != null) {
                                ArrayList<Int>(visiblePageIndices.size + 1).apply {
                                    addAll(visiblePageIndices)
                                    add(nextPage)
                                }
                            } else {
                                visiblePageIndices
                            }
                        } else {
                            visiblePageIndices
                        }
                        val window = WebtoonImageWindow(
                            firstAheadIndex = visiblePageIndices.last() + 1,
                            widthPx = viewportWidthPx,
                            aheadPx = key.aheadPx,
                            behindPx = viewportHeightPx,
                        )
                        onUpdateWebtoonImagePlan(pagesNow, planPageIndices, center, targetSize, window)
                    }
                    // Only auto-next appends the next chapter ahead of the bottom.
                    if (latestSettings.autoNext) {
                        val triggerMargin = if (latestSettings.prefetch) 3 else 1
                        if (key.lastVisibleFlatIndex >= 0 && items.isNotEmpty() && key.lastVisibleFlatIndex >= items.lastIndex - triggerMargin) {
                            latestOnLoadNextWebtoonSegment()
                        }
                    }
                }
                if (key.leadingIndex >= 0 && key.leadingReady) {
                    val leadingInfo = visibleInfos.firstOrNull { it.index == key.leadingIndex }
                    val pageItem = items.getOrNull(key.leadingIndex) as? WebtoonFlatItem.Page
                    if (leadingInfo != null && pageItem != null) {
                        val captured = captureWebtoonCheckpoint(
                            listOf(
                                WebtoonVisibleItemMetrics(
                                    index = leadingInfo.index,
                                    offsetPx = leadingInfo.offset,
                                    sizePx = leadingInfo.size,
                                    isReady = true,
                                ),
                            ),
                        )
                        if (captured != null) {
                            onWebtoonActivePositionChanged(
                                pageItem.chapterIndex,
                                pageItem.pageIndex,
                                captured.offsetFraction,
                                cumulativeScrollPx.value,
                                threshold24DpPx,
                                true,
                            )
                        }
                    }
                }
                if (key.canScrollForward && stateState.value.chapterEndReached) {
                    latestOnBacktrackedFromEnd()
                }
            }
    }

    // Webtoon frame-accurate auto-scroll
    LaunchedEffect(settings.autoScrollSeconds, viewportHeightPx, targetSize) {
        snapshotFlow { stateState.value.autoScrollPlaying to stateState.value.zoomActive }
            .distinctUntilChanged()
            .collectLatest { (playing, zoomed) ->
                if (!playing || zoomed) return@collectLatest
                var lastNanos = 0L
                while (stateState.value.autoScrollPlaying && !stateState.value.zoomActive) {
                    withFrameNanos { frameNanos ->
                        val deltaNanos = if (lastNanos == 0L) 0L else (frameNanos - lastNanos)
                        lastNanos = frameNanos
                        val items = latestFlatItems
                        val imageKeys = latestFlatImageKeys
                        val states = pageStatesState.value
                        val curSettings = latestSettings
                        val curState = stateState.value
                        val curSegments = latestSegments

                        val visibleInfos = listState.layoutInfo.visibleItemsInfo
                        var hasError = false
                        var lastVisibleFlatIdx = -1
                        var dividerVisibleInfo: LazyListItemInfo? = null
                        for (i in visibleInfos.indices) {
                            val info = visibleInfos[i]
                            val idx = info.index
                            if (idx > lastVisibleFlatIdx) lastVisibleFlatIdx = idx
                            val item = items.getOrNull(idx)
                            if (item is WebtoonFlatItem.Page) {
                                val key = imageKeys.getOrNull(idx)
                                if (key != null && states[key] is PageImageState.Error) {
                                    hasError = true
                                    break
                                }
                            } else if (item is WebtoonFlatItem.Divider && dividerVisibleInfo == null) {
                                dividerVisibleInfo = info
                            }
                        }
                        if (hasError) {
                            latestOnAutoScrollPlayingChange(false)
                            return@withFrameNanos
                        }

                        val lastVisibleFlat = items.getOrNull(lastVisibleFlatIdx)
                        val nextFlat = if (lastVisibleFlatIdx >= 0) items.getOrNull(lastVisibleFlatIdx + 1) else null

                        val dividerIdx = when {
                            lastVisibleFlat is WebtoonFlatItem.Divider -> lastVisibleFlatIdx
                            nextFlat is WebtoonFlatItem.Divider -> lastVisibleFlatIdx + 1
                            else -> -1
                        }
                        val dividerItem = if (dividerIdx >= 0) items.getOrNull(dividerIdx) as? WebtoonFlatItem.Divider else null

                        val canScrollForwardNow = listState.canScrollForward
                        var nextSlotLoading = false
                        if (!curSettings.autoNext && dividerVisibleInfo != null && (dividerVisibleInfo.offset <= viewportHeightPx / 2 || !canScrollForwardNow)) {
                            latestOnAutoScrollPlayingChange(false)
                            return@withFrameNanos
                        }
                        if (dividerItem != null && curSettings.autoNext) {
                            val seg = dividerItem.nextSegment
                            when {
                                seg.isLoading -> {
                                    nextSlotLoading = true
                                }
                                seg.error != null || seg.isUnavailable || seg.pages.isEmpty() -> {
                                    latestOnAutoScrollPlayingChange(false)
                                    return@withFrameNanos
                                }
                                else -> {
                                    val firstKey = imageKeys.getOrNull(dividerIdx + 1)
                                    val firstState = if (firstKey != null) states[firstKey] else null
                                    if (firstState is PageImageState.Error) {
                                        latestOnAutoScrollPlayingChange(false)
                                        return@withFrameNanos
                                    }
                                    if (firstState == null || firstState is PageImageState.Idle || firstState is PageImageState.Loading) {
                                        nextSlotLoading = true
                                    }
                                }
                            }
                        } else if (dividerItem == null && nextFlat is WebtoonFlatItem.Page) {
                            val nextKey = imageKeys.getOrNull(lastVisibleFlatIdx + 1)
                            val nextState = if (nextKey != null) states[nextKey] else null
                            if (nextState == null || nextState is PageImageState.Idle || nextState is PageImageState.Loading) {
                                nextSlotLoading = true
                            }
                        }

                        val lastVisibleInfo = if (lastVisibleFlatIdx >= 0) {
                            visibleInfos.firstOrNull { it.index == lastVisibleFlatIdx }
                        } else {
                            null
                        }
                        val remainingReadyPx = if (lastVisibleInfo != null) {
                            ((lastVisibleInfo.offset + lastVisibleInfo.size) - listState.layoutInfo.viewportEndOffset).toFloat()
                        } else {
                            0f
                        }
                        val holdForNextSlot = shouldHoldAutoScrollForNextSlot(
                            nextSlotPending = nextSlotLoading,
                            remainingReadyPx = remainingReadyPx,
                            runwayPx = viewportHeightPx.toFloat(),
                        )

                        val segLast = curSegments.lastOrNull()
                        val hasMoreAfterLast = segLast != null && (segLast.chapterIndex - 1) in curState.chapters.indices
                        if (!canScrollForwardNow) {
                            if (!hasMoreAfterLast) {
                                val lastKey = latestLastPageImageKey
                                val lastState = if (lastKey != null) states[lastKey] else null
                                // The bottom is reachable while the last page is still decoding. Ending the
                                // chapter now would stop playback and skip the completed checkpoint, so wait.
                                if (lastKey != null && (lastState == null || lastState is PageImageState.Idle || lastState is PageImageState.Loading)) {
                                    return@withFrameNanos
                                }
                                latestOnForwardEndReached(lastState is PageImageState.Ready)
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
                            nextSlotLoading = holdForNextSlot,
                        )
                        if (stepPx > 0f) {
                            val consumed = listState.dispatchRawDelta(stepPx)
                            cumulativeScrollPx.value += consumed
                            if (!listState.canScrollForward) {
                                val lastKey = latestLastPageImageKey
                                val lastState = if (lastKey != null) states[lastKey] else null
                                val lastSettling = lastKey != null &&
                                    (lastState == null || lastState is PageImageState.Idle || lastState is PageImageState.Loading)
                                when {
                                    // The delta above can land on the bottom while the last page is still
                                    // decoding; finishing here would skip the completed checkpoint.
                                    lastSettling -> Unit
                                    !hasMoreAfterLast -> {
                                        latestOnForwardEndReached(lastState is PageImageState.Ready)
                                        latestOnAutoScrollPlayingChange(false)
                                    }
                                    curSettings.autoNext -> latestOnLoadNextWebtoonSegment()
                                }
                            }
                        }
                    }
                }
            }
    }

    val nestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    userMovedDuringRestore.value = true
                    latestOnAutoScrollPlayingChange(false)
                    val forwardDelta = -available.y
                    cumulativeScrollPx.value += forwardDelta
                    val curState = stateState.value
                    val nextChrome = chromeTracker.onWebtoonScrollDelta(
                        deltaPx = forwardDelta,
                        density = density.density,
                        autoHideEnabled = latestSettings.autoHideControls,
                        suspended = latestSuspendAutoHideBase || curState.zoomActive,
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
                            val lastKey = latestLastPageImageKey
                            val lastReady = lastKey != null && pageStatesState.value[lastKey] is PageImageState.Ready
                            latestOnForwardEndReached(lastReady)
                        }
                    }
                }
                return Offset.Zero
            }
        }
    }

    Box(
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
                        if (isInteraction && stateState.value.autoScrollPlaying) {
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
                                val hasMoreAfterLast = segLast != null && (segLast.chapterIndex - 1) in stateState.value.chapters.indices
                                if (hasMoreAfterLast) {
                                    latestOnLoadNextWebtoonSegment()
                                } else {
                                    val lastKey = latestLastPageImageKey
                                    val lastReady = lastKey != null && pageStatesState.value[lastKey] is PageImageState.Ready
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
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        latestOnAutoScrollPlayingChange(false)
                        onZoomChange(!stateState.value.zoomActive)
                    },
                    onTap = {
                        latestOnAutoScrollPlayingChange(false)
                        onToggleChrome()
                    },
                )
            }
            .then(
                if (zoomActive) {
                    Modifier.pointerInput(chapter.id) {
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
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 112.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .then(
                    if (zoomActive) {
                        Modifier.graphicsLayer {
                            scaleX = 2f
                            scaleY = 2f
                            translationX = zoomPanX
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            items(
                count = flatItems.size,
                key = { idx ->
                    when (val item = flatItems[idx]) {
                        is WebtoonFlatItem.Page -> "page:${item.chapter.id}:${item.pageIndex}"
                        is WebtoonFlatItem.Divider -> "divider:${item.prevChapter.id}:${item.nextSegment.chapter.id}"
                        is WebtoonFlatItem.EndFooter -> "end_footer:${item.lastChapter.id}"
                    }
                },
                contentType = { idx ->
                    when (flatItems[idx]) {
                        is WebtoonFlatItem.Page -> "page"
                        is WebtoonFlatItem.Divider -> "divider"
                        is WebtoonFlatItem.EndFooter -> "footer"
                    }
                },
            ) { idx ->
                when (val item = flatItems[idx]) {
                    is WebtoonFlatItem.Page -> {
                        val key = flatImageKeys[idx] ?: remember(item.url, targetSize) {
                            ReaderImageKey(item.url, targetSize.width, targetSize.height)
                        }
                        val imgState = collectPageImageState(imageController, key)
                        if (imgState is PageImageState.Ready) {
                            if (imgState.hdTiles.isNotEmpty()) {
                                HdTileStrip(
                                    tiles = imgState.hdTiles,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(hdTileStripAspectRatio(imgState.hdTiles)),
                                    contentDescription = "Page ${item.pageIndex + 1} of ${item.pageCount}",
                                )
                            } else {
                                val baseImage = imgState.image
                                if (baseImage != null) {
                                    val painter = remember(baseImage) {
                                        baseImage.asPainter(platformContext, filterQuality = FilterQuality.Medium)
                                    }
                                    Image(
                                        painter = painter,
                                        contentDescription = "Page ${item.pageIndex + 1} of ${item.pageCount}",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        } else {
                            val aspectRatioVersion = imageController.aspectRatioVersion.collectAsState().value
                            val placeholderRatio = remember(item.url, imgState, aspectRatioVersion, viewportWidthPx) {
                                val ratio = imageController.cachedAspectRatio(item.url) ?: WEBTOON_PLACEHOLDER_RATIO
                                val maxRatio = if (imgState is PageImageState.Error) WEBTOON_PLACEHOLDER_RATIO else viewportWidthPx.toFloat()
                                minOf(ratio, maxRatio)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(placeholderRatio)
                                    .background(FanaTheme.colors.readerPlaceholder),
                                contentAlignment = Alignment.Center,
                            ) {
                                when (imgState) {
                                    PageImageState.Idle, PageImageState.Loading -> {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            CircularProgressIndicator(color = FanaTheme.colors.readerOnBackdrop)
                                            Text(
                                                text = "Page ${item.pageIndex + 1} / ${item.pageCount}",
                                                color = FanaTheme.colors.readerOnBackdrop.copy(alpha = 0.7f),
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
                                            Text(imgState.message, color = FanaTheme.colors.readerOnBackdrop)
                                            Button(
                                                onClick = { onRetryPageSlot(ReaderPageSlot(item.chapter.id, item.pageIndex)) },
                                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                            ) {
                                                Text("Retry page ${item.pageIndex + 1}")
                                            }
                                        }
                                    }
                                    is PageImageState.Ready -> Unit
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
                                color = FanaTheme.colors.readerOnBackdropMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun collectPageImageState(
    imageController: ReaderImageController,
    key: ReaderImageKey,
): PageImageState {
    val registered = imageController.registeredStateForOrNull(key)
    if (registered != null) {
        return registered.collectAsState().value
    }
    imageController.perKeyRegistryVersion.collectAsState().value
    return imageController.registeredStateForOrNull(key)?.collectAsState()?.value
        ?: PageImageState.Idle
}

@Composable
private fun HdTileStrip(
    tiles: List<ImageBitmap>,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Box(
        modifier = modifier
            .semantics { contentDescription?.let { this.contentDescription = it } }
            .drawBehind {
                var y = 0f
                val wPx = size.width.toInt().coerceAtLeast(1)
                for (tile in tiles) {
                    val h = size.width * tile.height.toFloat() / tile.width.toFloat()
                    val nextY = y + h
                    val top = (y + 0.5f).toInt()
                    val bottom = (nextY + 0.5f).toInt()
                    drawImage(
                        image = tile,
                        dstOffset = IntOffset(0, top),
                        dstSize = IntSize(wPx, (bottom - top).coerceAtLeast(1)),
                        filterQuality = FilterQuality.Medium,
                    )
                    y = nextY
                }
            },
    )
}

// width / sum of tile heights rendered at the first tile's width, matching ContentScale.FillWidth
private fun hdTileStripAspectRatio(tiles: List<ImageBitmap>): Float {
    val first = tiles.firstOrNull() ?: return 0.66f
    val width = first.width.toFloat()
    if (width <= 0f) return 0.66f
    var totalHeight = 0f
    for (tile in tiles) {
        val tileWidth = tile.width.toFloat()
        if (tileWidth <= 0f) return 0.66f
        totalHeight += width * tile.height.toFloat() / tileWidth
    }
    return if (totalHeight > 0f && totalHeight.isFinite()) width / totalHeight else 0.66f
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
        HorizontalDivider(color = FanaTheme.colors.readerDivider)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Finished: ${formatChapterLabel(prevChapter)}",
            style = MaterialTheme.typography.labelMedium,
            color = FanaTheme.colors.readerOnBackdrop.copy(alpha = 0.65f),
        )
        Text(
            text = "Next: ${formatChapterLabel(nextSegment.chapter)}",
            style = MaterialTheme.typography.titleSmall,
            color = FanaTheme.colors.readerOnBackdrop,
        )
        when {
            nextSegment.isLoading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        color = FanaTheme.colors.readerOnBackdrop,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "Loading chapter…",
                        style = MaterialTheme.typography.bodySmall,
                        color = FanaTheme.colors.readerOnBackdropMuted,
                    )
                }
            }
            nextSegment.isUnavailable -> {
                Text(
                    text = "No readable pages for this chapter",
                    style = MaterialTheme.typography.bodySmall,
                    color = FanaTheme.colors.readerOnBackdropMuted,
                )
            }
            nextSegment.error != null -> {
                val segmentError = nextSegment.error ?: return@Column
                Text(
                    text = segmentError,
                    style = MaterialTheme.typography.bodySmall,
                    color = FanaTheme.colors.readerOnBackdropError,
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
        HorizontalDivider(color = FanaTheme.colors.readerDivider)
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
    stateState: State<ReaderUiState>,
    mangaKey: MangaKey,
    currentChapter: Chapter?,
    saveWarning: String?,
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
    val state = stateState.value
    val visible = state.chromeVisible
    LaunchedEffect(visible) {
        if (!visible) onControlFocusChange(false)
    }
    val chapterTitle = currentChapter?.let { formatChapterLabel(it) } ?: "Chapter"
    val heroKey = currentChapter?.let { ch ->
        state.heroOriginKey?.takeIf { it == chapterHeroKey(mangaKey.sourceId, mangaKey.mangaId, ch.id) }
    }
    val barColor = FanaTheme.colors.readerChrome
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
                    saveWarning?.let { warning ->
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
                                    val defaultSliderColors = SliderDefaults.colors()
                                    val primaryColor = MaterialTheme.colorScheme.primary
                                    val inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.24f)
                                    val sliderColors = remember(defaultSliderColors, primaryColor, inactiveTrackColor) {
                                        defaultSliderColors.copy(
                                            thumbColor = primaryColor,
                                            activeTrackColor = primaryColor,
                                            inactiveTrackColor = inactiveTrackColor,
                                        )
                                    }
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
                                        colors = sliderColors,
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
    onToggleChapterRead: (String) -> Unit,
    /** The container colour behind the list: the row must cover the swipe hint drawn under it. */
    rowBackground: Color,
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
            items(
                items = chapters,
                key = { it.id },
                contentType = { "chapter" },
            ) { chapter ->
                val isCurrent = chapter.id == currentChapterId
                val cp = historyByChapterId[chapter.id]
                val isRead = cp?.completed == true
                val label = remember(chapter) { formatChapterLabel(chapter) }
                val status = when {
                    isCurrent -> "Current"
                    isRead -> "Read"
                    cp != null -> "Page ${cp.pageIndex + 1} of ${cp.pageCount}"
                    else -> null
                }
                val dismissState = rememberSwipeToDismissBoxState()
                // A swipe only flips the flag; the row itself springs back so the list stays put.
                LaunchedEffect(dismissState.currentValue) {
                    if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                        onToggleChapterRead(chapter.id)
                        dismissState.reset()
                    }
                }
                SwipeToDismissBox(
                    state = dismissState,
                    backgroundContent = {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                            .defaultMinSize(minHeight = 52.dp)
                            .background(rowBackground)
                            .clickable { onSelectChapter(chapter) }
                            .semantics {
                                selected = isCurrent
                                customActions = listOf(
                                    CustomAccessibilityAction(if (isRead) "Mark unread" else "Mark read") {
                                        onToggleChapterRead(chapter.id)
                                        true
                                    },
                                )
                            }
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

private class FloatHolder(var value: Float = 0f)

private class BooleanHolder(var value: Boolean = false)

@Composable
private fun ReaderProgressBar(
    stateState: State<ReaderUiState>,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val state = stateState.value
    if (state.pages.isEmpty()) return
    val targetFraction = ((state.currentPageIndex + 1).toFloat() / state.pages.size.toFloat()).coerceIn(0f, 1f)
    val progressFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (reduceMotion) tween(0) else tween(150),
        label = "reader_progress",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(2.5.dp)
            .background(FanaTheme.colors.readerProgressTrack),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = progressFractionState.value
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

@Composable
private fun ChapterEndOverlayHost(
    stateState: State<ReaderUiState>,
    settings: ReaderSettings,
    onNextChapter: () -> Unit,
    onRetryAutoNext: () -> Unit,
    onDismissEnd: () -> Unit,
) {
    val state = stateState.value
    if (!state.chapterEndReached) return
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
            onNextChapter = onNextChapter,
            onRetryAutoNext = onRetryAutoNext,
            onDismissEnd = onDismissEnd,
        )
    }
}

private data class WebtoonViewportSnapshotKey(
    val firstVisibleFlatIndex: Int,
    val lastVisibleFlatIndex: Int,
    val centerFlatIndex: Int,
    val flatPagesCount: Int,
    val aheadPx: Int,
    val leadingIndex: Int,
    val offsetBucket: Int,
    val canScrollForward: Boolean,
    val leadingReady: Boolean,
    val autoScrollPlaying: Boolean,
)
