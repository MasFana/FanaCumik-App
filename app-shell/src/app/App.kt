package com.masfana.fanacumik.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.LocalPlatformContext
import com.masfana.fanacumik.cache.CacheManager
import com.masfana.fanacumik.cache.CacheManagerScreen
import com.masfana.fanacumik.cache.ChapterDownloadKey
import com.masfana.fanacumik.catalog.BrowseScreen
import com.masfana.fanacumik.catalog.DetailsScreen
import com.masfana.fanacumik.catalog.HistoryScreen
import com.masfana.fanacumik.catalog.SettingsSheet
import com.masfana.fanacumik.catalog.SourcesScreen
import com.masfana.fanacumik.design.ColorPalette
import com.masfana.fanacumik.design.FanaTheme
import com.masfana.fanacumik.platform.PlatformBackHandler
import com.masfana.fanacumik.platform.rememberAppServices
import com.masfana.fanacumik.reader.ReaderScreen
import com.masfana.fanacumik.reader.ReaderSettings
import com.masfana.fanacumik.resources.Res
import com.masfana.fanacumik.resources.fana_mascot
import com.masfana.fanacumik.vm.AppRoute
import com.masfana.fanacumik.vm.MangaAppViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.reload.DevelopmentEntryPoint
import org.jetbrains.compose.resources.painterResource

