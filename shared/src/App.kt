package com.masfana.fanacumik

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.masfana.fanacumik.resources.Res
import com.masfana.fanacumik.resources.fana_mascot
import kotlinx.coroutines.delay
import org.jetbrains.compose.reload.DevelopmentEntryPoint
import org.jetbrains.compose.resources.painterResource

private val NightInk = Color(0xFF101115)
private val PaperIvory = Color(0xFFF4EFE7)
private val EmberOrange = Color(0xFFFF693C)
private val EmberOrangeLight = Color(0xFFC23F16)
private val PanelCharcoal = Color(0xFF25252C)

private val LightColors = lightColorScheme(
    primary = EmberOrangeLight,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFD8CC),
    onPrimaryContainer = Color(0xFF3D1103),
    secondary = PanelCharcoal,
    onSecondary = PaperIvory,
    secondaryContainer = Color(0xFFE7E0D5),
    onSecondaryContainer = NightInk,
    background = PaperIvory,
    onBackground = NightInk,
    surface = PaperIvory,
    onSurface = NightInk,
    surfaceContainerLow = Color(0xFFEDE6DC),
    surfaceContainer = Color(0xFFE7E0D5),
    surfaceContainerHigh = Color(0xFFE0D9CD),
    surfaceContainerHighest = Color(0xFFD5CDC0),
    onSurfaceVariant = Color(0xFF4B4A50),
    outlineVariant = Color(0xFFCCC4B7),
)

private val DarkColors = darkColorScheme(
    primary = EmberOrange,
    onPrimary = NightInk,
    primaryContainer = Color(0xFF4A2116),
    onPrimaryContainer = Color(0xFFFFD8CC),
    secondary = PanelCharcoal,
    onSecondary = PaperIvory,
    secondaryContainer = PanelCharcoal,
    onSecondaryContainer = PaperIvory,
    background = NightInk,
    onBackground = PaperIvory,
    surface = Color(0xFF18181E),
    onSurface = PaperIvory,
    surfaceContainerLow = Color(0xFF1A1A21),
    surfaceContainer = Color(0xFF1F1F26),
    surfaceContainerHigh = PanelCharcoal,
    surfaceContainerHighest = Color(0xFF303038),
    onSurfaceVariant = Color(0xFFB9B4AC),
    outlineVariant = Color(0xFF363640),
)

@Composable
internal fun FanaCumikTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxSize(),
            content = content,
        )
    }
}

private fun AppRoute.depth(): Int = when (this) {
    AppRoute.Sources -> 0
    AppRoute.History -> 1
    is AppRoute.Browse -> 1
    is AppRoute.Details -> 2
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

    val backStack by vm.backStack.collectAsState()
    val browseState by vm.browse.collectAsState()
    val detailsState by vm.details.collectAsState()
    val historyState by vm.history.collectAsState()
    val readerState by vm.reader.collectAsState()
    val settings by vm.settings.collectAsState()
    val settingsSheet by vm.settingsSheet.collectAsState()

    val currentRoute = backStack.lastOrNull() ?: AppRoute.Sources

    PlatformBackHandler(
        enabled = backStack.size > 1 ||
            settingsSheet.open ||
            (currentRoute is AppRoute.Browse && browseState.searchExpanded) ||
            (currentRoute == AppRoute.History && historyState.searchExpanded),
        onBack = vm::navigateBack,
    )

    val browseGridState = rememberLazyGridState()
    val historyListState = rememberLazyListState()
    val detailsListStates = remember { mutableMapOf<MangaKey, androidx.compose.foundation.lazy.LazyListState>() }

    FanaCumikTheme {
        SharedTransitionLayout {
            AnimatedContent(
                targetState = currentRoute,
                contentKey = { route ->
                    when (route) {
                        AppRoute.Sources -> "sources"
                        is AppRoute.Browse -> "browse:${route.sourceId}"
                        AppRoute.History -> "history"
                        is AppRoute.Details -> "details:${route.mangaKey.sourceId}:${route.mangaKey.mangaId}"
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
                        SourcesScreen(
                            state = browseState,
                            imageLoader = services.imageLoader,
                            reduceMotion = settings.reduceMotion,
                            onSelectSource = vm::openSource,
                            onRetrySources = { vm.loadSources(forceRefresh = true) },
                            onContinueReading = vm::continueFromBrowse,
                            onOpenHistory = vm::openHistoryScreen,
                            onOpenSettings = { vm.openSettingsSheet(fromReader = false) },
                        )
                    }
                    is AppRoute.Browse -> {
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
                        HistoryScreen(
                            state = historyState,
                            sources = browseState.sources,
                            listState = historyListState,
                            imageLoader = services.imageLoader,
                            reduceMotion = settings.reduceMotion,
                            onBack = vm::navigateBack,
                            onSearchExpandChange = vm::setHistorySearchExpanded,
                            onSearchChange = vm::onHistorySearchQueryChanged,
                            onLoadMore = { vm.loadHistory(refresh = false) },
                            onRetry = { vm.loadHistory(refresh = true) },
                            onOpenEntry = vm::openFromHistory,
                            onClearHistory = vm::clearHistory,
                            onDeleteEntry = vm::deleteHistoryEntry,
                        )
                    }
                    is AppRoute.Details -> {
                        val listState = detailsListStates.getOrPut(route.mangaKey) {
                            androidx.compose.foundation.lazy.LazyListState()
                        }
                        val lastOpenedChapter = detailsState.latestForManga?.chapterId
                        DetailsScreen(
                            state = detailsState,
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
                        )
                    }
                    is AppRoute.Reader -> {
                        ReaderScreen(
                            state = readerState,
                            settings = settings,
                            isAndroid = services.platform.isAndroid,
                            imageController = vm.imageController,
                            settingsOpen = settingsSheet.open,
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

        SettingsSheet(
            sheetState = settingsSheet,
            settings = settings,
            readerMode = readerState.mode,
            isAndroid = services.platform.isAndroid,
            onDismiss = vm::closeSettingsSheet,
            onAutoNextChange = vm::setAutoNext,
            onPrefetchChange = vm::setPrefetch,
            onAutoScrollSecondsChange = vm::setAutoScrollSeconds,
            onAutoHideChange = vm::setAutoHideControls,
            onReduceMotionChange = vm::setReduceMotion,
            onKeepScreenOnChange = vm::setKeepScreenOn,
            onFullscreenChange = vm::setFullscreen,
            onReaderModeChange = vm::setReaderMode,
            onCacheEnabledChange = vm::setCacheEnabled,
            onMaxCacheSizeMbChange = vm::setMaxCacheSizeMb,
            onClearCaches = vm::clearCaches,
        )
        LaunchSplashOverlay(reduceMotion = settings.reduceMotion)
    }
}

@Composable
private fun LaunchSplashOverlay(reduceMotion: Boolean) {
    if (LocalInspectionMode.current) return
    var visible by remember { mutableStateOf(!reduceMotion) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            visible = false
        } else {
            delay(450L)
            visible = false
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
                .background(NightInk),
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
                    color = PaperIvory,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(EmberOrange),
                )
            }
        }
    }
}
