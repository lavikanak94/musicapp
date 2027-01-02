package com.mochy.android.ui.components

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Image
import com.mochy.android.playback.VideoPlaybackBridge
import com.mochy.android.playback.VideoPlaybackState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.online.VideoQualityOption
import com.mochy.android.ui.theme.InterFontFamily
import kotlin.math.roundToInt

/** Pure math helpers for the custom video capsule scrubber. */
object VideoScrubberMath {
    fun computeFraction(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    fun clampSeekTargetMs(fraction: Float, durationMs: Long): Long {
        if (durationMs <= 0L || fraction.isNaN()) return 0L
        return (fraction.coerceIn(0f, 1f) * durationMs.toFloat()).toLong().coerceIn(0L, durationMs)
    }

    fun formatTimestamp(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, mins, secs)
        } else {
            "%d:%02d".format(mins, secs)
        }
    }

    fun formatRemaining(positionMs: Long, durationMs: Long): String {
        if (durationMs <= 0L) return "-0:00"
        val rem = (durationMs - positionMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        return "-${formatTimestamp(rem)}"
    }
}

@Composable
internal fun VideoQualityPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSwitching: Boolean = false,
    enabled: Boolean = true,
) {
    val display = label.ifBlank { "Auto" }
    Row(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.56f))
            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(50))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 11.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSwitching) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 1.6.dp,
                modifier = Modifier.size(11.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = display,
            color = Color.White,
            fontFamily = InterFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Spacer(Modifier.width(2.dp))
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Select video quality",
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
internal fun VideoQualitySheet(
    visible: Boolean,
    options: List<VideoQualityOption>,
    isAutoSelected: Boolean,
    selectedHeight: Int?,
    activeResolutionLabel: String,
    onSelect: (VideoQualityOption) -> Unit,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.54f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180)) { it / 2 } + fadeOut(tween(140)),
            ) {
                var dragOffsetY by remember { mutableFloatStateOf(0f) }
                val dismissThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .navigationBarsPadding()
                        .graphicsLayer { translationY = dragOffsetY }
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xEE121214))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {}
                        .padding(top = 8.dp, bottom = 10.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        if (dragOffsetY > dismissThresholdPx) {
                                            dragOffsetY = 0f
                                            onDismiss()
                                        } else {
                                            dragOffsetY = 0f
                                        }
                                    },
                                    onDragCancel = { dragOffsetY = 0f },
                                    onVerticalDrag = { _, dragAmount ->
                                        dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                                    },
                                )
                            }
                            .padding(top = 6.dp, bottom = 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(36.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.30f)),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Video Quality",
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                    options.forEach { opt ->
                        val isSelected = when {
                            opt.isAuto -> isAutoSelected
                            opt.isAudioOnly -> false
                            else -> !isAutoSelected && selectedHeight == opt.height
                        }
                        val sub = when {
                            opt.isAuto && isAutoSelected && activeResolutionLabel.isNotBlank() -> "Network-aware • Currently $activeResolutionLabel"
                            opt.isAuto -> "Adjusts automatically to your connection"
                            opt.isAudioOnly -> "Switch seamlessly to audio stream"
                            opt.height == 2160 -> "4K UHD"
                            opt.height == 1440 -> "2K QHD"
                            opt.height == 1080 -> "Full HD"
                            opt.height == 720 -> "HD"
                            else -> null
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(opt)
                                    onDismiss()
                                }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (opt.isAudioOnly) {
                                        Icon(
                                            imageVector = Icons.Rounded.GraphicEq,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.88f),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(7.dp))
                                    }
                                    Text(
                                        text = opt.label,
                                        color = Color.White,
                                        fontFamily = InterFontFamily,
                                        fontSize = 15.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                                if (sub != null) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = sub,
                                        color = Color.White.copy(alpha = 0.56f),
                                        fontFamily = InterFontFamily,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color.White),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selected",
                                        tint = Color(0xFF0E1016),
                                        modifier = Modifier.size(15.dp),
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

/**
 * Custom minimal capsule video scrubber (replaces Material 3 vertical-bar Slider).
 * Displays buffered progress, active progress, centered circular thumb, and a floating
 * timestamp preview bubble while dragging. Commits exact `seekTo` only on release/tap.
 */
