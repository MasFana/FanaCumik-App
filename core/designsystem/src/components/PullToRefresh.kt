package com.masfana.fanacumik.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.masfana.fanacumik.app.AppIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Pull-to-refresh only reacts to nested scroll, so full-screen empty/error states need a scrollable lane.
private const val REFRESH_INDICATOR_TIMEOUT_MS = 8_000L

@OptIn(ExperimentalMaterial3Api::class)
class ControlledPullToRefreshState(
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
fun rememberControlledPullToRefreshState(): ControlledPullToRefreshState =
    remember { ControlledPullToRefreshState() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshHost(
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
fun RefreshIconButton(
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
fun PullableCenterBox(
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            Box(
                modifier = Modifier.fillParentMaxSize(),
                contentAlignment = alignment,
            ) { content() }
        }
    }
}
