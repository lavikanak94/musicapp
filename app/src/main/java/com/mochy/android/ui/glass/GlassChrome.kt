package com.mochy.android.ui.glass

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.flow.StateFlow

/**
 * Zero-jank crystal-clear Liquid Glass surface matching desktop shaders/liquid_glass.frag:
 * - Translucent frosted backdrop fill (NO ugly black drop-shadow muddying the translucent center!)
 * - Soft directional top-left/bottom-right specular bevel & ambient diagonal glass sheen via drawWithCache
 * - 60/120fps friendly with zero per-card RenderEffect offscreen FBO overhead
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    tintAlpha: Float = 0.50f,
    tintColor: Color = Color(0xFF161A28),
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
                onDrawBehind {
                    drawRoundRect(brush = glassBg, cornerRadius = cr)
                    drawRoundRect(brush = sheen, cornerRadius = cr)
                    drawRoundRect(brush = rimStrokeBrush, cornerRadius = cr, style = Stroke(width = rimWidth))
                }
            },
        content = content,
    )
}

data class NavTabItem(
    val label: String,
    @param:DrawableRes val iconRes: Int,
)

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
        tintAlpha = 0.80f,
        tintColor = Color(0xFF10131D),
        borderAlpha = 0.36f,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEachIndexed { idx, item ->
                val selected = idx == selectedIndex
                val bgColor by animateColorAsState(
                    if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent,
                    tween(220),
                    label = "tabBg",
                )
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
                        .scale(tabScale)
                        .clip(RoundedCornerShape(26.dp))
                        .background(bgColor)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(idx) },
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
                        overflow = TextOverflow.Clip,
                    )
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
    val positionMs by positionMsFlow.collectAsState()
    val safeDur = durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val liveFraction = (positionMs.toFloat() / safeDur).coerceIn(0f, 1f)
    val shownFraction = if (dragging) dragFraction else liveFraction
    val trackHeight by animateDpAsState(
        targetValue = if (dragging) 12.dp else 6.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.78f),
        label = "scrubberHeight",
    )
    val fillAlpha by animateFloatAsState(
        targetValue = if (dragging) 1.0f else 0.90f,
        animationSpec = tween(140),
        label = "fillAlpha",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(safeDur) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek((frac * safeDur).toLong())
                }
            }
            .pointerInput(safeDur) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        onSeek((dragFraction * safeDur).toLong())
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
            drawRect(color = Color.White.copy(alpha = 0.24f))
            val fillW = (size.width * shownFraction.coerceIn(0f, 1f)).coerceAtLeast(0f)
            if (fillW > 0.5f) {
                drawRect(
                    color = Color.White.copy(alpha = fillAlpha),
                    size = Size(fillW, size.height),
                )
            }
        }
    }
}
