package com.mochy.android.ui

import android.view.TextureView
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.viewinterop.AndroidView
import com.mochy.android.playback.VideoPlaybackBridge
import com.mochy.android.playback.VideoPlaybackState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInFull
import com.mochy.android.playback.VideoSurfaceOwnership
import com.mochy.android.ui.components.VideoQualityPill
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.lyrics.hasUsableLyrics
import com.mochy.android.ui.components.QueueContentPanel
import com.mochy.android.ui.components.WordSweepLyricsPanel
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

internal val HeroEase = CubicBezierEasing(0.28f, 0.90f, 0.36f, 1.0f)
private val OutCubicEase = Easing { t -> val inv = 1f - t; 1f - inv * inv * inv }
private val ControlsFadeInEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1.0f)
private val ControlsFadeOutEase = CubicBezierEasing(0.42f, 0.0f, 0.58f, 1.0f)
internal val NowPlayingPagePadX = 24.dp
internal const val FADED_CONTROLS_MIN_INTERACTIVE_ALPHA = 0.5f

internal fun shouldBlockFadedControlsInput(
    controlsVisible: Boolean,
    controlsAlpha: Float,
): Boolean = !controlsVisible || controlsAlpha < FADED_CONTROLS_MIN_INTERACTIVE_ALPHA

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun NowPlayingScreen(
    track: Track,
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    activePage: String,
    lyricsArmed: Boolean = activePage == "lyrics",
    heroProgress: Float,
    heroFlyActive: Boolean,
    isLiked: Boolean,
    initialControlsHeightPx: Int = 0,
    onControlsHeightChanged: (Int) -> Unit = {},
    onArtPositioned: (Rect) -> Unit,
    onCompactArtPositioned: (Rect) -> Unit,
    onPageChange: (String) -> Unit,
    onLyricsTap: () -> Unit = { onPageChange(if (activePage == "lyrics") "artwork" else "lyrics") },
    onQueueTap: () -> Unit = { onPageChange(if (activePage == "queue") "artwork" else "queue") },
    onClose: () -> Unit,
    onCloseFromDrag: (Float) -> Unit,
    onDragOffsetChanged: (Float) -> Unit = {},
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
    onPlayPlayedHistoryIndex: (Int) -> Unit = {},
    onArtistClick: (() -> Unit)? = null,
    onArtistNameClick: ((String) -> Unit)? = null,
    onAlbumClick: (() -> Unit)? = null,
    videoState: VideoPlaybackState = VideoPlaybackState(),
    isVideoQualitySheetOpen: Boolean = false,
    onOpenFullscreenVideo: () -> Unit = {},
    onOpenVideoQualitySheet: () -> Unit = {},
    errorText: String = "",
    onDismissError: () -> Unit = {},
) {
    val isMorphed = activePage == "lyrics" || activePage == "queue"
    var lastMorphedPage by remember { mutableStateOf("lyrics") }
    if (isMorphed && lastMorphedPage != activePage) {
        lastMorphedPage = activePage
    }
    val displayedMorphedPage = if (isMorphed) activePage else lastMorphedPage

    // Desktop NowPlayingView.qml:59-62: 420 ms OutCubic cross-morph between full artwork and compact header stages.
    val morphProgress by animateFloatAsState(
        targetValue = if (isMorphed) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = OutCubicEase),
        label = "npMorph",
    )
    // Desktop NowPlayingView.qml:37-47, 588-591: narrow play/pause cover scale (1.0 <-> 0.95 over 300 ms OutCubic).
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.95f,
        animationSpec = tween(durationMillis = 300, easing = OutCubicEase),
        label = "artScale",
    )

    // Widened fade overlap ((p - 0.42) / 0.58) prevents abrupt 1-frame chrome cutoff on close while keeping zero ghosting.
    val stageFade = ((heroProgress - 0.42f) / 0.58f).coerceIn(0f, 1f)
    val density = LocalDensity.current
    val artStageSlidePx = with(density) { ((1f - stageFade) * 18.dp.toPx()) }
    val morphedStageSlidePx = with(density) { ((1f - stageFade) * 16.dp.toPx()) }
    val hasLyricsBadge = hasUsableLyrics(state.lyrics)
    val isLyricsMorphedContext = lastMorphedPage == "lyrics" && activePage == "lyrics" && hasLyricsBadge

    var controlsVisible by remember(activePage, state.settings.autoHideLyricsControls) { mutableStateOf(true) }
    var controlsPokeCount by remember { mutableIntStateOf(0) }
    val pokeControls = {
        controlsVisible = true
        controlsPokeCount++
    }
    // Match Desktop NowPlayingView.qml:106-108, 175-183: leaving Lyrics, pausing, or disabling auto-hide reveals controls immediately.
    LaunchedEffect(activePage, state.isPlaying, state.settings.autoHideLyricsControls) {
        if (activePage != "lyrics" || !state.isPlaying || !state.settings.autoHideLyricsControls) {
            controlsVisible = true
        }
    }
    LaunchedEffect(activePage, state.isPlaying, controlsVisible, controlsPokeCount, state.settings.autoHideLyricsControls) {
        if (activePage == "lyrics" && state.isPlaying && controlsVisible && state.settings.autoHideLyricsControls) {
            delay(3_200L)
            controlsVisible = false
        }
    }

    val showLyricsControls = controlsVisible || !state.settings.autoHideLyricsControls
    val showBottomControls = activePage != "lyrics" || showLyricsControls
    // Preserve Step 3/4 420ms eased reveal and 820ms hide on Lyrics; always 1f on Artwork & Queue.
    val controlsAlpha by animateFloatAsState(
        targetValue = if (showBottomControls) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (showBottomControls) 420 else 820,
            easing = if (showBottomControls) ControlsFadeInEase else ControlsFadeOutEase,
        ),
        label = "npControlsAlpha",
    )
    val showBottomControlsState = rememberUpdatedState(showBottomControls)
    val controlsAlphaState = rememberUpdatedState(controlsAlpha)
    val pokeControlsState = rememberUpdatedState(pokeControls)

    var controlsPanelHeightPx by remember { mutableIntStateOf(initialControlsHeightPx) }
    val fallbackBlockPx = with(density) { 235.dp.roundToPx() }
    val featherTopPx = with(density) { 30.dp.roundToPx() }
    val scrimLeadPx = with(density) { 56.dp.roundToPx() }
    val effectiveControlsPx = if (controlsPanelHeightPx > 0) controlsPanelHeightPx else fallbackBlockPx
    val controlsReserveDp = with(density) { (effectiveControlsPx - scrimLeadPx).coerceAtLeast(0).toDp() }
    val blockedBottomPx = if (controlsPanelHeightPx > 0) {
        (controlsPanelHeightPx - featherTopPx).coerceAtLeast(fallbackBlockPx / 2)
    } else {
        fallbackBlockPx
    }
    val guardZoneHeightPx = maxOf(controlsPanelHeightPx, fallbackBlockPx)
    val bottomScrimTarget = if (activePage == "lyrics") 1f else 0f
    val bottomScrimAlpha by animateFloatAsState(
        targetValue = bottomScrimTarget,
        animationSpec = tween(durationMillis = 280, easing = OutCubicEase),
        label = "bottomScrimAlpha",
    )

    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var isDismissing by remember { mutableStateOf(false) }
    val isHeroClosed = heroProgress <= 0.01f
    LaunchedEffect(isHeroClosed) {
        if (isHeroClosed) {
            dragOffsetY = 0f
            isDismissing = false
        }
    }
    val animatedDragY by animateFloatAsState(dragOffsetY, spring(stiffness = Spring.StiffnessMedium), label = "dragY")
    val visualDragOffsetY = if (dragOffsetY > 0f) dragOffsetY else animatedDragY
    LaunchedEffect(visualDragOffsetY) {
        onDragOffsetChanged(visualDragOffsetY)
    }
    val canCaptureRestingRects = !isDismissing && dragOffsetY <= 0.5f && animatedDragY <= 0.5f && heroProgress >= 0.9999f && !heroFlyActive
    var stageOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var localNpArtRect by remember { mutableStateOf<Rect?>(null) }
    var localCompactArtRect by remember { mutableStateOf<Rect?>(null) }
    // Layout-derived exact fallback so the very first Artwork -> Lyrics/Queue toggle never teleports.
    val compactFallbackLocal = with(density) {
        val x = NowPlayingPagePadX.toPx()
        val y = 10.dp.toPx()
        val s = 58.dp.toPx()
        Rect(x, y, x + s, y + s)
    }
    val effectiveCompactLocal = localCompactArtRect?.takeIf { !it.isEmpty } ?: compactFallbackLocal
    val isTrackVideoSlot = VideoSurfaceOwnership.shouldUseVideoSlot(
        preferVideo = track.preferVideo,
        userSelectedAudioOnly = false,
    ) && videoState.isVideoActive && videoState.activeTrackId == track.id
    val coverMorphActive = !isTrackVideoSlot &&
        heroProgress >= 0.99f && !heroFlyActive &&
        morphProgress in 0.005f..0.995f &&
        state.artwork != null &&
        localNpArtRect != null && !localNpArtRect!!.isEmpty
    // Phased text fades so the flying cover clears header/lyrics before text turns legible (zero slicing/double title).
    val artTitleAlpha = (1f - (morphProgress / 0.28f)).coerceIn(0f, 1f)
    val morphedContentAlpha = ((morphProgress - 0.50f) / 0.50f).coerceIn(0f, 1f)
    val morphedContentSlidePx = with(density) { 8.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, animatedDragY.roundToInt().coerceAtLeast(0)) }
            .graphicsLayer { alpha = stageFade }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (isDismissing) return@detectVerticalDragGestures
                        if (dragOffsetY > 170f) {
                            // Snapshot exact rendered vertical offset so heroArtworkOverlay starts where finger released.
                            val stageSlideAtRelease = if (isMorphed) morphedStageSlidePx else artStageSlidePx
                            val visualReleaseOffsetY = animatedDragY.coerceAtLeast(0f) + stageSlideAtRelease
                            dragOffsetY = animatedDragY.coerceAtLeast(0f)
                            isDismissing = true
                            onCloseFromDrag(visualReleaseOffsetY)
                        } else {
                            dragOffsetY = 0f
                        }
                    },
                    onDragCancel = {
                        if (!isDismissing) dragOffsetY = 0f
                    },
                    onVerticalDrag = { _, dragAmount ->
                        if (!isDismissing && (dragAmount > 0f || dragOffsetY > 0f)) {
                            dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                        }
                    },
                )
            },
    ) {
        // Single overlaid stage hosting both Artwork (featheredCoverWrap parity) and Morphed header+Lyrics/Queue (rightStage parity).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .onGloballyPositioned {
                    if (canCaptureRestingRects) stageOriginInRoot = it.positionInRoot()
                }
                .clipToBounds(),
        ) {
            // (a) Artwork stage: cover handed off exclusively to coverMorphActive during Artwork <-> Lyrics/Queue.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        if (morphProgress < 0.995f) drawContent()
                    }
                    .graphicsLayer {
                        translationY = artStageSlidePx
                    }
                    .padding(bottom = controlsReserveDp),
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = NowPlayingPagePadX),
                    contentAlignment = Alignment.Center,
                ) {
                    // Keep the inline slot in video mode even while fullscreen is open or loading
                    // so neither the 2nd video open nor closing fullscreen ever flashes a square cover.
                    val isVideoTrack = isTrackVideoSlot
                    val attachInlineSurface = isVideoTrack && !videoState.isFullscreen && !isMorphed
                    val inlineAspect = videoState.aspectRatio.coerceIn(16f / 9f, 2.1f)
                    val cardSize = minOf(maxWidth, (maxHeight - 20.dp).coerceAtLeast(160.dp))
                    // Outer unscaled wrapper captures the true resting target rect only when un-dragged and settled.
                    Box(
                        modifier = if (isVideoTrack) {
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(inlineAspect)
                        } else {
                            Modifier.size(cardSize)
                        }.onGloballyPositioned {
                            if (canCaptureRestingRects && !isMorphed) {
                                val rootRect = it.boundsInRoot()
                                if (!rootRect.isEmpty) {
                                    onArtPositioned(rootRect)
                                    localNpArtRect = rootRect.translate(-stageOriginInRoot.x, -stageOriginInRoot.y)
                                }
                            }
                        },
                    ) {
                        var inlineAttachedView by remember { mutableStateOf<TextureView?>(null) }
                        var inlineOwnerToken by remember { mutableIntStateOf(0) }
                        var inlineControlsVisible by remember(track.id) { mutableStateOf(true) }
                        var inlineInteractionVersion by remember(track.id) { mutableIntStateOf(0) }
                        val inlineSurfaceReady = attachInlineSurface && videoState.isSurfaceReady(inlineOwnerToken)
                        val inlineCoverAlpha by animateFloatAsState(
                            targetValue = if (inlineSurfaceReady) 0f else 1f,
                            animationSpec = tween(durationMillis = 180),
                            label = "inlineVideoCoverFade",
                        )
                        val inlinePlaying = state.isPlayIntended || state.isPlaying
                        val inlineBuffering = state.isResolvingStream || videoState.isBuffering

                        // Show inline corner controls briefly on start, first frame, or fullscreen return, then auto-hide.
                        LaunchedEffect(isVideoTrack, videoState.isFullscreen, inlineSurfaceReady) {
                            if (isVideoTrack && !videoState.isFullscreen) {
                                inlineControlsVisible = true
                                inlineInteractionVersion++
                            }
                        }
                        LaunchedEffect(videoState.isSwitchingQuality) {
                            if (videoState.isSwitchingQuality) {
                                inlineControlsVisible = true
                                inlineInteractionVersion++
                            }
                        }
                        val inlineCanAutoHide = VideoSurfaceOwnership.shouldAutoHideVideoControls(
                            visible = inlineControlsVisible,
                            isPlaying = inlinePlaying,
                            isBuffering = inlineBuffering,
                            isScrubbing = false,
                            isQualitySheetOpen = isVideoQualitySheetOpen,
                            isSwitchingQuality = videoState.isSwitchingQuality,
                        )
                        LaunchedEffect(
                            isVideoTrack,
                            videoState.isFullscreen,
                            inlineControlsVisible,
                            inlineInteractionVersion,
                            inlinePlaying,
                            inlineBuffering,
                            isVideoQualitySheetOpen,
                            videoState.isSwitchingQuality,
                        ) {
                            if (isVideoTrack && !videoState.isFullscreen && inlineCanAutoHide) {
                                delay(3_000L)
                                inlineControlsVisible = false
                            }
                        }
                        val glowColor = if (isVideoTrack) state.palette.primary.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.55f)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = if (isVideoTrack) 1f else artScale
                                    scaleY = if (isVideoTrack) 1f else artScale
                                    // Hide inline video box immediately in fullscreen (no ghost double-image)
                                    // and crossfade cleanly in place when switching Video <-> Lyrics/Queue.
                                    alpha = when {
                                        isVideoTrack && videoState.isFullscreen -> 0f
                                        isVideoTrack && morphProgress > 0.005f -> (1f - morphProgress * 1.4f).coerceIn(0f, 1f)
                                        (heroFlyActive && activePage == "artwork") || coverMorphActive -> 0f
                                        else -> 1f
                                    }
                                }
                                .shadow(
                                    elevation = 24.dp,
                                    shape = RoundedCornerShape(if (isVideoTrack) 18.dp else 14.dp),
                                    clip = false,
                                    ambientColor = glowColor,
                                    spotColor = glowColor,
                                )
                                .clip(RoundedCornerShape(if (isVideoTrack) 18.dp else 14.dp))
                                .background(if (isVideoTrack) Color.Transparent else Color(0x44181C2C))
                                .then(
                                    if (isVideoTrack) {
                                        Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (false && attachInlineSurface) {
                                AndroidView(
                                    factory = { ctx ->
                                        TextureView(ctx).apply {
                                            isClickable = false
                                            isFocusable = false
                                            isFocusableInTouchMode = false
                                            inlineAttachedView = this
                                            inlineOwnerToken = VideoPlaybackBridge.attachTextureView(this)
                                        }
                                    },
                                    update = { tv ->
                                        tv.isClickable = false
                                        tv.isFocusable = false
                                        tv.isFocusableInTouchMode = false
                                        if (inlineAttachedView !== tv) {
                                            inlineAttachedView = tv
                                            inlineOwnerToken = VideoPlaybackBridge.attachTextureView(tv)
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                DisposableEffect(track.id) {
                                    onDispose {
                                        val tv = inlineAttachedView
                                        val tok = inlineOwnerToken
                                        if (tv != null && tok != 0) {
                                            VideoPlaybackBridge.detachTextureView(tv, tok)
                                        }
                                        inlineAttachedView = null
                                        inlineOwnerToken = 0
                                    }
                                }
                            }
                            // Keep high-res artwork directly underneath until the currently attached
                            // TextureView paints a live frame (fades cleanly over 180ms — zero black flash).
                            val hasLiveVideoDims = isVideoTrack && videoState.videoWidth > 0 && videoState.videoHeight > 0
                            if (!hasLiveVideoDims && (!isVideoTrack || inlineCoverAlpha > 0.01f)) {
                                if (state.artwork != null) {
                                    Image(
                                        bitmap = state.artwork.asImageBitmap(),
                                        contentDescription = track.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer { alpha = if (isVideoTrack) inlineCoverAlpha else 1f },
                                    )
                                } else {
                                    Icon(
                                        painterResource(R.drawable.ic_mochy_mark),
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.25f),
                                        modifier = Modifier.size(86.dp),
                                    )
                                }
                            }
                            if (isVideoTrack && inlineBuffering) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                            // Always-composed tap-to-toggle overlay over the inline video frame (below corner buttons).
                            if (isVideoTrack && !videoState.isFullscreen && !isMorphed) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(track.id) {
                                            detectTapGestures(
                                                onTap = {
                                                    inlineControlsVisible = VideoSurfaceOwnership.nextTapToggleState(inlineControlsVisible)
                                                    inlineInteractionVersion++
                                                },
                                            )
                                        },
                                )
                            }
                            // Auto-hiding inline corner controls (hidden buttons removed from hit-testing so blind
                            // corner taps wake controls instead of opening fullscreen or the quality sheet).
                            androidx.compose.animation.AnimatedVisibility(
                                visible = false,
                                enter = fadeIn(tween(150)),
                                exit = fadeOut(tween(120)),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    // Top-left frosted circular Expand Fullscreen button (38dp visual / 48dp touch).
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(4.dp)
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                enabled = VideoSurfaceOwnership.shouldAcceptHiddenOverlayClick(inlineControlsVisible),
                                                onClick = {
                                                    inlineInteractionVersion++
                                                    onOpenFullscreenVideo()
                                                },
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.56f))
                                                .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.OpenInFull,
                                                contentDescription = "Open fullscreen video",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    // Top-right interactive frosted Quality pill (shows spinner during switch).
                                    VideoQualityPill(
                                        label = VideoSurfaceOwnership.formatPillLabel(
                                            isAuto = videoState.isAutoQuality,
                                            selectedHeight = videoState.selectedQualityHeight,
                                            activeHeight = videoState.videoHeight,
                                            fallbackLabel = videoState.resolutionLabel,
                                            isSwitching = videoState.isSwitchingQuality,
                                            switchingTargetLabel = videoState.switchingTargetLabel,
                                        ),
                                        isSwitching = videoState.isSwitchingQuality,
                                        enabled = VideoSurfaceOwnership.shouldAcceptHiddenOverlayClick(inlineControlsVisible),
                                        onClick = {
                                            inlineInteractionVersion++
                                            onOpenVideoQualitySheet()
                                        },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(10.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Artwork-mode large title row clears early (p <= 0.35) so it never doubles with the compact header title.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = artTitleAlpha }
                        .padding(horizontal = NowPlayingPagePadX)
                        .padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val linkEnabled = !isMorphed && morphProgress < 0.5f
                    Column(modifier = Modifier.weight(1f)) {
                        com.mochy.android.ui.components.SyncedAppleMarquee(
                            title = track.title,
                            artist = "",
                            titleStyle = androidx.compose.ui.text.TextStyle(
                                color = Color.White,
                                fontFamily = InterFontFamily,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-0.5).sp,
                            ),
                            artistStyle = androidx.compose.ui.text.TextStyle(
                                color = Color.White.copy(alpha = 0.78f),
                                fontFamily = InterFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            enabled = !isMorphed && heroProgress > 0.94f,
                        )
                        com.mochy.android.ui.components.ClickableMetadataLine(
                            artist = track.artist,
                            album = track.album,
                            style = androidx.compose.ui.text.TextStyle(
                                color = Color.White.copy(alpha = 0.78f),
                                fontFamily = InterFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            enabled = linkEnabled,
                            onArtistClick = if (onArtistNameClick != null) {
                                onArtistNameClick
                            } else if (onArtistClick != null) {
                                { onArtistClick() }
                            } else null,
                            onAlbumClick = onAlbumClick,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(enabled = !isMorphed && morphProgress < 0.5f, onClick = onToggleLike),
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
                            .clickable(enabled = !isMorphed && morphProgress < 0.5f, onClick = onOpenMenu),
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

            // (b) Morphed stage (rightStage parity): compact header + Lyrics or Queue, mounted only while visible/fading so
            // hit-testing and lyrics clock stay completely disabled on Artwork mode.
            if (isMorphed || morphProgress > 0.005f) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val s = 0.98f + 0.02f * morphedContentAlpha
                            alpha = morphedContentAlpha
                            scaleX = s
                            scaleY = s
                            translationY = morphedStageSlidePx + (1f - morphedContentAlpha) * morphedContentSlidePx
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
                                .onGloballyPositioned {
                                    if (canCaptureRestingRects && isMorphed) {
                                        val rootRect = it.boundsInRoot()
                                        if (!rootRect.isEmpty) {
                                            onCompactArtPositioned(rootRect)
                                            localCompactArtRect = rootRect.translate(-stageOriginInRoot.x, -stageOriginInRoot.y)
                                        }
                                    }
                                }
                                .graphicsLayer {
                                    alpha = if ((heroFlyActive && activePage != "artwork") || coverMorphActive) 0f else 1f
                                }
                                .clickable(enabled = isMorphed) { onPageChange("artwork") }
                                .shadow(10.dp, RoundedCornerShape(11.dp), clip = false),
                        ) {
                            if (track.preferVideo && videoState.isVideoActive) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 78.dp, height = 44.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                            } else {
                                ArtworkBox(bitmap = state.artwork, size = 58.dp, corner = 11.dp)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = isMorphed) { onPageChange("artwork") },
                        ) {
                            Text(
                                track.title,
                                color = Color.White,
                                fontFamily = InterFontFamily,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                track.artist,
                                color = Color.White.copy(alpha = 0.74f),
                                fontFamily = InterFontFamily,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable(enabled = isMorphed, onClick = onToggleLike),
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
                                .clickable(enabled = isMorphed, onClick = onOpenMenu),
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

                    // Dedicated error banner slot strictly above the clipped lyrics/queue viewport (zero lyric bleed-through).
                    MochyErrorToast(
                        errorText = errorText,
                        nowPlayingOpen = false,
                        onDismiss = onDismissError,
                        useStatusBarsPadding = false,
                        opaqueSurface = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clipToBounds(),
                    ) {
                        AnimatedContent(
                            targetState = displayedMorphedPage,
                            transitionSpec = {
                                val toQueue = targetState == "queue"
                                (fadeIn(tween(150, delayMillis = 40, easing = OutCubicEase)) +
                                    slideInVertically(tween(180, delayMillis = 40, easing = OutCubicEase)) { h ->
                                        (if (toQueue) 1 else -1) * (h / 28)
                                    })
                                    .togetherWith(fadeOut(tween(90, easing = OutCubicEase)))
                            },
                            label = "morphedSubPage",
                        ) { subPage ->
                            if (subPage == "queue") {
                                QueueContentPanel(
                                    state = state,
                                    bottomPad = 44.dp,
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
                                    onPlayPlayedHistoryIndex = onPlayPlayedHistoryIndex,
                                    onMoreTrack = onMoreTrack,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(bottom = controlsReserveDp + 8.dp)
                                        .clipToBounds()
                                        .graphicsLayer {
                                            compositingStrategy = CompositingStrategy.Offscreen
                                        }
                                        .drawWithCache {
                                            val topFadePx = 24.dp.toPx().coerceAtMost(size.height * 0.15f)
                                            val topFadeEnd = if (size.height > 0f) {
                                                (topFadePx / size.height).coerceIn(0f, 0.25f)
                                            } else {
                                                0f
                                            }
                                            val botFadePx = 40.dp.toPx().coerceAtMost(size.height * 0.35f)
                                            val botFadeStart = if (size.height > 0f) {
                                                ((size.height - botFadePx) / size.height).coerceIn(topFadeEnd, 1f)
                                            } else {
                                                1f
                                            }
                                            val queueFadeBrush = Brush.verticalGradient(
                                                0.0f to Color.Transparent,
                                                topFadeEnd to Color.White,
                                                botFadeStart to Color.White,
                                                1.0f to Color.Transparent,
                                                startY = 0f,
                                                endY = size.height,
                                            )
                                            onDrawWithContent {
                                                drawContent()
                                                drawRect(
                                                    brush = queueFadeBrush,
                                                    blendMode = BlendMode.DstIn,
                                                )
                                            }
                                        },
                                )
                            } else {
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
                                        pokeControls()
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
                            }
                        }
                    }
                }
            }

            // Option B cover-to-thumbnail morph overlay for Artwork <-> Lyrics and Artwork <-> Queue.
            // Fixed localNpArtRect layout with deferred graphicsLayer transforms (zero per-frame relayouts).
            val morphArt = state.artwork
            val npLocal = localNpArtRect
            if (coverMorphActive && npLocal != null) {
                val baseW = npLocal.width.coerceAtLeast(1f)
                val baseH = npLocal.height.coerceAtLeast(1f)
                val largeCornerPx = with(density) { 14.dp.toPx() }
                val smallCornerPx = with(density) { 11.dp.toPx() }
                Image(
                    bitmap = morphArt.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(with(density) { baseW.toDp() }, with(density) { baseH.toDp() })
                        .graphicsLayer {
                            val t = morphProgress.coerceIn(0f, 1f)
                            val cx = npLocal.center.x
                            val cy = npLocal.center.y
                            val startW = (baseW * artScale).coerceAtLeast(1f)
                            val startH = (baseH * artScale).coerceAtLeast(1f)
                            val startLeft = cx - startW * 0.5f
                            val startTop = cy - startH * 0.5f
                            val curW = (startW + (effectiveCompactLocal.width - startW) * t).coerceAtLeast(1f)
                            val curH = (startH + (effectiveCompactLocal.height - startH) * t).coerceAtLeast(1f)
                            val sX = (curW / baseW).coerceAtLeast(0.01f)
                            val sY = (curH / baseH).coerceAtLeast(0.01f)
                            val invScale = 1f / minOf(sX, sY).coerceAtLeast(0.01f)
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = startLeft + (effectiveCompactLocal.left - startLeft) * t
                            translationY = startTop + (effectiveCompactLocal.top - startTop) * t
                            scaleX = sX
                            scaleY = sY
                            shape = RoundedCornerShape((largeCornerPx + (smallCornerPx - largeCornerPx) * t) * invScale)
                            clip = true
                        },
                )
            }
        }

        // Single persistent bottom transport block shared seamlessly across Artwork, Lyrics, and Queue.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = controlsAlpha
                },
        ) {
            // Seamless gradient scrim rendered in Lyrics mode so scrolled lines stay legible behind transport icons.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = bottomScrimAlpha }
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.28f to Color(0x3606070B),
                            0.64f to Color(0x8406070B),
                            1.0f to Color(0xB806070B),
                        ),
                    ),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged {
                        if (it.height > 0) {
                            controlsPanelHeightPx = it.height
                            onControlsHeightChanged(it.height)
                        }
                    }
                    // Keep the 56dp gradient scrim lead-in non-clickable so taps pass through to the Artwork
                    // title row's Heart and "..." buttons beneath it.
                    .padding(top = 56.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            // Initial-pass gate: while controls are hidden or mid-fade (< 0.5 alpha), latch and consume
                            // the entire gesture so no faded button, slider, or ripple can fire blindly; a clean tap
                            // release reveals controls and resets the auto-hide timer. When visible, consume nothing.
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val blockedGesture = shouldBlockFadedControlsInput(
                                    controlsVisible = showBottomControlsState.value,
                                    controlsAlpha = controlsAlphaState.value,
                                )
                                if (!blockedGesture) {
                                    pokeControlsState.value()
                                    return@awaitEachGesture
                                }
                                val startPos = down.position
                                var exceededSlop = false
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                    val isReleaseEvent = event.type == PointerEventType.Release
                                    var pointerStillDown = false
                                    for (change in event.changes) {
                                        if (change.id == down.id) {
                                            if (!exceededSlop && (change.position - startPos).getDistance() > touchSlop) {
                                                exceededSlop = true
                                            }
                                            val isUp = change.changedToUpIgnoreConsumed()
                                            change.consume()
                                            if (isUp && isReleaseEvent && !exceededSlop) {
                                                pokeControlsState.value()
                                            }
                                            if (change.pressed) pointerStillDown = true
                                        } else if (change.pressed || change.changedToDownIgnoreConsumed() || change.changedToUpIgnoreConsumed()) {
                                            change.consume()
                                            if (change.pressed) pointerStillDown = true
                                        }
                                    }
                                    if (!pointerStillDown) break
                                }
                            }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            pokeControls()
                        }
                        .navigationBarsPadding()
                        .padding(horizontal = NowPlayingPagePadX)
                        .padding(bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    NowPlayingTransportBlock(
                        track = track,
                        state = state,
                        positionMsFlow = positionMsFlow,
                        activePage = activePage,
                        lyricsArmed = lyricsArmed,
                        isLyricsMorphedContext = isLyricsMorphedContext,
                        morphProgressProvider = { morphProgress },
                        onSeek = onSeek,
                        onOpenQualityDialog = onOpenQualityDialog,
                        onToggleShuffle = onToggleShuffle,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onCycleRepeat = onCycleRepeat,
                        onPageChange = onPageChange,
                        onLyricsTap = onLyricsTap,
                        onQueueTap = onQueueTap,
                    )
                }
            }
        }
    }
}
