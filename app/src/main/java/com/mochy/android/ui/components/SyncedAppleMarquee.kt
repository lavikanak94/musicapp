package com.mochy.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Apple Music-style synchronized dual-line marquee for song title & artist.
 * - Rests flush-left with trailing `...` and zero left fade for [pauseMs].
 * - Scrolls both overflowing lines simultaneously using one shared normalized phase (0f..1f)
 *   derived from the longer line, so both land back at x = 0 at the exact same instant.
 * - Uses `CompositingStrategy.Offscreen` + `BlendMode.DstIn` for truly transparent edge fades
 *   over any glowing backdrop (no solid color box seams).
 */
@Composable
fun SyncedAppleMarquee(
    title: String,
    artist: String,
    titleStyle: TextStyle,
    artistStyle: TextStyle,
    modifier: Modifier = Modifier,
    artistModifier: Modifier = Modifier,
    enabled: Boolean = true,
    pauseMs: Long = 2600L,
    baseSpeedDpPerSec: Float = 32f,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val gapPx = with(density) { 44.dp.toPx() }
    val fadeLeftPx = with(density) { 18.dp.toPx() }
    val fadeRightPx = with(density) { 26.dp.toPx() }
    val speedPxPerSec = with(density) { baseSpeedDpPerSec.dp.toPx() }.coerceAtLeast(1f)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val titleLayout = remember(title, titleStyle) {
            measurer.measure(text = title, style = titleStyle, maxLines = 1, softWrap = false)
        }
        val artistLayout = remember(artist, artistStyle) {
            measurer.measure(text = artist, style = artistStyle, maxLines = 1, softWrap = false)
        }

        val titleWidthPx = titleLayout.size.width.toFloat()
        val artistWidthPx = artistLayout.size.width.toFloat()
        val titleOverflows = titleWidthPx > viewportWidthPx + 2f
        val artistOverflows = artist.isNotEmpty() && artistWidthPx > viewportWidthPx + 2f
        val anyOverflows = titleOverflows || artistOverflows

        val titleLoopPx = if (titleOverflows) titleWidthPx + gapPx else 0f
        val artistLoopPx = if (artistOverflows) artistWidthPx + gapPx else 0f
        val maxLoopPx = maxOf(titleLoopPx, artistLoopPx)
        val cycleDurationMs = if (anyOverflows && maxLoopPx > 0f) {
            ((maxLoopPx / speedPxPerSec) * 1000f).toInt().coerceAtLeast(1200)
        } else {
            0
        }

        val progress = remember(title, artist, titleOverflows, artistOverflows, enabled) { Animatable(0f) }

        LaunchedEffect(title, artist, titleOverflows, artistOverflows, enabled, cycleDurationMs) {
            progress.snapTo(0f)
            if (!enabled || !anyOverflows || cycleDurationMs <= 0) return@LaunchedEffect
            while (true) {
                delay(pauseMs)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = cycleDurationMs, easing = LinearEasing),
                )
                progress.snapTo(0f)
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            // Title line
            if (!titleOverflows || !enabled) {
                Text(
                    text = title,
                    style = titleStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                MarqueeLine(
                    text = title,
                    style = titleStyle,
                    textWidthPx = titleWidthPx,
                    loopPx = titleLoopPx,
                    viewportWidthPx = viewportWidthPx,
                    fadeLeftPx = fadeLeftPx,
                    fadeRightPx = fadeRightPx,
                    progressProvider = { progress.value },
                    textLayout = titleLayout,
                )
            }

            // Artist / subtitle line
            if (artist.isNotEmpty()) {
                if (!artistOverflows || !enabled) {
                    Text(
                        text = artist,
                        style = artistStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = artistModifier,
                    )
                } else {
                    MarqueeLine(
                        text = artist,
                        style = artistStyle,
                        textWidthPx = artistWidthPx,
                        loopPx = artistLoopPx,
                        viewportWidthPx = viewportWidthPx,
                        fadeLeftPx = fadeLeftPx,
                        fadeRightPx = fadeRightPx,
                        progressProvider = { progress.value },
                        textLayout = artistLayout,
                        modifier = artistModifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarqueeLine(
    text: String,
    style: TextStyle,
    textWidthPx: Float,
    loopPx: Float,
    viewportWidthPx: Float,
    fadeLeftPx: Float,
    fadeRightPx: Float,
    progressProvider: () -> Float,
    textLayout: androidx.compose.ui.text.TextLayoutResult,
    modifier: Modifier = Modifier,
) {
    // Keep resting Text layout height locked identically to scrolling Canvas height.
    val pNow = progressProvider()
    if (pNow <= 0.0001f) {
        Text(
            text = text,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    } else {
        val hPx = textLayout.size.height.toFloat()
        androidx.compose.foundation.layout.Spacer(
            modifier = modifier
                .fillMaxWidth()
                .clipToBounds()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    val p = progressProvider()
                    val offsetPx = p * loopPx
                    // Copy 1
                    translate(left = -offsetPx, top = 0f) {
                        drawText(textLayout)
                    }
                    // Wrapping Copy 2
                    val copy2Left = -offsetPx + loopPx
                    if (copy2Left < viewportWidthPx) {
                        translate(left = copy2Left, top = 0f) {
                            drawText(textLayout)
                        }
                    }
                    // Transparent horizontal DstIn edge fades (ramp left fade smoothly over first 16px).
                    val leftRamp = (offsetPx / 16f).coerceIn(0f, 1f)
                    val w = size.width.coerceAtLeast(1f)
                    val lStop = (fadeLeftPx / w).coerceIn(0f, 0.35f)
                    val rStop = (1f - fadeRightPx / w).coerceIn(0.65f, 1f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.White.copy(alpha = 1f - leftRamp),
                            lStop to Color.White,
                            rStop to Color.White,
                            1f to Color.Transparent,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(w, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                .height(with(LocalDensity.current) { hPx.toDp() }),
        )
    }
}