private fun AppRoute.depth(): Int = when (this) {
    AppRoute.Sources -> 0
    AppRoute.History -> 1
    is AppRoute.Browse -> 1
    is AppRoute.Details -> 2
    AppRoute.CacheManager -> 2
    is AppRoute.Reader -> 3
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
@Preview
@DevelopmentEntryPoint
fun App() {
    val services = rememberAppServices()
    val platformContext = LocalPlatformContext.current
    val vm: MangaAppViewModel = viewModel { MangaAppViewModel(services, platformContext) }

    val backStack by vm.backStack.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()

    val currentRoute = backStack.lastOrNull() ?: AppRoute.Sources

    BackHandlerHost(
        vm = vm,
        backStackSize = backStack.size,
        currentRoute = currentRoute,
    )

    val browseGridState = rememberLazyGridState()
    val historyListState = rememberLazyListState()
    val sourcesListState = rememberLazyListState()
    // Only a new listing (another source, or a search) starts at its first item: coming back from
    // details or the reader keeps the offset the list was left at.
    val browseListingKey by remember(vm) {
        vm.browse.map { it.selectedSourceId to it.searchQuery }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    LaunchedEffect(browseListingKey) {
        if (browseListingKey != null) browseGridState.scrollToItem(0)
    }
    // The Continue reading card arrives with the local history read, and the list would anchor the
    // first source row to hold its place, which leaves the card above the viewport.
    val continueCardPresent by remember(vm) {
        vm.browse.map { it.latestHistory != null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    LaunchedEffect(continueCardPresent) {
        if (continueCardPresent) sourcesListState.scrollToItem(0)
    }
    FanaTheme {
        SharedTransitionLayout {
            AnimatedContent(
                targetState = currentRoute,
                contentKey = { route ->
                    when (route) {
                        AppRoute.Sources -> "sources"
                        is AppRoute.Browse -> "browse:${route.sourceId}"
                        AppRoute.History -> "history"
                        is AppRoute.Details -> "details:${route.mangaKey.sourceId}:${route.mangaKey.mangaId}"
                        AppRoute.CacheManager -> "cache_manager"
                        is AppRoute.Reader -> "reader:${route.mangaKey.sourceId}:${route.mangaKey.mangaId}"
                    }
                },
                transitionSpec = {
                    if (settings.reduceMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        val forward = targetState.depth() >= initialState.depth()
                        val slideSpec = spring<androidx.compose.ui.unit.IntOffset>(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        )
                        val fadeSpec = spring<Float>(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        )
                        val enter = slideInHorizontally(slideSpec) { w -> if (forward) w / 5 else -w / 6 } + fadeIn(fadeSpec)
                        val exit = slideOutHorizontally(slideSpec) { w -> if (forward) -w / 6 else w / 5 } + fadeOut(fadeSpec)
                        enter togetherWith exit
                    }
                },
                label = "route_transition",
            ) { route ->
                when (route) {
                    AppRoute.Sources -> {
                        val browseState by vm.browse.collectAsStateWithLifecycle()
                        SourcesScreen(
                            state = browseState,
                            listState = sourcesListState,
                            imageLoader = services.imageLoader,
                            reduceMotion = settings.reduceMotion,
                            onSelectSource = vm::openSource,
                            onRetrySources = { vm.loadSources(forceRefresh = true) },
                            onContinueReading = vm::continueFromBrowse,
                            onOpenContinueDetails = vm::openContinueDetails,
                            onOpenHistory = vm::openHistoryScreen,
                            onOpenSettings = { vm.openSettingsSheet(fromReader = false) },
                        )
                    }
                    is AppRoute.Browse -> {
                        val browseState by vm.browse.collectAsStateWithLifecycle()
                        BrowseScreen(
                            sourceId = route.sourceId,
                            state = browseState,
                            gridState = browseGridState,
                            imageLoader = services.imageLoader,
                            reduceMotion = settings.reduceMotion,
                            onBackToSources = vm::navigateBack,
                            onSearchExpandChange = vm::setBrowseSearchExpanded,
                            onSearchChange = vm::onSearchQueryChanged,
                            onSearchSubmit = vm::submitSearchImmediate,
                            onRefresh = vm::refreshBrowse,
                            onLoadNextPage = vm::loadNextBrowsePage,
                            onRetryAppend = vm::retryBrowseAppend,
                            onOpenManga = vm::openDetails,
                            onOpenSettings = { vm.openSettingsSheet(fromReader = false) },
                        )
                    }
                    AppRoute.History -> {
                        val historyState by vm.history.collectAsStateWithLifecycle()
                        val sources by remember(vm) {
                            vm.browse.map { it.sources }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = vm.browse.value.sources)
                        val localCompletedState = vm.localCompletedDownloads.collectAsStateWithLifecycle()
                        HistoryScreen(
                            state = historyState,
                            sources = sources,
                            listState = historyListState,
                            imageLoader = services.imageLoader,
                            reduceMotion = settings.reduceMotion,
                            onBack = vm::navigateBack,
                            onSearchExpandChange = vm::setHistorySearchExpanded,
                            onSearchChange = vm::onHistorySearchQueryChanged,
                            onLoadMore = { vm.loadHistory(refresh = false) },
                            onRetry = { vm.loadHistory(refresh = true, userInitiated = true) },
                            onRefresh = { vm.loadHistory(refresh = true, userInitiated = true) },
                            onOpenEntry = vm::openDetailsFromHistory,
                            onResumeEntry = vm::openFromHistory,
                            onClearHistory = vm::clearHistory,
                            onDeleteEntry = vm::deleteHistoryEntry,
                            onOpenDownloads = vm::openCacheManager,
                            downloadedMangas = localCompletedState.value.keys,
                        )
                    }
                    is AppRoute.Details -> {
                        val detailsState by vm.details.collectAsStateWithLifecycle()
                        val localDownloadsState = vm.localDownloads.collectAsStateWithLifecycle()
                        val localCompletedState = vm.localCompletedDownloads.collectAsStateWithLifecycle()
                        val listState = rememberSaveable(
                            route.mangaKey.sourceId,
                            route.mangaKey.mangaId,
                            saver = LazyListState.Saver,
                        ) {
                            LazyListState()
                        }
                        val lastOpenedChapter = detailsState.latestForManga?.chapterId
                        DetailsScreen(
                            state = detailsState,
                            notices = vm.catalogNotices.messages,
                            listState = listState,
                            imageLoader = services.imageLoader,
                            reduceMotion = settings.reduceMotion,
                            lastOpenedChapterId = lastOpenedChapter,
                            sharedTransitionScope = this@SharedTransitionLayout,
                            animatedVisibilityScope = this@AnimatedContent,
                            onBack = vm::navigateBack,
                            onRefresh = vm::refreshDetails,
                            onOpenSettings = { vm.openSettingsSheet(fromReader = false) },
                            onPrimaryAction = { action ->
                                vm.openChapterFromDetails(action.chapter, isReread = action.isReread)
                            },
                            onOpenChapter = { ch ->
                                val isReread = detailsState.historyByChapterId[ch.id]?.completed == true
                                vm.openChapterFromDetails(ch, isReread = isReread)
                            },
                            supportsLocalDisk = vm.supportsLocalDisk,
                            onSetChaptersRead = vm::setChaptersRead,
                            onEnterChapterSelection = vm::enterChapterSelection,
                            onToggleChapterSelection = vm::toggleChapterSelection,
                            onSelectChapters = vm::selectChapters,
                            onClearChapterSelection = { vm.clearChapterSelection(exitMode = true) },
                            localProgressFor = { id ->
                                localDownloadsState.value[ChapterDownloadKey(route.mangaKey, id)]
                                    ?: localCompletedState.value[route.mangaKey]?.get(id)
                            },
                            onCacheChapterLocal = vm::cacheChapterLocal,
                            onCacheChaptersLocal = vm::cacheChaptersLocal,
                            onCancelChapterLocal = vm::cancelChapterLocal,
                            onDeleteChapterLocal = vm::deleteChapterLocal,
                            onCacheSeriesLocal = vm::cacheSeriesLocal,
                            onCancelSeriesLocal = vm::cancelSeriesLocal,
                            onDeleteSeriesLocal = vm::deleteSeriesLocal,
                        )
                    }
                    AppRoute.CacheManager -> {
                        val cacheState by vm.cacheManagerState.collectAsStateWithLifecycle()
                        val sources by remember(vm) {
                            vm.browse.map { it.sources }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = vm.browse.value.sources)
                        val liveTiles by vm.imageController.liveTiles.collectAsStateWithLifecycle()
                        CacheManagerScreen(
                            state = cacheState,
                            notices = vm.cacheNotices.messages,
                            sources = sources,
                            liveTiles = liveTiles,
                            imageLoader = services.imageLoader,
                            reduceMotion = settings.reduceMotion,
                            resolveLocalUri = { rel -> services.localStorageBridge.resolveLocalFileUri(rel) },
                            onBack = vm::navigateBack,
                            onRefresh = vm::refreshCacheManager,
                            onCleanDangling = vm::cleanDanglingCache,
                            onSyncSeries = { series -> vm.syncSeriesInCacheManager(series.sourceId, series.mangaId) },
                            onOpenCachedChapter = vm::openCachedChapterOffline,
                            onDeleteSeries = { series -> vm.deleteCachedSeries(series.sourceId, series.mangaId) },
                            onDeleteChapter = { series, ch -> vm.deleteCachedChapter(series.sourceId, series.mangaId, ch.chapterId) },
                            onDeleteImage = { series, ch, img -> vm.deleteCachedImage(series.sourceId, series.mangaId, ch.chapterId, img) },
                            onDeleteOtherCategory = vm::deleteOtherCacheCategory,
                            onDeleteOtherEntry = vm::deleteOtherCacheEntry,
                            onClearAutoCaches = vm::clearAutoCachesFromManager,
                            onClearLocalChapters = vm::clearAllLocalChaptersFromManager,
                            onClearAllCaches = vm::clearAllCachesFromManager,
                        )
                    }
                    is AppRoute.Reader -> {
                        val readerState by vm.reader.collectAsStateWithLifecycle()
                        val settingsOpen by remember(vm) {
                            vm.settingsSheet.map { it.open }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = vm.settingsSheet.value.open)
                        ReaderScreen(
                            state = readerState,
                            notices = vm.readerNotices.messages,
                            settings = settings,
                            isAndroid = services.platform.isAndroid,
                            isDesktop = services.platform.isDesktop,
                            imageController = vm.imageController,
                            settingsOpen = settingsOpen,
                            sharedTransitionScope = this@SharedTransitionLayout,
                            animatedVisibilityScope = this@AnimatedContent,
                            onBack = vm::navigateBack,
                            onRetryManifest = vm::retryChapterManifest,
                            onSelectChapter = vm::selectChapterInReader,
                            onPreviousChapter = vm::goPreviousChapter,
                            onNextChapter = vm::goNextChapterManual,
                            onRetryAutoNext = vm::retryAutoNext,
                            onUpdateImagePlan = vm::updateImagePlan,
                            onRetryPageSlot = vm::onPageSlotRetry,
                            onVisiblePositionChanged = vm::onVisiblePositionChanged,
                            onForwardEndReached = vm::onReaderForwardEndReached,
                            onBacktrackedFromEnd = vm::onUserBacktrackedFromEnd,
                            onRestoreCompleted = vm::onRestoreCompleted,
                            onUpdateWebtoonImagePlan = vm::updateWebtoonImagePlan,
                            onWebtoonActivePositionChanged = vm::onWebtoonActivePositionChanged,
                            onLoadNextWebtoonSegment = vm::ensureNextWebtoonSegmentLoaded,
                            onRetryWebtoonSegment = vm::retryWebtoonSegment,
                            onChromeVisibleChange = vm::setReaderChromeVisible,
                            onToggleChrome = vm::toggleReaderChrome,
                            onZoomChange = vm::setZoomActive,
                            onAutoScrollPlayingChange = vm::setAutoScrollPlaying,
                            onChaptersOverlayChange = vm::setChaptersOverlayVisible,
                            onJumpToPage = vm::jumpToPage,
                            onOpenSettings = { vm.openSettingsSheet(fromReader = true) },
                            onCycleReaderMode = vm::cycleReaderMode,
                            onToggleFullscreenShortcut = { vm.setFullscreen(!settings.fullscreen) },
                            onAppBackgrounded = vm::onReaderAppBackgrounded,
                        )
                    }
                }
            }
        }

        SettingsSheetHost(
            vm = vm,
            settings = settings,
            isAndroid = services.platform.isAndroid,
            supportsCustomDns = services.platform.supportsCustomDns,
        )
        // Plain collectAsState: the cover has to clear on the first frames, before the lifecycle
        // reaches STARTED.
        val homeHasSources by remember(vm) {
            vm.browse.map { it.sources.isNotEmpty() }.distinctUntilChanged()
        }.collectAsState(initial = false)
        LaunchSplashOverlay(
            reduceMotion = settings.reduceMotion,
            contentReady = homeHasSources,
        )
    }
}

@Composable
private fun BackHandlerHost(
    vm: MangaAppViewModel,
    backStackSize: Int,
    currentRoute: AppRoute,
) {
    val settingsOpen by remember(vm) {
        vm.settingsSheet.map { it.open }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = vm.settingsSheet.value.open)
    val browseSearchExpanded = if (currentRoute is AppRoute.Browse) {
        val expanded by remember(vm) {
            vm.browse.map { it.searchExpanded }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = vm.browse.value.searchExpanded)
        expanded
    } else {
        false
    }
    val historySearchExpanded = if (currentRoute == AppRoute.History) {
        val expanded by remember(vm) {
            vm.history.map { it.searchExpanded }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = vm.history.value.searchExpanded)
        expanded
    } else {
        false
    }
    PlatformBackHandler(
        enabled = backStackSize > 1 ||
            settingsOpen ||
            browseSearchExpanded ||
            historySearchExpanded,
        onBack = vm::navigateBack,
    )
}

@Composable
private fun SettingsSheetHost(
    vm: MangaAppViewModel,
    settings: ReaderSettings,
    isAndroid: Boolean,
    supportsCustomDns: Boolean,
) {
    val settingsSheet by vm.settingsSheet.collectAsStateWithLifecycle()
    if (!settingsSheet.open) return
    val readerMode by remember(vm) {
        vm.reader.map { it.mode }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = vm.reader.value.mode)
    SettingsSheet(
        sheetState = settingsSheet,
        notices = vm.settingsNotices.messages,
        settings = settings,
        readerMode = readerMode,
        isAndroid = isAndroid,
        supportsCustomDns = supportsCustomDns,
        onDismiss = vm::closeSettingsSheet,
        onAutoNextChange = vm::setAutoNext,
        onPrefetchChange = vm::setPrefetch,
        onAutoScrollSecondsChange = vm::setAutoScrollSeconds,
        onAutoHideChange = vm::setAutoHideControls,
        onReduceMotionChange = vm::setReduceMotion,
        onKeepScreenOnChange = vm::setKeepScreenOn,
        onFullscreenChange = vm::setFullscreen,
        onReaderModeChange = vm::setReaderMode,
        onImageScaleTypeChange = vm::setImageScaleType,
        onCacheEnabledChange = vm::setCacheEnabled,
        onDataSaverChange = vm::setDataSaver,
        onClearCacheOnCloseChange = vm::setClearCacheOnClose,
        onMaxCacheSizeMbChange = vm::setMaxCacheSizeMb,
        onDnsEnabledChange = vm::setDnsEnabled,
        onDnsProviderChange = vm::setDnsProvider,
        onDnsCustomEndpointsChange = vm::setDnsCustomEndpoints,
        onOpenCacheManager = vm::openCacheManager,
        onClearCaches = vm::clearCaches,
    )
}

@Composable
private fun LaunchSplashOverlay(reduceMotion: Boolean, contentReady: Boolean) {
    if (LocalInspectionMode.current) return
    var splashVisible by remember { mutableStateOf(!reduceMotion) }
    var visible by remember { mutableStateOf(!reduceMotion) }
    if (!splashVisible) return
    LaunchedEffect(reduceMotion, contentReady) {
        if (reduceMotion) {
            visible = false
            splashVisible = false
        } else {
            // Hold the cover for the first frames only: with the home list on screen there is
            // nothing left to hide, otherwise the 450 ms floor and 250 ms fade cap the wait.
            if (!contentReady) delay(450L)
            visible = false
            delay(250L)
            splashVisible = false
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ColorPalette.nightInk),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Image(
                    painter = painterResource(Res.drawable.fana_mascot),
                    contentDescription = "Fana Cumik",
                    modifier = Modifier
                        .size(120.dp)
                        .clip(RoundedCornerShape(28.dp)),
                )
                Text(
                    text = "Fana Cumik",
                    color = ColorPalette.paperIvory,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(ColorPalette.emberOrange),
                )
            }
        }
    }
}
