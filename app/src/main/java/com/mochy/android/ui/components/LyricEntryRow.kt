package com.mochy.android.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import kotlin.math.roundToInt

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
    val animatedBlurDp by animateDpAsState(
        rawTargetBlurDp.dp,
        tween(durationMillis = 360, easing = InOutCubicEasing),
        label = "lBlur",
    )
    // Quantize blur to coarse 1.5 dp bands (0, 1.5, 3.0, 4.5 dp) so Mali-G57 caches RenderEffects without frame drops.
    val steppedBlurDp = ((animatedBlurDp.value / 1.5f).roundToInt() * 1.5f).dp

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
    // Sub-lyrics ~0.60x lead font size (Inter Medium 500) vs lead Inter SemiBold (600) with desktop letterSpacing ratio.
    val subFontSp = (mainFontSp * 0.60f).coerceIn(15f, 19f)
    val mainFontSize = if (isStandaloneBg) subFontSp.sp else mainFontSp.sp
    val mainLineHeight = if (isStandaloneBg) (subFontSp * 1.15f).sp else (mainFontSp * 1.14f).sp
    val mainLetterSpacing = -((if (isStandaloneBg) subFontSp else mainFontSp) * 0.018f).sp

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

    // Attached sub-lyric strictly gated to [bgStartMs - 80, bgEndMs + 200] -> never appears early!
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
        animationSpec = tween(380, easing = InOutCubicEasing),
        label = "subReveal",
    )

    val wordGlowActive = isActive && !isManualScroll
    val liftActive = (isActive || activeLiftEnvelope > 0.005f) && !isManualScroll

    val rowBody: @Composable () -> Unit = {
        Column(modifier = baseModifier, horizontalAlignment = horizAlign) {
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
                    fontWeight = if (isStandaloneBg) FontWeight.Medium else FontWeight.SemiBold,
                    alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                    highQuality = highQuality,
                )
            } else {
                Text(
                    text = line.displayText,
                    color = Color.White.copy(alpha = animatedAlpha),
                    fontFamily = InterFontFamily,
                    fontWeight = if (isStandaloneBg) FontWeight.Medium else FontWeight.SemiBold,
                    fontSize = mainFontSize,
                    lineHeight = mainLineHeight,
                    letterSpacing = mainLetterSpacing,
                    textAlign = textAlign,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AnimatedVisibility(
                visible = line.backgroundText.isNotEmpty() && (bgVisible || subReveal > 0.01f),
                enter = fadeIn(tween(280)) + expandVertically(tween(340, easing = InOutCubicEasing), expandFrom = Alignment.Top),
                exit = fadeOut(tween(240)) + shrinkVertically(tween(340, easing = InOutCubicEasing), shrinkTowards = Alignment.Top),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp)
                        .graphicsLayer {
                            alpha = (if (isActive) 0.78f else 0.92f) * subReveal
                            val sc = 0.95f + 0.05f * subReveal
                            scaleX = sc
                            scaleY = sc
                            translationY = (1f - subReveal) * -10f * density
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
                            letterSpacing = -(subFontSp * 0.018f).sp,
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
                            letterSpacing = -(subFontSp * 0.018f).sp,
                            textAlign = textAlign,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (isStandaloneBg && isSynced && !isManualScroll) {
        AnimatedVisibility(
            visible = standaloneVisible,
            enter = fadeIn(tween(320)) + expandVertically(tween(380, easing = InOutCubicEasing), expandFrom = Alignment.Top),
            exit = fadeOut(tween(280)) + shrinkVertically(tween(380, easing = InOutCubicEasing), shrinkTowards = Alignment.Top),
        ) {
            rowBody()
        }
    } else {
        rowBody()
    }
}