@Composable
internal fun VideoCapsuleScrubber(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    onSeekCommit: (Long) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val playedFraction = if (isDragging) {
        dragFraction
    } else {
        VideoScrubberMath.computeFraction(positionMs, durationMs)
    }
    val bufferedFraction = VideoScrubberMath.computeFraction(bufferedPositionMs, durationMs)
    val trackHeight by animateDpAsState(
        targetValue = if (isDragging) 6.dp else 3.5.dp,
        animationSpec = tween(140),
        label = "scrubberTrackHeight",
    )
    val thumbDiameter by animateDpAsState(
        targetValue = if (isDragging) 16.dp else 12.dp,
        animationSpec = tween(140),
        label = "scrubberThumbDiameter",
    )
    val displayPosMs = if (isDragging) {
        VideoScrubberMath.clampSeekTargetMs(dragFraction, durationMs)
    } else {
        positionMs
    }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (size.width <= 0 || durationMs <= 0L) return@detectTapGestures
                        val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekCommit(VideoScrubberMath.clampSeekTargetMs(frac, durationMs))
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (size.width <= 0 || durationMs <= 0L) return@detectHorizontalDragGestures
                            isDragging = true
                            onDraggingChange(true)
                            dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            if (size.width <= 0 || durationMs <= 0L) return@detectHorizontalDragGestures
                            change.consume()
                            dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            if (isDragging) {
                                val target = VideoScrubberMath.clampSeekTargetMs(dragFraction, durationMs)
                                isDragging = false
                                onDraggingChange(false)
                                onSeekCommit(target)
                            }
                        },
                        onDragCancel = {
                            if (isDragging) {
                                isDragging = false
                                onDraggingChange(false)
                            }
                        },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }
            val thumbPx = with(density) { thumbDiameter.toPx() }
            val bubbleW = 54.dp
            val bubbleWPx = with(density) { bubbleW.toPx() }

            if (isDragging && durationMs > 0L) {
                val bubbleCenter = (playedFraction * widthPx)
                    .coerceIn(bubbleWPx / 2f, (widthPx - bubbleWPx / 2f).coerceAtLeast(bubbleWPx / 2f))
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset {
                            IntOffset(
                                x = (bubbleCenter - bubbleWPx / 2f).roundToInt(),
                                y = (-12).dp.roundToPx(),
                            )
                        }
                        .width(bubbleW)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xEE121214))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                        .padding(vertical = 3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = VideoScrubberMath.formatTimestamp(displayPosMs),
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp),
            ) {
                val trackH = trackHeight.toPx()
                val cy = size.height / 2f
                val top = cy - trackH / 2f
                val corner = CornerRadius(trackH / 2f, trackH / 2f)

                // Background track
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.22f),
                    topLeft = Offset(0f, top),
                    size = Size(size.width, trackH),
                    cornerRadius = corner,
                )
                // Buffered track
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.40f),
                        topLeft = Offset(0f, top),
                        size = Size(size.width * bufferedFraction.coerceIn(0f, 1f), trackH),
                        cornerRadius = corner,
                    )
                }
                // Active played track
                if (playedFraction > 0f) {
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(0f, top),
                        size = Size(size.width * playedFraction.coerceIn(0f, 1f), trackH),
                        cornerRadius = corner,
                    )
                }
                // Centered circular thumb
                val thumbX = (size.width * playedFraction).coerceIn(thumbPx / 2f, (size.width - thumbPx / 2f).coerceAtLeast(thumbPx / 2f))
                drawCircle(
                    color = Color.Black.copy(alpha = 0.35f),
                    radius = (thumbPx / 2f) + 1.5.dp.toPx(),
                    center = Offset(thumbX, cy + 1.dp.toPx()),
                )
                drawCircle(
                    color = Color.White,
                    radius = thumbPx / 2f,
                    center = Offset(thumbX, cy),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset(y = (-8).dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = VideoScrubberMath.formatTimestamp(displayPosMs),
                color = Color.White.copy(alpha = 0.88f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                text = VideoScrubberMath.formatRemaining(displayPosMs, durationMs),
                color = Color.White.copy(alpha = 0.72f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}
