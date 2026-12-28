package com.mochy.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.ui.theme.InterFontFamily
import kotlin.math.PI
import kotlin.math.sin

/** Exact port of desktop NowPlayingView.qml wordClusterRiseYAt() (-maxLiftDp cubic lift on active cluster). */
internal fun wordClusterRiseYDp(
    syllables: List<LyricWord>,
    isActiveOrTail: Boolean,
    effectivePosMs: Double,
    maxLiftDp: Float = 2.0f,
): Float {
    if (!isActiveOrTail || syllables.isEmpty()) return 0f
    val firstStart = syllables.first().startMs.toDouble()
    val lastEnd = syllables.last().endMs.toDouble()
    if (effectivePosMs <= firstStart) return 0f
    val dur = maxOf(60.0, lastEnd - firstStart)
    val p = ((effectivePosMs - firstStart) / dur).coerceIn(0.0, 1.0).toFloat()
    val inv = 1f - p
    val eased = 1f - (inv * inv * inv)
    return -maxLiftDp * eased
}

/**
 * Per-syllable horizontal sweep and dual-layer radiant glow renderer.
 * Uses Compose Brush.horizontalGradient + Shadow + clipRect (no AGSL RuntimeShader).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordGroupFlow(
    clusters: List<List<WordGroup>>,
    effectivePosDouble: Double,
    activeLine: Boolean,
    liftEnvelope: Float,
    maxLiftDp: Float,
    lineAlpha: Float,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    letterSpacing: TextUnit,
    fontWeight: FontWeight,
    alignment: Arrangement.Horizontal,
    highQuality: Boolean,
    unsungAlpha: Float = 0.44f,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val padPx = remember(density) { with(density) { 20.dp.toPx() } }
    val featherPx = remember(density) { with(density) { 12.dp.toPx() } }

    val baseStyle = remember(fontSize, lineHeight, letterSpacing, fontWeight) {
        TextStyle(
            fontFamily = InterFontFamily,
            fontWeight = fontWeight,
            fontSize = fontSize,
            lineHeight = lineHeight,
            letterSpacing = letterSpacing,
            color = Color.White,
        )
    }

    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = alignment,
    ) {
        for (cluster in clusters) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (group in cluster) {
                    val clusterRiseDp = wordClusterRiseYDp(
                        syllables = group.syllables,
                        isActiveOrTail = liftEnvelope > 0.005f,
                        effectivePosMs = effectivePosDouble,
                        maxLiftDp = maxLiftDp,
                    ) * liftEnvelope
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.graphicsLayer { translationY = clusterRiseDp * density.density },
                    ) {
                        for (syllable in group.syllables) {
                            val durMs = (syllable.endMs - syllable.startMs).coerceAtLeast(1L).toDouble()
                            val sweep = ((effectivePosDouble - syllable.startMs.toDouble()) / durMs).coerceIn(0.0, 1.0).toFloat()
                            val isMidSweep = activeLine && sweep > 0.002f && sweep < 0.998f
                            val isSung = activeLine && sweep >= 0.998f
                            val durScale = (durMs.toFloat() / 750f).coerceIn(0.65f, 1.85f)
                            val sinGlow = sin(sweep * PI).toFloat().coerceIn(0f, 1f)
                            val bloomAlpha = when {
                                !highQuality || !activeLine -> 0f
                                isMidSweep -> ((0.58f + 0.42f * durScale * sinGlow) * lineAlpha).coerceIn(0f, 1.0f)
                                isSung -> (0.48f * lineAlpha).coerceIn(0f, 0.58f)
                                else -> 0f
                            }
                            val innerBlurPx = (if (isMidSweep) 6.2f else 5.2f) * density.density
                            val outerBlurPx = (if (isMidSweep) 14.5f else 11.5f) * density.density

                            Box {
                                if (!isSung) {
                                    val unsungColorAlpha = if (activeLine) unsungAlpha * lineAlpha else lineAlpha
                                    Text(
                                        text = syllable.text,
                                        style = baseStyle.copy(color = Color.White.copy(alpha = unsungColorAlpha)),
                                    )
                                }

                                if (bloomAlpha > 0.01f) {
                                    val glowModifier = Modifier.drawWithContent {
                                        val rightEdge = if (isSung) {
                                            size.width + padPx
                                        } else {
                                            (size.width * sweep + featherPx).coerceAtMost(size.width + padPx)
                                        }
                                        clipRect(
                                            left = -padPx,
                                            top = -padPx,
                                            right = rightEdge,
                                            bottom = size.height + padPx,
                                        ) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                                    // Wide soft ambient halo
                                    Text(
                                        text = syllable.text,
                                        style = baseStyle.copy(
                                            color = Color.White.copy(alpha = (bloomAlpha * 0.45f).coerceIn(0.10f, 0.65f)),
                                            shadow = Shadow(
                                                color = Color.White.copy(alpha = (bloomAlpha * 0.85f).coerceIn(0f, 0.95f)),
                                                offset = Offset.Zero,
                                                blurRadius = outerBlurPx,
                                            ),
                                        ),
                                        modifier = glowModifier,
                                    )
                                    // Crisp tight radiant rim right around active/held letters
                                    Text(
                                        text = syllable.text,
                                        style = baseStyle.copy(
                                            color = Color.White.copy(alpha = (bloomAlpha * 0.72f).coerceIn(0.14f, 0.92f)),
                                            shadow = Shadow(
                                                color = Color.White.copy(alpha = bloomAlpha),
                                                offset = Offset.Zero,
                                                blurRadius = innerBlurPx,
                                            ),
                                        ),
                                        modifier = glowModifier,
                                    )
                                }

                                if (isMidSweep) {
                                    val f = 0.34f
                                    val edge = -f + sweep * (1f + 2f * f)
                                    val c0 = (edge - f).coerceIn(0f, 1f)
                                    val c1 = (edge + f).coerceIn(0f, 1f)
                                    Text(
                                        text = syllable.text,
                                        style = baseStyle.copy(
                                            brush = Brush.horizontalGradient(
                                                0f to Color.White.copy(alpha = lineAlpha),
                                                c0 to Color.White.copy(alpha = lineAlpha),
                                                c1 to Color.Transparent,
                                                1f to Color.Transparent,
                                            ),
                                        ),
                                    )
                                } else if (isSung) {
                                    Text(
                                        text = syllable.text,
                                        style = baseStyle.copy(color = Color.White.copy(alpha = lineAlpha)),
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
