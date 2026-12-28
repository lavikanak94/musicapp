package com.mochy.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.data.Track
import com.mochy.android.ui.components.OutCubicEasing
import com.mochy.android.ui.components.QueueContentPanel
import com.mochy.android.ui.components.WordSweepLyricsPanel
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

internal val HeroEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
private val ControlsFadeInEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1.0f)
private val ControlsFadeOutEase = CubicBezierEasing(0.42f, 0.0f, 0.58f, 1.0f)
internal val NowPlayingPagePadX = 24.dp

@Composable
internal fun NowPlayingScreen(
    track: Track,
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    activePage: String,
    heroProgress: Float,
    heroFlyActive: Boolean,
    isLiked: Boolean,
    onArtPositioned: (Rect) -> Unit,
    onPageChange: (String) -> Unit,
    onClose: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutomix: () -> Unit,
    onClearQueue: () -> Unit,
    onClearHistory: () -> Unit,
    onPlayHistory: (List<Track>, Int) -> Unit,
    onToggleLike: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenQualityDialog: () -> Unit,
    onRefetchLyrics: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onPlayAutomixIndex: (Int) -> Unit,
    onMoreTrack: (Track) -> Unit,
) {
    val morphedCompact = activePage == "lyrics" || activePage == "queue"
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.94f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.78f),
        label = "artScale",
    )
    // Artwork overlaps homeReveal (0.72) smoothly so zero dark void appears behind the shrinking cover.
    // Lyrics/Queue fade out cleanly above 0.68 so translucent header/lyrics never ghost over Search/Home.
    val stageFade = if (morphedCompact) {
        ((heroProgress - 0.68f) / 0.32f).coerceIn(0f, 1f)
    } else {
        ((heroProgress - 0.50f) / 0.50f).coerceIn(0f, 1f)
    }
    val sheetSlideYPx = if (morphedCompact) {
        with(LocalDensity.current) { ((1f - heroProgress) * 16.dp.toPx()).roundToInt() }
    } else {
        0
    }

    var controlsVisible by remember(activePage, state.settings.autoHideLyricsControls) { mutableStateOf(true) }
    var controlsPokeCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(activePage, state.isPlaying, controlsVisible, controlsPokeCount, state.settings.autoHideLyricsControls) {
        if (activePage == "lyrics" && state.isPlaying && controlsVisible && state.settings.autoHideLyricsControls) {
            delay(3_200L)
            controlsVisible = false
        }
    }

    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val animatedDragY by animateFloatAsState(dragOffsetY, spring(stiffness = Spring.StiffnessMedium), label = "dragY")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, (animatedDragY.roundToInt().coerceAtLeast(0)) + sheetSlideYPx) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragOffsetY > 170f) onClose()
                        dragOffsetY = 0f
                    },
                    onDragCancel = { dragOffsetY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        if (dragAmount > 0f || dragOffsetY > 0f) dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                    },
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = stageFade }
                .statusBarsPadding(),
        ) {
            AnimatedVisibility(
                visible = morphedCompact,
                enter = if (heroProgress >= 0.96f) {
                    fadeIn(tween(260, easing = HeroEase)) + expandVertically(tween(320, easing = HeroEase))
                } else {
                    fadeIn(tween(180))
                },
                exit = if (heroProgress >= 0.96f) {
                    fadeOut(tween(140)) + shrinkVertically(tween(220, delayMillis = 120, easing = HeroEase))
                } else {
                    fadeOut(tween(140))
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = NowPlayingPagePadX, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clickable { onPageChange("artwork") }
                            .shadow(10.dp, RoundedCornerShape(11.dp), clip = false),
                    ) {
                        ArtworkBox(bitmap = state.artwork, size = 58.dp, corner = 11.dp)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onPageChange("artwork") },
                    ) {
                        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, color = Color.White.copy(alpha = 0.74f), fontFamily = InterFontFamily, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onToggleLike),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart),
                            contentDescription = "Like",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onOpenMenu),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_more),
                            contentDescription = "Options",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
            ) {
                AnimatedContent(
                    targetState = activePage,
                    transitionSpec = {
                        (fadeIn(tween(240, easing = HeroEase)) +
                            scaleIn(initialScale = 0.975f, animationSpec = tween(240, easing = HeroEase)))
                            .togetherWith(fadeOut(tween(180)))
                    },
                    label = "nowPlayingPageTransition",
                ) { page ->
                    when (page) {
                        "lyrics" -> {
                            val showLyricsControls = controlsVisible || !state.settings.autoHideLyricsControls
                            val density = LocalDensity.current
                            var controlsPanelHeightPx by remember { mutableIntStateOf(0) }
                            val fallbackBlockPx = with(density) { 235.dp.roundToPx() }
                            val featherTopPx = with(density) { 30.dp.roundToPx() }
                            val blockedBottomPx = if (controlsPanelHeightPx > 0) {
                                (controlsPanelHeightPx - featherTopPx).coerceAtLeast(fallbackBlockPx / 2)
                            } else {
                                fallbackBlockPx
                            }
                            val guardZoneHeightPx = maxOf(controlsPanelHeightPx, fallbackBlockPx)
                            Box(modifier = Modifier.fillMaxSize()) {
                                // Full-height lyrics aligned strictly to NowPlayingPagePadX; soft alpha masks above controls or gesture bar.
                                WordSweepLyricsPanel(
                                    lyrics = state.lyrics,
                                    loading = state.lyricsLoading,
                                    message = state.lyricsMessage,
                                    positionMsFlow = positionMsFlow,
                                    offsetMs = state.lyricOffsetMs,
                                    isPlaying = state.isPlaying,
                                    highQuality = state.settings.glassQuality != "Reduced",
                                    controlsVisible = showLyricsControls,
                                    onTapSurface = {
                                        controlsVisible = !controlsVisible
                                        if (controlsVisible) controlsPokeCount++
                                    },
                                    onRevealControls = {
                                        controlsVisible = true
                                        controlsPokeCount++
                                    },
                                    onSeek = { pos ->
                                        onSeek(pos)
                                        controlsPokeCount++
                                    },
                                    onRefetch = onRefetchLyrics,
                                    modifier = Modifier.fillMaxSize(),
                                    pagePadX = NowPlayingPagePadX,
                                    blockedBottomPx = blockedBottomPx,
                                    controlsGuardHeightPx = guardZoneHeightPx,
                                )

                                // Bottom-anchored slow auto-fading controls + seamless gradient scrim (420ms eased reveal, 820ms hide).
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = showLyricsControls,
                                    enter = fadeIn(tween(420, easing = ControlsFadeInEase)),
                                    exit = fadeOut(tween(820, easing = ControlsFadeOutEase)),
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onSizeChanged { if (it.height > 0) controlsPanelHeightPx = it.height }
                                            .background(
                                                Brush.verticalGradient(
                                                    0.0f to Color.Transparent,
                                                    0.28f to Color(0x3606070B),
                                                    0.64f to Color(0x8406070B),
                                                    1.0f to Color(0xB806070B),
                                                ),
                                            )
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                            ) {
                                                controlsVisible = true
                                                controlsPokeCount++
                                            }
                                            .navigationBarsPadding()
                                            .padding(horizontal = NowPlayingPagePadX)
                                            .padding(top = 56.dp, bottom = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        NowPlayingTransportBlock(
                                            track = track,
                                            state = state,
                                            positionMsFlow = positionMsFlow,
                                            activePage = page,
                                            onSeek = onSeek,
                                            onOpenQualityDialog = onOpenQualityDialog,
                                            onToggleShuffle = onToggleShuffle,
                                            onPrevious = onPrevious,
                                            onPlayPause = onPlayPause,
                                            onNext = onNext,
                                            onCycleRepeat = onCycleRepeat,
                                            onPageChange = onPageChange,
                                        )
                                    }
                                }
                            }
                        }
                        "queue" -> {
                            QueueContentPanel(
                                state = state,
                                bottomPad = 12.dp,
                                showNowPlayingCard = false,
                                onOpenNowPlaying = { onPageChange("artwork") },
                                onToggleShuffle = onToggleShuffle,
                                onCycleRepeat = onCycleRepeat,
                                onToggleAutomix = onToggleAutomix,
                                onClearQueue = onClearQueue,
                                onClearHistory = onClearHistory,
                                onPlayQueueIndex = onPlayQueueIndex,
                                onRemoveQueueIndex = onRemoveQueueIndex,
                                onMoveQueueItem = onMoveQueueItem,
                                onPlayAutomixIndex = onPlayAutomixIndex,
                                onPlayHistory = onPlayHistory,
                                onMoreTrack = onMoreTrack,
                            )
                        }
                        else -> {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = NowPlayingPagePadX),
                                contentAlignment = Alignment.Center,
                            ) {
                                val cardSize = minOf(maxWidth, (maxHeight - 20.dp).coerceAtLeast(160.dp))
                                Box(
                                    modifier = Modifier
                                        .size(cardSize)
                                        .onGloballyPositioned { if (activePage == "artwork" && !heroFlyActive) onArtPositioned(it.boundsInRoot()) }
                                        .alpha(if (heroFlyActive && activePage == "artwork") 0f else 1f)
                                        .scale(artScale)
                                        .shadow(22.dp, RoundedCornerShape(14.dp), clip = false)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0x44181C2C)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (state.artwork != null) {
                                        Image(
                                            bitmap = state.artwork.asImageBitmap(),
                                            contentDescription = track.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(painterResource(R.drawable.ic_mochy_mark), contentDescription = null, tint = Color.White.copy(alpha = 0.25f), modifier = Modifier.size(86.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (activePage != "lyrics") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = NowPlayingPagePadX)
                        .padding(bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (activePage == "artwork") {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = listOf(track.artist, track.album.takeIf { it.isNotEmpty() && it != "Unknown Album" }.orEmpty())
                                    .filter { it.isNotEmpty() }
                                    .joinToString(" • ")
                                Text(sub, color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable(onClick = onToggleLike),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(painterResource(if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart), contentDescription = "Like", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable(onClick = onOpenMenu),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(painterResource(R.drawable.ic_more), contentDescription = "Options", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }

                    NowPlayingTransportBlock(
                        track = track,
                        state = state,
                        positionMsFlow = positionMsFlow,
                        activePage = activePage,
                        onSeek = onSeek,
                        onOpenQualityDialog = onOpenQualityDialog,
                        onToggleShuffle = onToggleShuffle,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onCycleRepeat = onCycleRepeat,
                        onPageChange = onPageChange,
                    )
                }
            }
        }
    }
}
