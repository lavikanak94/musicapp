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
import com.mochy.android.lyrics.BG_REVEAL_DURATION_MS
import com.mochy.android.lyrics.LineFrameState
import com.mochy.android.lyrics.LyricLine
import com.mochy.android.lyrics.LyricsLayoutMetrics
import com.mochy.android.lyrics.desktopManualScrollBlurRadius
import com.mochy.android.lyrics.desktopManualScrollTargetOpacity
import com.mochy.android.lyrics.resolveStandaloneBgScaleTarget
import com.mochy.android.lyrics.shouldActivateWordSweep
import com.mochy.android.lyrics.shouldRevealBackgroundVocal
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
    metrics: LyricsLayoutMetrics,
    glassQuality: String,
    onClick: () -> Unit,
) {
    val isActive = frameState.active
    val awakening = frameState.awakening
    val highQuality = glassQuality != "reduced"
    val mainFontSp = metrics.mainFontSp
    val subFontSp = metrics.bgFontSp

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
        visualActive -> if (line.isBackground) metrics.subActiveAlpha else 1.0f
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

    val isStandaloneBg = line.isBackground
    // Standalone background vocal reveal/exit animation matching Desktop NowPlayingView.qml:1424-1433
    // (260 ms lead-in, 200 ms linger, 380 ms InOutCubic fade/slide; scale unified on 520 ms GlideEasing).
    val standaloneEndMs = if (line.endMs > line.startMs) line.endMs else (line.startMs + 3_500L)
    val standaloneVisible = !isStandaloneBg || !isSynced || isManualScroll ||
        shouldRevealBackgroundVocal(
            effectiveMs = effectivePosDouble,
            startMs = line.startMs,
            endMs = standaloneEndMs,
            parentNearby = isActive || awakening > 0.15f || frameState.dist <= 1,
        )

    // Tie scale and word sweep to the exact same transition frame (wordSweepActive / visualActive),
    // folding standalone background scale (0.95..1.0) into one 520 ms GlideEasing curve.
    val targetScaleBase = if (visualActive) metrics.activeScale else metrics.inactiveScale
    val targetScale = resolveStandaloneBgScaleTarget(
        baseScale = targetScaleBase,
        isStandaloneBg = isStandaloneBg,
        isSynced = isSynced,
        isManualScroll = isManualScroll,
        standaloneVisible = standaloneVisible,
    )
    val animatedScale by animateFloatAsState(
        targetScale,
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

    // Responsive proportions driven strictly from LyricsLayoutMetrics across all states
    // (Desktop NowPlayingView.qml:1614,1655,1716-1720,1756-1761: Inter SemiBold 600, 1.14 lineHeight, -0.01 tracking for sub-lyrics).
    val mainFontSize = if (isStandaloneBg) subFontSp.sp else mainFontSp.sp
    val mainLineHeight = if (isStandaloneBg) (subFontSp * metrics.subLineHeightRatio).sp else (mainFontSp * metrics.mainLineHeightRatio).sp
    val mainLetterSpacing = if (isStandaloneBg) (subFontSp * metrics.subLetterSpacingRatio).sp else (mainFontSp * metrics.letterSpacingRatio).sp
    val mainFontWeight = if (isStandaloneBg) FontWeight.SemiBold else FontWeight.Bold

    val standaloneReveal by animateFloatAsState(
        targetValue = if (standaloneVisible) 1f else 0f,
        animationSpec = tween(durationMillis = BG_REVEAL_DURATION_MS, easing = InOutCubicEasing),
        label = "standaloneReveal",
    )

    val baseModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            scaleX = animatedScale
            scaleY = animatedScale
            translationY = staggerAnim.value * density +
                (if (isStandaloneBg && isSynced && !isManualScroll) (1f - standaloneReveal) * (-10f * density) else 0f)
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

    // Attached sub-lyric matching Desktop NowPlayingView.qml:1690-1708:
    // Fixed reserved slot (zero sibling row jump) with 260 ms lead-in, 200 ms linger,
    // 380 ms InOutCubic fade + 0.95->1.0 scale + -10dp->0 slide.
    val bgStartMs = line.backgroundWords.firstOrNull()?.startMs ?: line.startMs
    val bgEndMs = line.backgroundWords.lastOrNull()?.endMs
        ?: if (line.endMs > line.startMs) line.endMs else line.startMs + 4_000L
    val bgVisible = line.backgroundText.isNotEmpty() &&
        !isManualScroll &&
        shouldRevealBackgroundVocal(
            effectiveMs = effectivePosDouble,
            startMs = bgStartMs,
            endMs = bgEndMs,
            parentNearby = isActive || awakening > 0.15f || frameState.dist <= 1,
        )

    val subReveal by animateFloatAsState(
        targetValue = if (bgVisible) 1f else 0f,
        animationSpec = tween(durationMillis = BG_REVEAL_DURATION_MS, easing = InOutCubicEasing),
        label = "subReveal",
    )
    // Anchor sub-lyric base alpha at subActiveAlpha (0.84f) through enter & exit so parent
    // visualActive true->false never pops 0.84 -> 1.0 mid-fade.
    val bgBaseAlpha = metrics.subActiveAlpha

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
        // Reserve horizontal width headroom (1 / activeScale) so scaling active lines to 1.04x around
        // their edge TransformOrigin never clips or shifts line wrapping.
        // Render WordGroupFlow consistently for ALL word-synced lines (never swap Text <-> FlowRow
        // mid-scroll) so line breaks and measured row heights stay 100% invariant across every state.
        val useWordFlow = isWordSynced &&
            line.words.isNotEmpty() &&
            !isManualScroll
        val contentWidthMod = Modifier.fillMaxWidth(metrics.textWidthFraction)
        if (useWordFlow) {
            WordGroupFlow(
                clusters = line.displayWordClusters,
                effectivePosDouble = effectivePosDouble,
                sweepState = mainSweepState,
                highQuality = highQuality,
                lineAlpha = animatedAlpha,
                fontSize = mainFontSize,
                lineHeight = mainLineHeight,
                letterSpacing = mainLetterSpacing,
                fontWeight = mainFontWeight,
                alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                unsungAlpha = if (isStandaloneBg) metrics.subUnsungAlpha else 0.44f,
                modifier = contentWidthMod,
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
                modifier = contentWidthMod,
            )
        }

        if (line.backgroundText.isNotEmpty()) {
            // Fixed reserved slot: always participates in layout so lower lines NEVER jump up/down.
            // Pure GPU alpha fade with edge-anchored transformOrigin keeps right-aligned rows flush to rail.
            Box(
                modifier = contentWidthMod
                    .padding(top = metrics.subLineGapDp.dp)
                    .graphicsLayer {
                        val subScale = 0.95f + 0.05f * subReveal
                        alpha = bgBaseAlpha * subReveal
                        scaleX = subScale
                        scaleY = subScale
                        translationY = (1f - subReveal) * (-10f * density)
                        transformOrigin = TransformOrigin(if (line.isDuetRight) 1f else 0f, 0.5f)
                    },
            ) {
                if (isWordSynced && line.backgroundWords.isNotEmpty()) {
                    // Match Desktop NowPlayingView.qml:1759-1761: stay ACTIVE during the entire
                    // reveal/exit window so lead-in frames start at unsungAlpha (0.42f) instead of
                    // flashing 1.0f white and dropping to 0.42f at bgStartMs.
                    val bgSweepState = when {
                        bgVisible || subReveal > 0.01f -> SyllableVisualState.ACTIVE
                        anchorDist < 0 -> SyllableVisualState.PAST
                        else -> SyllableVisualState.QUEUED
                    }
                    WordGroupFlow(
                        clusters = line.displayBackgroundClusters,
                        effectivePosDouble = effectivePosDouble,
                        sweepState = bgSweepState,
                        highQuality = highQuality,
                        lineAlpha = 1f,
                        fontSize = subFontSp.sp,
                        lineHeight = (subFontSp * metrics.subLineHeightRatio).sp,
                        letterSpacing = (subFontSp * metrics.subLetterSpacingRatio).sp,
                        fontWeight = FontWeight.SemiBold,
                        alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                        unsungAlpha = metrics.subUnsungAlpha,
                    )
                } else {
                    Text(
                        text = line.displayBackgroundText,
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = subFontSp.sp,
                        lineHeight = (subFontSp * metrics.subLineHeightRatio).sp,
                        letterSpacing = (subFontSp * metrics.subLetterSpacingRatio).sp,
                        textAlign = textAlign,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
