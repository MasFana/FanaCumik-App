package com.masfana.fanacumik.catalog

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.masfana.fanacumik.app.AppIcons
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.design.FanaLabelChip
import com.masfana.fanacumik.design.FanaSkeleton
import com.masfana.fanacumik.design.FanaSkeletonText
import com.masfana.fanacumik.design.FanaStatusMessage
import com.masfana.fanacumik.design.HeaderIconButton
import com.masfana.fanacumik.design.MinimalHeaderBar
import com.masfana.fanacumik.design.PullToRefreshHost
import com.masfana.fanacumik.design.PullableCenterBox
import com.masfana.fanacumik.design.RefreshIconButton
import com.masfana.fanacumik.design.rememberSkeletonPulse
import com.masfana.fanacumik.vm.BrowseUiState

/**
 * The shape the default source row draws: a name line and the trailing chevron. The real row adds
 * its second line only for the selected source, so the placeholder keeps the row's 56 dp floor.
 */
@Composable
private fun SourceSkeletonRow(pulse: () -> Float) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            FanaSkeletonText(
                style = MaterialTheme.typography.bodyLarge,
                pulse = pulse,
                widthFraction = 0.45f,
            )
        }
        FanaSkeleton(modifier = Modifier.size(18.dp), pulse = pulse)
    }
}

@Composable
fun SourcesScreen(
    state: BrowseUiState,
    listState: LazyListState,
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
                isLoadingBarVisible = state.sourcesLoading,
                onBack = null,
            ) {
                RefreshIconButton(
                    isRefreshing = state.sourcesLoading,
                    onClick = onRetrySources,
                    contentDescription = "Refresh sources",
                )
                HeaderIconButton(
                    icon = AppIcons.History,
                    contentDescription = "History",
                    onClick = onOpenHistory,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
                HeaderIconButton(
                    icon = AppIcons.Settings,
                    contentDescription = "Settings",
                    onClick = onOpenSettings,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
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
                Crossfade(
                    targetState = state.sourcesLoading && state.sources.isEmpty(),
                    animationSpec = if (reduceMotion) tween(0) else tween(durationMillis = 180),
                    label = "sources_loading",
                ) { loading ->
                    if (loading) {
                        val skeletonPulse = rememberSkeletonPulse(reduceMotion)
                        PullableCenterBox(modifier = Modifier.fillMaxSize(), alignment = Alignment.TopCenter) {
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 720.dp)
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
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
                                        repeat(5) { idx ->
                                            SourceSkeletonRow(pulse = skeletonPulse)
                                            if (idx < 4) {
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
                    } else {
                        when {
                            state.sourcesError != null && state.sources.isEmpty() -> {
                                PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                                    FanaStatusMessage(
                                        state.sourcesError,
                                        modifier = Modifier.padding(24.dp),
                                        actionLabel = "Retry",
                                        onAction = onRetrySources,
                                    )
                                }
                            }

                            state.sources.isEmpty() -> {
                                PullableCenterBox(modifier = Modifier.fillMaxSize()) {
                                    FanaStatusMessage(
                                        "No sources available",
                                        actionLabel = "Retry",
                                        onAction = onRetrySources,
                                    )
                                }
                            }

                            else -> {
                                LazyColumn(
                                    state = listState,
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
                                                            FanaLabelChip(text = sourceName)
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
    }
}
