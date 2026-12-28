package com.mochy.android.ui.components

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.lyrics.LineFrameState
import com.mochy.android.lyrics.LyricLine
import com.mochy.android.lyrics.desktopManualScrollBlurRadius
import com.mochy.android.lyrics.desktopManualScrollTargetOpacity
import com.mochy.android.lyrics.shouldActivateWordSweep
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlin.math.abs

@Composable
internal fun LyricEntryRow(
    line: LyricLine,
    frameState: LineFrameState,
    anchorDist: Int,
    manualDist: Int,
    isSynced: Boolean,
    isWordSynced: Boolean,
    isManualScroll: Boolean,
    staggerSerial: Int,
    autoFollow: Boolean,
    effectivePosDouble: Double,
    mainFontSp: Float,
    glassQuality: String,
    onClick: () -> Unit,
) {
    val isActive = frameState.active
    val awakening = frameState.awakening
    val highQuality = glassQuality != "reduced"

    // Gate active visual emphasis, scale, and word sweep together on the exact same
    // effectivePosDouble / firstWordMs contract so queued row #2 never lights up early.
    val firstWordMs = line.words.firstOrNull()?.startMs
    val wordSweepActive = shouldActivateWordSweep(
        isLineActive = isActive,
        anchorDist = anchorDist,
        isWordSynced = isWordSynced,
        firstWordStartMs = firstWordMs,
        effectiveMs = effectivePosDouble,
        isManualScroll = isManualScroll,
    )
    val visualActive = isActive && (wordSweepActive || !isWordSynced)

    val targetAlpha = when {
        !isSynced -> if (line.isBackground) 0.65f else 0.90f
        visualActive -> if (line.isBackground) 0.84f else 1.0f
        isManualScroll -> desktopManualScrollTargetOpacity(manualDist, line.isBackground)
        else -> minOf(frameState.opacity, 0.44f)
    }
    val rawTargetBlurDp = when {
        !isSynced || visualActive -> 0f
        isManualScroll -> desktopManualScrollBlurRadius(manualDist, glassQuality)
        else -> frameState.blurDp
    }

    val animatedAlpha by animateFloatAsState(
        targetAlpha,
        tween(durationMillis = if (visualActive) 220 else 280, easing = OutCubicEasing),
        label = "lAlpha",
    )
    // Keep the middle of the screen crisp (zero blur for dist <= 3); apply gentle progressive blur only
    // to distant lines (dist >= 4) near the top/bottom fade regions.
    val distFromFocus = if (isManualScroll) abs(manualDist) else abs(anchorDist)
    val steppedBlurDp = when {
        !isSynced || visualActive || targetAlpha <= 0.14f || distFromFocus <= 3 -> 0.dp
        rawTargetBlurDp < 4.5f -> 1.2.dp
        else -> 2.2.dp
    }

    // Tie scale and word sweep to the exact same transition frame (wordSweepActive / visualActive).
    val targetScaleBase = if (visualActive) 1.04f else 0.96f
    val animatedScaleBase by animateFloatAsState(
        targetScaleBase,
        tween(LYRIC_GLIDE_DURATION_MS, easing = GlideEasing),
        label = "lScale",
    )

    // Exact desktop stagger cascade: min(18, max(3, abs(anchorDist) * 4.2)), pause min(280, max(0, anchorDist) * 52), 720 ms GlideEasing.
    val staggerAnim = remember { Animatable(0f) }
    LaunchedEffect(staggerSerial) {
        val absDist = abs(anchorDist)
        if (staggerSerial > 0 && autoFollow && absDist in 1..6) {
            staggerAnim.snapTo(minOf(18f, maxOf(3f, absDist * 4.2f)))
            delay(minOf(280L, maxOf(0, anchorDist) * 52L))
            staggerAnim.animateTo(0f, animationSpec = tween(durationMillis = 720, easing = GlideEasing))
        } else {
            staggerAnim.snapTo(0f)
        }
    }

    val horizAlign = if (line.isDuetRight) Alignment.End else Alignment.Start
    val textAlign = if (line.isDuetRight) TextAlign.End else TextAlign.Start

    val isStandaloneBg = line.isBackground
    // Responsive Apple Music mobile proportions (Inter Bold 700, -0.015 tracking) uniformly across active & inactive lines.
    val subFontSp = (mainFontSp * 0.58f).coerceIn(16f, 22f)
    val mainFontSize = if (isStandaloneBg) subFontSp.sp else mainFontSp.sp
    val mainLineHeight = if (isStandaloneBg) (subFontSp * 1.15f).sp else (mainFontSp * 1.12f).sp
    val mainLetterSpacing = -((if (isStandaloneBg) subFontSp else mainFontSp) * 0.015f).sp
    val mainFontWeight = if (isStandaloneBg) FontWeight.Medium else FontWeight.Bold

    // Standalone background vocal reveal/exit animation (starts 80 ms before trace begins).
    val standaloneEndMs = if (line.endMs > line.startMs) line.endMs else (line.startMs + 3_500L)
    val standaloneVisible = !isStandaloneBg || !isSynced || isManualScroll ||
        (effectivePosDouble >= (line.startMs - 80L).toDouble() &&
            effectivePosDouble <= (standaloneEndMs + 200L).toDouble() &&
            (isActive || awakening > 0.15f || frameState.dist <= 1))

    val baseModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            scaleX = animatedScaleBase
            scaleY = animatedScaleBase
            translationY = staggerAnim.value * density
            transformOrigin = TransformOrigin(if (line.isDuetRight) 1f else 0f, 0.5f)
        }
        .let { m ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && highQuality && steppedBlurDp >= 0.3.dp) {
                m.blur(steppedBlurDp)
            } else m
        }
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = isSynced,
            onClick = onClick,
        )

    // Attached sub-lyric strictly gated to [bgStartMs - 80, bgEndMs + 200] and faded purely via GPU alpha
    // Fixed reserved slot faded via GPU alpha to avoid list reflow and right-edge drift.
    val bgStartMs = line.backgroundWords.firstOrNull()?.startMs ?: line.startMs
    val bgEndMs = line.backgroundWords.lastOrNull()?.endMs
        ?: if (line.endMs > line.startMs) line.endMs else line.startMs + 4_000L
    val bgVisible = line.backgroundText.isNotEmpty() &&
        !isManualScroll &&
        (isActive || awakening > 0.15f || frameState.dist <= 1) &&
        effectivePosDouble >= (bgStartMs - 80L).toDouble() &&
        effectivePosDouble <= (bgEndMs + 200L).toDouble()

    val subReveal by animateFloatAsState(
        targetValue = if (bgVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (bgVisible) 280 else 260, easing = OutCubicEasing),
        label = "subReveal",
    )
    val standaloneReveal by animateFloatAsState(
        targetValue = if (standaloneVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (standaloneVisible) 280 else 260, easing = OutCubicEasing),
        label = "standaloneReveal",
    )

    val mainSweepState = when {
        wordSweepActive -> SyllableVisualState.ACTIVE
        anchorDist < 0 -> SyllableVisualState.PAST
        else -> SyllableVisualState.QUEUED
    }
    val rowAlpha = if (isStandaloneBg && isSynced && !isManualScroll) standaloneReveal else 1f
    val rowModifier = if (isStandaloneBg && isSynced && !isManualScroll) {
        baseModifier.graphicsLayer { alpha = rowAlpha }
    } else {
        baseModifier
    }

    Column(modifier = rowModifier, horizontalAlignment = horizAlign) {
        // Pre-mount WordGroupFlow on adjacent lines (abs(anchorDist) <= 1) so becoming active never swaps
        // Text -> FlowRow mid-transition or alters measured row height/line wrapping.
        // Sweep state is strictly QUEUED while anchorDist > 0 and not yet active so row #2 never flashes white.
        val useWordFlow = isWordSynced &&
            line.words.isNotEmpty() &&
            !isManualScroll &&
            (visualActive || abs(anchorDist) <= 1)
        if (useWordFlow) {
            WordGroupFlow(
                clusters = line.displayWordClusters,
                effectivePosDouble = effectivePosDouble,
                sweepState = mainSweepState,
                lineAlpha = animatedAlpha,
                fontSize = mainFontSize,
                lineHeight = mainLineHeight,
                letterSpacing = mainLetterSpacing,
                fontWeight = mainFontWeight,
                alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
            )
        } else {
            Text(
                text = line.displayText,
                color = Color.White.copy(alpha = animatedAlpha),
                fontFamily = InterFontFamily,
                fontWeight = mainFontWeight,
                fontSize = mainFontSize,
                lineHeight = mainLineHeight,
                letterSpacing = mainLetterSpacing,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (line.backgroundText.isNotEmpty()) {
            // Fixed reserved slot: always participates in layout so lower lines NEVER jump up/down.
            // Pure GPU alpha fade with edge-anchored transformOrigin keeps right-aligned rows flush to rail.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp)
                    .graphicsLayer {
                        alpha = (if (visualActive) 0.78f else 0.92f) * subReveal
                        transformOrigin = TransformOrigin(if (line.isDuetRight) 1f else 0f, 0.5f)
                    },
            ) {
                if (isWordSynced && line.backgroundWords.isNotEmpty()) {
                    val bgSweepState = when {
                        (bgVisible || subReveal > 0.01f) && effectivePosDouble >= bgStartMs.toDouble() -> SyllableVisualState.ACTIVE
                        anchorDist < 0 -> SyllableVisualState.PAST
                        else -> SyllableVisualState.QUEUED
                    }
                    WordGroupFlow(
                        clusters = line.displayBackgroundClusters,
                        effectivePosDouble = effectivePosDouble,
                        sweepState = bgSweepState,
                        lineAlpha = 1f,
                        fontSize = subFontSp.sp,
                        lineHeight = (subFontSp * 1.15f).sp,
                        letterSpacing = -(subFontSp * 0.015f).sp,
                        fontWeight = FontWeight.Medium,
                        alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                        unsungAlpha = 0.40f,
                    )
                } else {
                    Text(
                        text = line.displayBackgroundText,
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = subFontSp.sp,
                        lineHeight = (subFontSp * 1.15f).sp,
                        letterSpacing = -(subFontSp * 0.015f).sp,
                        textAlign = textAlign,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
