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
    maxLiftDp: Float,
    glassQuality: String,
    onClick: () -> Unit,
) {
    val isActive = frameState.active
    val awakening = frameState.awakening
    val highQuality = glassQuality != "reduced"

    val targetAlpha = when {
        !isSynced -> if (line.isBackground) 0.65f else 0.90f
        isActive -> if (line.isBackground) 0.84f else 1.0f
        isManualScroll -> desktopManualScrollTargetOpacity(manualDist, line.isBackground)
        else -> frameState.opacity
    }
    val rawTargetBlurDp = when {
        !isSynced || isActive -> 0f
        isManualScroll -> desktopManualScrollBlurRadius(manualDist, glassQuality)
        else -> frameState.blurDp
    }

    val animatedAlpha by animateFloatAsState(
        targetAlpha,
        tween(durationMillis = if (isActive) 220 else 280, easing = OutCubicEasing),
        label = "lAlpha",
    )
    // Quantize blur to 4 fixed discrete bands (0, 1.5, 3.0, 4.5 dp) directly on target value
    // so Mali-G57 caches RenderEffects instead of regenerating blur kernels every frame during transitions.
    val steppedBlurDp = when {
        !isSynced || isActive -> 0.dp
        rawTargetBlurDp < 0.75f -> 0.dp
        rawTargetBlurDp < 2.25f -> 1.5.dp
        rawTargetBlurDp < 3.75f -> 3.0.dp
        else -> 4.5.dp
    }

    // Exact desktop scale (0.96 + 0.08 * awakening -> 1.04) with 520 ms GlideEasing + activeLiftEnvelope (420 ms InOutCubic).
    val targetScaleBase = if (isActive) 1.04f else (0.96f + 0.08f * awakening)
    val animatedScaleBase by animateFloatAsState(targetScaleBase, tween(520, easing = GlideEasing), label = "lScale")
    val activeLiftEnvelope by animateFloatAsState(if (isActive) 1f else 0f, tween(420, easing = InOutCubicEasing), label = "liftEnv")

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
    // Match Desktop LyricWord.qml typography (Font.Bold / 700, -0.015 tracking) uniformly across active & inactive lines.
    val subFontSp = (mainFontSp * 0.60f).coerceIn(15f, 19f)
    val mainFontSize = if (isStandaloneBg) subFontSp.sp else mainFontSp.sp
    val mainLineHeight = if (isStandaloneBg) (subFontSp * 1.15f).sp else (mainFontSp * 1.14f).sp
    val mainLetterSpacing = -((if (isStandaloneBg) subFontSp else mainFontSp) * 0.015f).sp
    val mainFontWeight = if (isStandaloneBg) FontWeight.Medium else FontWeight.Bold

    // Standalone background vocal reveal/vanish-back animation (strictly waits until 80 ms before trace starts!).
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
    // inside a fixed reserved slot -> zero list reflow pumping and zero horizontal drift on right-aligned rows!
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

    val wordGlowActive = isActive && !isManualScroll
    val liftActive = (isActive || activeLiftEnvelope > 0.005f) && !isManualScroll
    val rowAlpha = if (isStandaloneBg && isSynced && !isManualScroll) standaloneReveal else 1f
    val rowModifier = if (isStandaloneBg && isSynced && !isManualScroll) {
        baseModifier.graphicsLayer { alpha = rowAlpha }
    } else {
        baseModifier
    }

    Column(modifier = rowModifier, horizontalAlignment = horizAlign) {
        if (isWordSynced && line.words.isNotEmpty() && (isActive || activeLiftEnvelope > 0.005f) && !isManualScroll) {
            WordGroupFlow(
                clusters = line.displayWordClusters,
                effectivePosDouble = effectivePosDouble,
                activeLine = wordGlowActive,
                liftEnvelope = if (liftActive) activeLiftEnvelope else 0f,
                maxLiftDp = maxLiftDp,
                lineAlpha = animatedAlpha,
                fontSize = mainFontSize,
                lineHeight = mainLineHeight,
                letterSpacing = mainLetterSpacing,
                fontWeight = mainFontWeight,
                alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                highQuality = highQuality,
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
                        alpha = (if (isActive) 0.78f else 0.92f) * subReveal
                        transformOrigin = TransformOrigin(if (line.isDuetRight) 1f else 0f, 0.5f)
                    },
            ) {
                if (isWordSynced && line.backgroundWords.isNotEmpty()) {
                    WordGroupFlow(
                        clusters = line.displayBackgroundClusters,
                        effectivePosDouble = effectivePosDouble,
                        activeLine = wordGlowActive || subReveal > 0.01f,
                        liftEnvelope = if (liftActive) activeLiftEnvelope else 0f,
                        maxLiftDp = maxLiftDp,
                        lineAlpha = 1f,
                        fontSize = subFontSp.sp,
                        lineHeight = (subFontSp * 1.15f).sp,
                        letterSpacing = -(subFontSp * 0.015f).sp,
                        fontWeight = FontWeight.Medium,
                        alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                        highQuality = highQuality,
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
