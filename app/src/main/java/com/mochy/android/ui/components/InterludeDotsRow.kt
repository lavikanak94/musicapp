package com.mochy.android.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

// Desktop Musicapp NowPlayingView.qml proportional ratios (ref ~38 px font size):
// dot = 14/38, spacing = 12/38, bob = 2.4/38, clock = 2600 ms linear.
private const val DESKTOP_DOT_RATIO = 14f / 38f
private const val DESKTOP_DOT_SPACING_RATIO = 12f / 38f
private const val DESKTOP_DOT_BOB_RATIO = 2.4f / 38f
private const val DESKTOP_DOT_CLOCK_MS = 2600

/**
 * Standalone main-lyric interlude dots slot (shared by intro and mid-song gaps).
 * - Locked to Alignment.Start so dots never jump right on duet lines or before playback starts.
 * - Latches [progress] while visible so dots keep their bright filled state during exit collapse
 *   instead of snapping white -> 0.30 dim gray on frame 0 of exit.
 * - Smoothly shrinks, fades, and collapses height to 0.dp simultaneously with the next lyric glide
 *   using [LYRIC_GLIDE_DURATION_MS] / [GlideEasing] (no dead pause, 0.dp phantom gap once collapsed).
 */
@Composable
internal fun InterludeDotsSlot(
    visible: Boolean,
    progress: Float,
    active: Boolean,
    mainFontSp: Float,
    bottomSpacingDp: Dp,
    isIntro: Boolean = false,
) {
    var latchedProgress by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    if (visible) {
        SideEffect { latchedProgress = progress.coerceIn(0f, 1f) }
    } else if (latchedProgress <= 0f) {
        // Already inactive before first show; keep clean.
    }
    val presence by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (visible) 340 else LYRIC_GLIDE_DURATION_MS,
            easing = if (visible) OutCubicEasing else GlideEasing,
        ),
        label = "interludePresence",
    )

    if (presence <= 0.002f) {
        return
    }

    val dotSizeDp = (mainFontSp * DESKTOP_DOT_RATIO).dp
    val dotSpacingDp = (mainFontSp * DESKTOP_DOT_SPACING_RATIO).dp
    val bobAmpDp = mainFontSp * DESKTOP_DOT_BOB_RATIO
    val rowContentHeightDp = (mainFontSp * (if (isIntro) 1.50f else 1.55f)).dp
    val totalSlotHeightDp = rowContentHeightDp + bottomSpacingDp
    val displayProgress = if (visible) progress.coerceIn(0f, 1f) else latchedProgress
    val slotScale = 0.45f + 0.55f * presence

    val infinite = rememberInfiniteTransition(label = "dots")
    val clock by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(DESKTOP_DOT_CLOCK_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "dotClock",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(totalSlotHeightDp * presence)
            .clipToBounds(),
        contentAlignment = Alignment.TopStart,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowContentHeightDp)
                .padding(top = (mainFontSp * 0.16f).dp, bottom = (mainFontSp * 0.16f).dp)
                .graphicsLayer {
                    alpha = presence
                    scaleX = slotScale
                    scaleY = slotScale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                },
            horizontalArrangement = Arrangement.spacedBy(dotSpacingDp, alignment = Alignment.Start),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in 0..2) {
                val sliceStart = i / 3.0f
                val lit = ((displayProgress - sliceStart) * 3.0f / 0.65f).coerceIn(0f, 1f)
                val bobDp = if (active && visible) sin((clock * PI * 2.0) - i * 0.9).toFloat() * bobAmpDp else 0f
                val dotAlpha = 0.30f + 0.70f * lit
                Box(
                    modifier = Modifier
                        .graphicsLayer { translationY = bobDp * density }
                        .size(dotSizeDp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = dotAlpha)),
                )
            }
        }
    }
}
