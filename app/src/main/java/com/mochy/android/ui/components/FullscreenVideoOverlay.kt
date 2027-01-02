package com.mochy.android.ui.components

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import com.mochy.android.online.VideoQualityOption
import com.mochy.android.playback.VideoPlaybackBridge
import com.mochy.android.playback.VideoPlaybackState
import com.mochy.android.playback.VideoSurfaceOwnership
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@OptIn(UnstableApi::class)
@Composable
fun FullscreenVideoOverlay(
    trackTitle: String,
    trackArtist: String,
    artwork: Bitmap?,
    videoState: VideoPlaybackState,
    qualityOptions: List<VideoQualityOption>,
    showPauseIcon: Boolean,
    isBuffering: Boolean,
    durationMs: Long,
    positionMsFlow: StateFlow<Long>,
    onClose: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleMute: () -> Unit,
    onSelectQuality: (VideoQualityOption) -> Unit,
) {
    val activity = LocalActivity.current
    val view = LocalView.current
    val config = LocalConfiguration.current
    val isInLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val positionMs by positionMsFlow.collectAsState()

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionVersion by remember { mutableIntStateOf(0) }
    var isLandscapeRequested by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var qualitySheetOpen by remember { mutableStateOf(false) }
    var seekIndicatorText by remember { mutableStateOf<String?>(null) }
    var seekIndicatorAlignEnd by remember { mutableStateOf(false) }
    var seekIndicatorSeq by remember { mutableIntStateOf(0) }
    var swipeDismissDrag by remember { mutableFloatStateOf(0f) }

    val curControlsVisible by rememberUpdatedState(controlsVisible)
    val curInLandscape by rememberUpdatedState(isInLandscape)
    val curQualitySheetOpen by rememberUpdatedState(qualitySheetOpen)
    val curDurationMs by rememberUpdatedState(durationMs)
    val curPositionMs by rememberUpdatedState(positionMs)
    val curOnSeek by rememberUpdatedState(onSeek)

    var attachedView by remember { mutableStateOf<TextureView?>(null) }
    var ownerToken by remember { mutableIntStateOf(0) }
    val surfaceReady = videoState.isSurfaceReady(ownerToken)
    val coverAlpha by animateFloatAsState(
        targetValue = if (surfaceReady) 0f else 1f,
        animationSpec = tween(durationMillis = 180),
        label = "fullscreenCoverFade",
    )

    val handleClose: () -> Unit = {
        qualitySheetOpen = false
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onClose()
    }
    val curHandleClose by rememberUpdatedState(handleClose)

    BackHandler(enabled = true) {
        if (qualitySheetOpen) {
            qualitySheetOpen = false
        } else {
            handleClose()
        }
    }

    // Hide system bars while fullscreen is active and restore cleanly on exit.
    DisposableEffect(view, activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    LaunchedEffect(isLandscapeRequested) {
        activity?.requestedOrientation = if (isLandscapeRequested) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    // Keep controls visible during pause, buffering, scrubbing, quality sheet, or quality switch;
    // reset the 3.2s timer whenever controls appear or the user interacts with any control.
    val canAutoHide = VideoSurfaceOwnership.shouldAutoHideVideoControls(
        visible = controlsVisible,
        isPlaying = showPauseIcon,
        isBuffering = isBuffering,
        isScrubbing = isScrubbing,
        isQualitySheetOpen = qualitySheetOpen,
        isSwitchingQuality = videoState.isSwitchingQuality,
    )
    LaunchedEffect(
        controlsVisible,
        interactionVersion,
        showPauseIcon,
        isBuffering,
        isScrubbing,
        qualitySheetOpen,
        videoState.isSwitchingQuality,
    ) {
        if (canAutoHide) {
            delay(3_200L)
            controlsVisible = false
        }
    }

    LaunchedEffect(videoState.isSwitchingQuality) {
        if (videoState.isSwitchingQuality) {
            controlsVisible = true
            interactionVersion++
        }
    }

    LaunchedEffect(seekIndicatorSeq) {
        if (seekIndicatorSeq > 0) {
            delay(750L)
            seekIndicatorText = null
        }
    }

    val safeAspect = videoState.aspectRatio.coerceIn(0.5f, 2.5f)
    val videoFrameModifier = if (isInLandscape) {
        Modifier
            .fillMaxWidth()
            .aspectRatio(safeAspect, matchHeightConstraintsFirst = false)
    } else {
        Modifier
            .fillMaxWidth()
            .aspectRatio(safeAspect)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = videoFrameModifier,
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isClickable = false
                        isFocusable = false
                        isFocusableInTouchMode = false
                        attachedView = this
                        ownerToken = VideoPlaybackBridge.attachTextureView(this)
                    }
                },
                update = { tv ->
                    tv.isClickable = false
                    tv.isFocusable = false
                    tv.isFocusableInTouchMode = false
                    if (attachedView !== tv) {
                        attachedView = tv
                        ownerToken = VideoPlaybackBridge.attachTextureView(tv)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            // Keep crisp artwork directly underneath until the new surface actually paints a frame.
            if (artwork != null && coverAlpha > 0.01f) {
                Image(
                    bitmap = artwork.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = coverAlpha },
                )
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                val tv = attachedView
                val tok = ownerToken
                if (tv != null && tok != 0) {
                    VideoPlaybackBridge.detachTextureView(tv, tok)
                }
                attachedView = null
                ownerToken = 0
            }
        }

        // Always-composed transparent gesture layer ABOVE TextureView and BELOW controls.
        // Keyed on Unit with rememberUpdatedState so 32 ms position ticks never cancel taps!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            if (curQualitySheetOpen) return@detectTapGestures
                            val next = VideoSurfaceOwnership.nextTapToggleState(curControlsVisible)
                            controlsVisible = next
                            interactionVersion++
                        },
                        onDoubleTap = { offset ->
                            if (curQualitySheetOpen) return@detectTapGestures
                            val isRight = offset.x > size.width / 2f
                            val curPos = curPositionMs
                            val dur = curDurationMs
                            val target = if (isRight) {
                                if (dur > 0L) (curPos + 10_000L).coerceAtMost(dur) else curPos + 10_000L
                            } else {
                                (curPos - 10_000L).coerceAtLeast(0L)
                            }
                            curOnSeek(target)
                            seekIndicatorAlignEnd = isRight
                            seekIndicatorText = if (isRight) "+10s" else "-10s"
                            seekIndicatorSeq++
                            interactionVersion++
                        },
                    )
                }
                .pointerInput(Unit) {
                    val slopThreshold = viewConfiguration.touchSlop * 1.5f
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (curInLandscape || curQualitySheetOpen) return@awaitEachGesture
                        var totalDx = 0f
                        var totalDy = 0f
                        var isDismissDrag = false
                        var pointerId = down.id
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                if (isDismissDrag && swipeDismissDrag > 150f) {
                                    curHandleClose()
                                }
                                swipeDismissDrag = 0f
                                break
                            }
                            val deltaX = change.position.x - change.previousPosition.x
                            val deltaY = change.position.y - change.previousPosition.y
                            totalDx += deltaX
                            totalDy += deltaY
                            if (!isDismissDrag) {
                                if (totalDy > slopThreshold && kotlin.math.abs(totalDy) > kotlin.math.abs(totalDx) * 1.2f) {
                                    isDismissDrag = true
                                    swipeDismissDrag = totalDy
                                    change.consume()
                                }
                            } else {
                                swipeDismissDrag = (swipeDismissDrag + deltaY).coerceAtLeast(0f)
                                change.consume()
                            }
                        }
                    }
                },
        )

        // Transient double-tap seek feedback indicator.
        AnimatedVisibility(
            visible = seekIndicatorText != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(if (seekIndicatorAlignEnd) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = 42.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text(
                    text = seekIndicatorText.orEmpty(),
                    color = Color.White,
                    fontFamily = InterFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Controls overlay with smooth edge-to-edge gradient scrims.
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            val horizPad = if (isInLandscape) 24.dp else 16.dp
            val topPad = if (isInLandscape) 12.dp else 10.dp
            val bottomPad = if (isInLandscape) 14.dp else 18.dp
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim (~110.dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(if (isInLandscape) 96.dp else 120.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.72f),
                                1f to Color.Transparent,
                            ),
                        ),
                )
                // Bottom scrim (~150.dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(if (isInLandscape) 126.dp else 156.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.78f),
                            ),
                        ),
                )

                // Top Bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(horizontal = horizPad, vertical = topPad),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = handleClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.44f))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Close fullscreen",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = trackTitle,
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = if (isInLandscape) 14.5.sp else 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (trackArtist.isNotBlank()) {
                            Text(
                                text = trackArtist,
                                color = Color.White.copy(alpha = 0.72f),
                                fontFamily = InterFontFamily,
                                fontSize = if (isInLandscape) 12.sp else 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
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
                        onClick = {
                            interactionVersion++
                            qualitySheetOpen = true
                        },
                    )
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable {
                                interactionVersion++
                                isLandscapeRequested = !isLandscapeRequested
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.44f))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isInLandscape) Icons.Rounded.StayCurrentPortrait else Icons.Rounded.StayCurrentLandscape,
                                contentDescription = if (isInLandscape) "Rotate to portrait" else "Rotate to landscape",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable {
                                interactionVersion++
                                onToggleMute()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.44f))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (videoState.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = if (videoState.isMuted) "Unmute" else "Mute",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }

                // Center Glass Transport Controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(if (isInLandscape) 40.dp else 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.42f))
                            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                            .clickable {
                                interactionVersion++
                                onSeek((positionMs - 10_000L).coerceAtLeast(0L))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Replay10,
                            contentDescription = "Back 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.20f))
                            .border(1.5.dp, Color.White.copy(alpha = 0.36f), CircleShape)
                            .clickable {
                                interactionVersion++
                                onPlayPause()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isBuffering) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(62.dp),
                            )
                        }
                        Icon(
                            imageVector = if (showPauseIcon) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (showPauseIcon) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.42f))
                            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                            .clickable {
                                interactionVersion++
                                val target = if (durationMs > 0L) (positionMs + 10_000L).coerceAtMost(durationMs) else positionMs + 10_000L
                                onSeek(target)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Forward10,
                            contentDescription = "Forward 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                // Bottom Custom Minimal Capsule Scrubber
                VideoCapsuleScrubber(
                    positionMs = positionMs,
                    bufferedPositionMs = videoState.bufferedPositionMs,
                    durationMs = durationMs,
                    onSeekCommit = { target ->
                        interactionVersion++
                        onSeek(target)
                    },
                    onDraggingChange = { dragging ->
                        isScrubbing = dragging
                        interactionVersion++
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(horizontal = horizPad, vertical = bottomPad),
                )
            }
        }

        VideoQualitySheet(
            visible = qualitySheetOpen,
            options = qualityOptions,
            isAutoSelected = videoState.isAutoQuality,
            selectedHeight = videoState.selectedQualityHeight,
            activeResolutionLabel = com.mochy.android.playback.VideoSurfaceOwnership.resolveAutoSheetLabel(
                activeHeight = videoState.videoHeight,
                fallbackLabel = videoState.resolutionLabel,
            ),
            onSelect = onSelectQuality,
            onDismiss = { qualitySheetOpen = false },
        )
    }
}
