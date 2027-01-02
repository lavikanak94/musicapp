package com.mochy.android.ui.glass

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/**
 * Translucent glass surface drawn with cached gradients and rim stroke.
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    tintAlpha: Float = 0.50f,
    tintColor: Color = Color(0xFF101012),
    borderAlpha: Float = 0.34f,
    elevation: Dp = 0.dp, // Kept for signature compatibility; avoids dark rectangle artifact behind translucent glass
    useShaderChrome: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .clip(shape)
            .drawWithCache {
                val rPx = cornerRadius.toPx().coerceAtMost(size.minDimension * 0.5f)
                val cr = CornerRadius(rPx, rPx)
                val topBg = tintColor.copy(alpha = (tintAlpha + 0.05f).coerceIn(0f, 0.96f))
                val botBg = tintColor.copy(alpha = tintAlpha.coerceIn(0f, 0.96f))
                val glassBg = Brush.verticalGradient(colors = listOf(topBg, botBg))
                val sheen = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (useShaderChrome) 0.13f else 0.07f),
                        Color.White.copy(alpha = 0.02f),
                        Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width * 0.72f, size.height * 0.85f),
                )
                val rimStrokeBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (borderAlpha * 1.45f).coerceIn(0f, 0.92f)),
                        Color.White.copy(alpha = (borderAlpha * 0.22f).coerceIn(0f, 0.92f)),
                        Color.White.copy(alpha = (borderAlpha * 0.90f).coerceIn(0f, 0.92f)),
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                )
                val rimWidth = 1.dp.toPx()
                val halfRim = rimWidth / 2f
                val strokeTopLeft = Offset(halfRim, halfRim)
                val strokeSize = Size(
                    (size.width - rimWidth).coerceAtLeast(0f),
                    (size.height - rimWidth).coerceAtLeast(0f),
                )
                val strokeCr = CornerRadius(
                    (rPx - halfRim).coerceAtLeast(0f),
                    (rPx - halfRim).coerceAtLeast(0f),
                )
                onDrawBehind {
                    drawRoundRect(brush = glassBg, cornerRadius = cr)
                    drawRoundRect(brush = sheen, cornerRadius = cr)
                    drawRoundRect(
                        brush = rimStrokeBrush,
                        topLeft = strokeTopLeft,
                        size = strokeSize,
                        cornerRadius = strokeCr,
                        style = Stroke(width = rimWidth),
                    )
                }
            },
        content = content,
    )
}

data class NavTabItem(
    val label: String,
    @param:DrawableRes val iconRes: Int,
)

private val PillSlideEase = CubicBezierEasing(0.34f, 1.32f, 0.64f, 1f)

@Composable
fun GlassPillBar(
    items: List<NavTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(62.dp),
        cornerRadius = 31.dp,
        tintAlpha = 0.78f,
        tintColor = Color(0xFF0C0C0E),
        borderAlpha = 0.30f,
    ) {
        val itemCount = items.size.coerceAtLeast(1)
        val pillPos by animateFloatAsState(
            targetValue = selectedIndex.coerceIn(0, itemCount - 1).toFloat(),
            animationSpec = tween(durationMillis = 290, easing = PillSlideEase),
            label = "navPillSlide",
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 5.dp),
        ) {
            val slotW = maxWidth / itemCount
            // Desktop GlassPillBar.qml:35-56 sliding active-tab pill indicator (deferred translationX).
            Box(
                modifier = Modifier
                    .width(slotW)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = pillPos * slotW.toPx()
                    }
                    .clip(RoundedCornerShape(26.dp))
                    .drawBehind {
                        drawRect(color = Color.White.copy(alpha = 0.22f))
                    },
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { idx, item ->
                    val selected = idx == selectedIndex
                    val fgColor by animateColorAsState(
                        if (selected) Color.White else Color.White.copy(alpha = 0.68f),
                        tween(200),
                        label = "tabFg",
                    )
                    val tabScale by animateFloatAsState(
                        targetValue = if (selected) 1.03f else 1.0f,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.78f),
                        label = "tabScale",
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .graphicsLayer {
                                scaleX = tabScale
                                scaleY = tabScale
                            }
                            .clip(RoundedCornerShape(26.dp))
                            .selectable(
                                selected = selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(idx) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            painter = painterResource(item.iconRes),
                            contentDescription = item.label,
                            tint = fgColor,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = item.label,
                            color = fgColor,
                            fontFamily = InterFontFamily,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 9.5.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AppleScrubber(
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Read positionMs via State inside Canvas draw lambda to avoid recomposing the Box 31x/sec.
    val positionMsState = positionMsFlow.collectAsState()
    val seekable = durationMs > 0L
    val safeDur = durationMs.coerceAtLeast(1L)
    val currentOnSeek by rememberUpdatedState(onSeek)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var pendingSeekMs by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(durationMs) {
        pendingSeekMs = null
    }
    LaunchedEffect(pendingSeekMs, positionMsFlow) {
        val target = pendingSeekMs ?: return@LaunchedEffect
        positionMsFlow.collect { pos ->
            if (abs(pos - target) <= 1_500L) {
                pendingSeekMs = null
            }
        }
    }
    LaunchedEffect(pendingSeekMs) {
        if (pendingSeekMs != null) {
            delay(600L)
            pendingSeekMs = null
        }
    }

    val shownFractionProvider = {
        val pending = pendingSeekMs
        when {
            !seekable -> 0f
            dragging -> dragFraction
            pending != null -> (pending.toFloat() / safeDur).coerceIn(0f, 1f)
            else -> (positionMsState.value.toFloat() / safeDur).coerceIn(0f, 1f)
        }
    }
    // Match Desktop NowPlayingView.qml:845-873: 8dp/6dp 150ms OutCubic + active #FFFFFF highlight (no spring overshoot).
    val trackHeight by animateDpAsState(
        targetValue = if (dragging) 8.dp else 6.dp,
        animationSpec = tween(durationMillis = 150, easing = CubicBezierEasing(0.33f, 1.0f, 0.68f, 1.0f)),
        label = "scrubberHeight",
    )
    val fillAlpha by animateFloatAsState(
        targetValue = if (dragging) 1.0f else 0.90f,
        animationSpec = tween(durationMillis = 150, easing = CubicBezierEasing(0.33f, 1.0f, 0.68f, 1.0f)),
        label = "fillAlpha",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = shownFractionProvider().coerceIn(0f, 1f),
                    range = 0f..1f,
                )
                if (seekable) {
                    setProgress { target ->
                        val clamped = target.coerceIn(0f, 1f)
                        val targetMs = (clamped * safeDur).toLong()
                        pendingSeekMs = targetMs
                        currentOnSeek(targetMs)
                        true
                    }
                }
            }
            .pointerInput(safeDur, seekable) {
                if (!seekable) return@pointerInput
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val targetMs = (frac * safeDur).toLong()
                    pendingSeekMs = targetMs
                    currentOnSeek(targetMs)
                }
            }
            .pointerInput(safeDur, seekable) {
                if (!seekable) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        pendingSeekMs = null
                        dragging = true
                        dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        val targetMs = (dragFraction * safeDur).toLong()
                        pendingSeekMs = targetMs
                        currentOnSeek(targetMs)
                        dragging = false
                    },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(50)),
        ) {
            val frac = shownFractionProvider().coerceIn(0f, 1f)
            drawRect(color = Color.White.copy(alpha = 0.24f))
            val fillW = (size.width * frac).coerceAtLeast(0f)
            if (fillW > 0.5f) {
                drawRect(
                    color = Color.White.copy(alpha = fillAlpha),
                    size = Size(fillW, size.height),
                )
            }
        }
    }
}
