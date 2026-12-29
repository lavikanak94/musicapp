package com.mochy.android.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.playback.QueueLogic
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.ui.ArtworkBox
import com.mochy.android.ui.MochyUiState
import com.mochy.android.ui.TrackRow
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.screens.ActionPill
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

private val QueueSlideEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

/**
 * Four staggered oscillating equalizer bars while [isPlaying], or a play icon when paused.
 */
@Composable
fun WaveformBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = Color.White,
) {
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        var lastNs = 0L
        while (isActive) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs).toFloat() / 1_000_000_000f).coerceIn(0f, 0.05f)
                    phase += dt * 5.0f
                }
                lastNs = ns
            }
        }
    }

    Box(
        modifier = modifier.size(width = 20.dp, height = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isPlaying,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(160)) },
            label = "waveformPlayState",
        ) { playing ->
            if (playing) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val offsets = floatArrayOf(0.0f, 1.4f, 2.7f, 4.1f)
                    val barW = 2.8.dp.toPx()
                    val gap = 2.4.dp.toPx()
                    val totalW = offsets.size * barW + (offsets.size - 1) * gap
                    val startX = (size.width - totalW) * 0.5f
                    val minH = 4.5.dp.toPx()
                    val extraH = 12.5.dp.toPx()
                    val radius = barW * 0.5f

                    for (i in offsets.indices) {
                        val wave = 0.5f + 0.5f * sin(phase * 1.4f + offsets[i])
                        val barH = (minH + wave * extraH).coerceAtMost(size.height)
                        val x = startX + i * (barW + gap)
                        val y = (size.height - barH) * 0.5f
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x, y),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(radius, radius),
                        )
                    }
                }
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_play),
                    contentDescription = null,
                    tint = barColor.copy(alpha = 0.92f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/**
 * Shared Apple Music / Desktop Queue view used by both the top-level Queue tab
 * (`showNowPlayingCard = true`) and the Now Playing Queue sheet (`showNowPlayingCard = false`).
 */
@Composable
fun QueueContentPanel(
    state: MochyUiState,
    bottomPad: Dp,
    showNowPlayingCard: Boolean,
    onOpenNowPlaying: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutomix: () -> Unit,
    onClearQueue: () -> Unit,
    onClearHistory: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onPlayAutomixIndex: (Int) -> Unit,
    onPlayHistory: (List<Track>, Int) -> Unit,
    onMoreTrack: (Track) -> Unit,
    modifier: Modifier = Modifier,
    onPlayPlayedHistoryIndex: (Int) -> Unit = {},
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val playedHistory = state.playedHistory
    val anchorItemIndex = if (playedHistory.isNotEmpty()) playedHistory.size + 1 else 0
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = anchorItemIndex)
    var didInitialAnchor by remember { mutableStateOf(false) }

    val baseQueueOffset = (state.queueIndex + 1).coerceAtLeast(0)
    val upNextItems = state.queue.drop(baseQueueOffset)
    val upNextCountState by rememberUpdatedState(upNextItems.size)
    val baseQueueOffsetState by rememberUpdatedState(baseQueueOffset)

    // Stable per-occurrence keys so duplicate songs never collide during drags or animations.
    val upNextKeys = remember(upNextItems) {
        val seen = HashMap<String, Int>(upNextItems.size)
        upNextItems.map { t ->
            val key = QueueLogic.stableTrackKey(t)
            val occ = (seen[key] ?: 0) + 1
            seen[key] = occ
            "upn_${key}_$occ"
        }
    }
    val playedHistoryKeys = remember(playedHistory) {
        playedHistory.mapIndexed { idx, t -> "ph_${QueueLogic.stableTrackKey(t)}_$idx" }
    }
    val currentTrack = state.currentTrack
    val activeOrPlayedKeys = remember(currentTrack, playedHistory, upNextItems) {
        buildSet {
            currentTrack?.let { add(QueueLogic.stableTrackKey(it)) }
            playedHistory.forEach { add(QueueLogic.stableTrackKey(it)) }
            upNextItems.forEach { add(QueueLogic.stableTrackKey(it)) }
        }
    }
    val visibleAutomix = remember(state.automixTracks, activeOrPlayedKeys) {
        state.automixTracks.mapIndexedNotNull { origIdx, t ->
            if (QueueLogic.stableTrackKey(t) in activeOrPlayedKeys) null else (origIdx to t)
        }
    }

    var dragIndex by remember { mutableIntStateOf(-1) }
    var dropIndex by remember { mutableIntStateOf(-1) }
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var dragBaseOffset by remember { mutableIntStateOf(-1) }
    var settling by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val dragOffsetAnim = remember { Animatable(0f) }
    var itemHeightPx by remember { mutableFloatStateOf(with(density) { 64.dp.toPx() }) }
    val rowGapPx = with(density) { 8.dp.toPx() }
    val stepPx = (itemHeightPx + rowGapPx).coerceAtLeast(48f)

    // Viewport bounds for edge auto-scroll during drag.
    var listTopRootY by remember { mutableFloatStateOf(0f) }
    var listBottomRootY by remember { mutableFloatStateOf(0f) }
    var pointerRootY by remember { mutableFloatStateOf(-1f) }

    fun cancelDrag() {
        if (settling) return
        dragIndex = -1
        dropIndex = -1
        draggedKey = null
        dragBaseOffset = -1
        dragOffsetPx = 0f
        pointerRootY = -1f
    }

    LaunchedEffect(playedHistory.size) {
        if (!didInitialAnchor) {
            didInitialAnchor = true
            return@LaunchedEffect
        }
        if (dragIndex < 0 && !settling) {
            listState.scrollToItem(anchorItemIndex)
        }
    }

    LaunchedEffect(upNextItems.size) {
        if (dragIndex >= upNextItems.size && !settling) {
            cancelDrag()
        }
    }

    LaunchedEffect(baseQueueOffset) {
        if (dragIndex >= 0 && !settling && baseQueueOffset != dragBaseOffset) {
            cancelDrag()
        }
    }

    // Smooth top/bottom edge auto-scroll while dragging near viewport edges (matches QueueView.qml).
    LaunchedEffect(dragIndex, settling) {
        if (dragIndex < 0 || settling) return@LaunchedEffect
        val edgePx = with(density) { 74.dp.toPx() }
        val maxScrollPerFrame = with(density) { 10.dp.toPx() }
        while (isActive && dragIndex >= 0 && !settling) {
            withFrameNanos { }
            val py = pointerRootY
            if (py >= 0f && listBottomRootY > listTopRootY + edgePx * 2f) {
                val delta = when {
                    py < listTopRootY + edgePx -> {
                        val t = ((listTopRootY + edgePx - py) / edgePx).coerceIn(0f, 1f)
                        -maxScrollPerFrame * t
                    }
                    py > listBottomRootY - edgePx -> {
                        val t = ((py - (listBottomRootY - edgePx)) / edgePx).coerceIn(0f, 1f)
                        maxScrollPerFrame * t
                    }
                    else -> 0f
                }
                if (kotlin.math.abs(delta) > 0.4f) {
                    val consumed = listState.scrollBy(delta)
                    if (kotlin.math.abs(consumed) > 0.2f && dragIndex >= 0 && !settling) {
                        val nextY = dragOffsetPx + consumed
                        dragOffsetPx = nextY
                        val count = upNextCountState
                        if (count > 0) {
                            dropIndex = (dragIndex + (nextY / stepPx).roundToInt()).coerceIn(0, count - 1)
                        }
                    }
                }
            }
        }
    }

    fun startDrag(idx: Int, key: String, initialYInRoot: Float) {
        if (dragIndex >= 0 || settling || idx !in 0 until upNextCountState) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        dragIndex = idx
        dropIndex = idx
        draggedKey = key
        dragBaseOffset = baseQueueOffsetState
        dragOffsetPx = 0f
        pointerRootY = initialYInRoot
    }

    fun stepDrag(dy: Float, newYInRoot: Float) {
        if (dragIndex < 0 || settling) return
        pointerRootY = newYInRoot
        val nextOffset = dragOffsetPx + dy
        dragOffsetPx = nextOffset
        val count = upNextCountState
        if (count > 0) {
            dropIndex = (dragIndex + (nextOffset / stepPx).roundToInt()).coerceIn(0, count - 1)
        }
    }

    fun finishDrag() {
        val fromLocal = dragIndex
        val toLocal = dropIndex
        val capturedBaseOffset = dragBaseOffset
        if (fromLocal < 0 || settling) return
        val startOffset = dragOffsetPx
        settling = true
        pointerRootY = -1f
        val targetOffset = (toLocal - fromLocal) * stepPx
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            dragOffsetAnim.snapTo(startOffset)
            dragOffsetAnim.animateTo(targetOffset, tween(durationMillis = 160, easing = QueueSlideEase))
            if (toLocal in 0 until upNextCountState && fromLocal != toLocal) {
                onMoveQueueItem(capturedBaseOffset + fromLocal, capturedBaseOffset + toLocal)
            }
            dragIndex = -1
            dropIndex = -1
            draggedKey = null
            dragBaseOffset = -1
            dragOffsetPx = 0f
            dragOffsetAnim.snapTo(0f)
            settling = false
        }
    }

    val liftedSurfaceColor by animateColorAsState(
        targetValue = lerp(state.palette.deep, Color.White, 0.14f).copy(alpha = 0.96f),
        animationSpec = tween(240),
        label = "liftedSurfaceColor",
    )

    LazyColumn(
        state = listState,
        userScrollEnabled = dragIndex < 0,
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val top = coords.positionInRoot().y
                listTopRootY = top
                listBottomRootY = top + coords.size.height
            },
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomPad),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Chronological session playedHistory stacked above current / Up Next (scroll UP to reveal).
        if (playedHistory.isNotEmpty()) {
            item(key = "queue_played_history_header", contentType = "header") {
                Text(
                    text = "Played (${playedHistory.size})",
                    color = Color.White.copy(alpha = 0.56f),
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                )
            }
            itemsIndexed(
                items = playedHistory,
                key = { idx, _ -> playedHistoryKeys[idx] },
                contentType = { _, _ -> "played_row" },
            ) { idx, item ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = 0.58f },
                ) {
                    TrackRow(
                        track = item,
                        isCurrent = false,
                        onMore = { onMoreTrack(item) },
                        onClick = {
                            if (dragIndex < 0) {
                                onPlayPlayedHistoryIndex(idx)
                            }
                        },
                    )
                }
            }
        }

        // Control pill row (Shuffle, Repeat, Automix ∞, Clear)
        item(key = "queue_controls", contentType = "controls") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionPill("Shuffle", primary = state.shuffleEnabled, iconRes = R.drawable.ic_shuffle, onClick = onToggleShuffle)
                ActionPill(
                    when (state.repeatMode) {
                        RepeatModeState.OFF -> "Repeat"
                        RepeatModeState.ALL -> "Repeat All"
                        RepeatModeState.ONE -> "Repeat 1"
                    },
                    primary = state.repeatMode != RepeatModeState.OFF,
                    iconRes = if (state.repeatMode == RepeatModeState.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                    onClick = onCycleRepeat,
                )
                ActionPill("Automix", primary = state.settings.upNextAutoplay, iconRes = R.drawable.ic_automix_infinity, onClick = onToggleAutomix)
                if (upNextItems.isNotEmpty()) {
                    ActionPill("Clear", iconRes = R.drawable.ic_trash, onClick = onClearQueue)
                }
            }
        }

        // Pinned NOW PLAYING glass card (top-level Queue tab)
        if (showNowPlayingCard && currentTrack != null) {
            item(key = "queue_now_playing_card", contentType = "now_playing") {
                Column(
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "NOW PLAYING",
                        color = Color.White.copy(alpha = 0.65f),
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.9.sp,
                    )
                    LiquidGlassSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenNowPlaying),
                        cornerRadius = 18.dp,
                        tintAlpha = 0.46f,
                        tintColor = state.palette.deep,
                        borderAlpha = 0.24f,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(50.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                ArtworkBox(bitmap = state.artwork, size = 50.dp, corner = 10.dp)
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.Black.copy(alpha = 0.34f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    WaveformBars(isPlaying = state.isPlaying)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = currentTrack.title,
                                    color = Color.White,
                                    fontFamily = InterFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val badge = if (currentTrack.isOnline) "YT Music" else FormatBadge.codecLabel(currentTrack.mimeType, currentTrack.filePath)
                                val subtitle = listOf(currentTrack.artist, badge)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • ")
                                Text(
                                    text = subtitle,
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontFamily = InterFontFamily,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { onMoreTrack(currentTrack) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_more),
                                    contentDescription = "Options",
                                    tint = Color.White.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Empty state when nothing is playing or queued
        if (currentTrack == null && upNextItems.isEmpty() && state.automixTracks.isEmpty() && state.history.isEmpty()) {
            item(key = "queue_empty_card", contentType = "empty_card") {
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    cornerRadius = 20.dp,
                    tintAlpha = 0.50f,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Queue is empty",
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Play a song, album, or playlist to build your queue.",
                            color = Color.White.copy(alpha = 0.68f),
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        // Continue Playing / Up Next
        item(key = "queue_up_next_header", contentType = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (upNextItems.isNotEmpty()) "Continue Playing (${upNextItems.size})" else "Up Next (0)",
                    color = Color.White.copy(alpha = 0.80f),
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (upNextItems.size > 1) {
                    Text(
                        text = "Drag to reorder",
                        color = Color.White.copy(alpha = 0.50f),
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp,
                    )
                }
            }
        }

        if (upNextItems.isEmpty()) {
            item(key = "queue_up_next_empty", contentType = "empty_text") {
                Text(
                    text = "No songs queued. Use ••• → Play Next or Add Queue to stack tracks ahead of Automix.",
                    color = Color.White.copy(alpha = 0.56f),
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                )
            }
        } else {
            itemsIndexed(
                items = upNextItems,
                key = { idx, _ -> upNextKeys[idx] },
                contentType = { _, _ -> "up_next_row" },
            ) { offset, item ->
                val occKey = upNextKeys[offset]
                val latestOffset by rememberUpdatedState(offset)
                val isDragged = dragIndex == offset
                val dragActive = dragIndex >= 0
                val shiftSteps = if (dragActive && !isDragged) {
                    when {
                        dragIndex < dropIndex && offset in (dragIndex + 1)..dropIndex -> -1
                        dragIndex > dropIndex && offset in dropIndex until dragIndex -> 1
                        else -> 0
                    }
                } else {
                    0
                }
                val shiftPx by animateFloatAsState(
                    targetValue = shiftSteps * stepPx,
                    animationSpec = if (dragActive) tween(durationMillis = 220, easing = QueueSlideEase) else snap(),
                    label = "queueShift",
                )
                val liftedScale by animateFloatAsState(
                    targetValue = if (isDragged) 1.03f else 1f,
                    animationSpec = tween(durationMillis = 160, easing = QueueSlideEase),
                    label = "queueScale",
                )
                val rowAlpha by animateFloatAsState(
                    targetValue = if (dragActive && !isDragged) 0.90f else 1f,
                    animationSpec = tween(durationMillis = 160),
                    label = "queueAlpha",
                )

                var rowRootTop by remember { mutableFloatStateOf(0f) }
                var handleRootTop by remember { mutableFloatStateOf(0f) }

                DisposableEffect(occKey) {
                    onDispose {
                        if (!settling && draggedKey == occKey) {
                            cancelDrag()
                        }
                    }
                }

                // Outer non-translated container holds pointerInput + onGloballyPositioned so
                // translationY on the lifted visual card does not perturb pointer coordinates.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragged) 20f else 0f)
                        .onSizeChanged { size ->
                            if (size.height > 0) itemHeightPx = size.height.toFloat()
                        }
                        .onGloballyPositioned { coords ->
                            rowRootTop = coords.positionInRoot().y
                        }
                        .pointerInput(occKey) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { startOffset ->
                                    startDrag(latestOffset, occKey, rowRootTop + startOffset.y)
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    stepDrag(dragAmount.y, rowRootTop + change.position.y)
                                },
                                onDragEnd = { finishDrag() },
                                onDragCancel = { cancelDrag() },
                            )
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationY = if (isDragged) {
                                    if (settling) dragOffsetAnim.value else dragOffsetPx
                                } else {
                                    shiftPx
                                }
                                scaleX = liftedScale
                                scaleY = liftedScale
                                alpha = rowAlpha
                            }
                            .then(
                                if (isDragged) {
                                    Modifier
                                        .shadow(16.dp, RoundedCornerShape(14.dp))
                                        .clip(RoundedCornerShape(14.dp))
                                        .drawBehind { drawRect(color = liftedSurfaceColor) }
                                        .border(1.dp, Color.White.copy(alpha = 0.36f), RoundedCornerShape(14.dp))
                                } else {
                                    Modifier
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(width = 30.dp, height = 46.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_drag),
                                contentDescription = "Reorder",
                                tint = Color.White.copy(alpha = if (isDragged) 0.96f else 0.48f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            TrackRow(
                                track = item,
                                isCurrent = false,
                                onMore = { onMoreTrack(item) },
                                onClick = {
                                    if (dragIndex < 0) {
                                        onPlayQueueIndex(baseQueueOffset + offset)
                                    }
                                },
                            )
                        }
                        IconButton(
                            onClick = {
                                if (dragIndex < 0) {
                                    onRemoveQueueIndex(baseQueueOffset + offset)
                                }
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = "Remove",
                                tint = Color.White.copy(alpha = 0.56f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }

                    // Instant-grab handle touch target anchored in non-translated layout space.
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(width = 32.dp, height = 54.dp)
                            .onGloballyPositioned { coords ->
                                handleRootTop = coords.positionInRoot().y
                            }
                            .pointerInput(occKey) {
                                detectVerticalDragGestures(
                                    onDragStart = { startOffset ->
                                        startDrag(latestOffset, occKey, handleRootTop + startOffset.y)
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        stepDrag(dragAmount, handleRootTop + change.position.y)
                                    },
                                    onDragEnd = { finishDrag() },
                                    onDragCancel = { cancelDrag() },
                                )
                            },
                    )
                }
            }
        }

        // Infinite Automix (∞)
        item(key = "queue_automix_header", contentType = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_automix_infinity),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (state.settings.upNextAutoplay) "Automix • Playing similar music endlessly" else "Automix • Paused",
                    color = Color.White,
                    fontFamily = InterFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (state.automixLoading && visibleAutomix.isEmpty()) {
            item(key = "queue_automix_loading", contentType = "loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
        } else {
            itemsIndexed(
                items = visibleAutomix,
                key = { _, (origIdx, t) -> "am_${QueueLogic.stableTrackKey(t)}_$origIdx" },
                contentType = { _, _ -> "automix_row" },
            ) { _, (origIdx, item) ->
                TrackRow(
                    track = item,
                    isCurrent = false,
                    onMore = { onMoreTrack(item) },
                    onClick = { onPlayAutomixIndex(origIdx) },
                )
            }
        }

        // Recently played History
        if (state.history.isNotEmpty()) {
            item(key = "queue_history_header", contentType = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "History",
                        color = Color.White.copy(alpha = 0.72f),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Clear",
                        color = Color.White.copy(alpha = 0.62f),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable(onClick = onClearHistory)
                            .padding(6.dp),
                    )
                }
            }
            itemsIndexed(
                items = state.history.take(10),
                key = { i, t -> "qh_${QueueLogic.stableTrackKey(t)}_$i" },
                contentType = { _, _ -> "recent_history_row" },
            ) { idx, item ->
                TrackRow(
                    track = item,
                    isCurrent = false,
                    onMore = { onMoreTrack(item) },
                    onClick = { onPlayHistory(state.history, idx) },
                )
            }
        }
    }
}
