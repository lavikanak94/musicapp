package com.mochy.android.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.ui.theme.InterFontFamily
import kotlin.math.PI
import kotlin.math.sin

// Compact 8-tap exterior bloom (inner cardinal + outer diagonal) tuned for Mali-G57 120 Hz pacing
// while keeping the exact feathered sweep & unclipped radiant halo of Desktop lyric_sweep.frag.
private const val LYRIC_SWEEP_AGSL = """
uniform shader content;
uniform float2 itemSize;
uniform float2 uBounds;
uniform float sweep;
uniform float feather;
uniform float bloomAmount;
uniform float density;
uniform half4 sungColor;

half4 main(float2 fragCoord) {
    float2 maxCoord = max(itemSize - float2(1.0), float2(1.0));
    half4 samplePx = content.eval(clamp(fragCoord, float2(0.0), maxCoord));
    float spanX = max(1.0, uBounds.y - uBounds.x);
    float localX = (fragCoord.x - uBounds.x) / spanX;

    float f = max(feather, 0.08);
    float edge = mix(-f, 1.0 + f, clamp(sweep, 0.0, 1.0));
    float lit = 1.0 - smoothstep(edge - f, edge + f, localX);

    float textAlpha = float(samplePx.a) * lit;

    float bloom = 0.0;
    if (bloomAmount > 0.001 && lit > 0.04 && float(samplePx.a) < 0.94) {
        float t1 = 2.0 * density;
        float t2 = 4.6 * density;

        float ring1 = (
            float(content.eval(clamp(fragCoord + float2( t1,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2(-t1,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2( 0.0,  t1), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2( 0.0, -t1), float2(0.0), maxCoord)).a)
        ) * 0.25;

        float ring2 = (
            float(content.eval(clamp(fragCoord + float2( t2,  t2), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2(-t2,  t2), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2( t2, -t2), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2(-t2, -t2), float2(0.0), maxCoord)).a)
        ) * 0.25;

        float exteriorMask = 1.0 - smoothstep(0.0, 0.92, float(samplePx.a));
        bloom = (ring1 * 0.62 + ring2 * 0.38) * exteriorMask * lit * clamp(bloomAmount, 0.0, 2.0) * 0.56;
    }

    float outA = clamp(textAlpha + bloom, 0.0, 1.0);
    return half4(sungColor.rgb * half(outA), half(outA));
}
"""

/** Exact port of desktop NowPlayingView.qml wordClusterRiseYAt() (-maxLiftDp cubic lift, held until line ends). */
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
 * Per-syllable horizontal sweep and radiant exterior bloom renderer.
 * - API 33+: AGSL RuntimeShader via RenderEffect.createRuntimeShaderEffect (exact lyric_sweep.frag port).
 * - API 26–32: Compose Brush.horizontalGradient + soft exterior Shadow fallback.
 * Note: zero top padding so baseline matches inactive single-Text lines pixel-for-pixel (no mid-trace shift).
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
        modifier = modifier.fillMaxWidth(),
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
                            val sustainGlow = when {
                                !highQuality || !isMidSweep -> 0f
                                else -> (0.65f + 0.95f * durScale * sinGlow).coerceIn(0f, 2.0f)
                            }

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isMidSweep) {
                                AgslSweepSyllable(
                                    text = syllable.text,
                                    baseStyle = baseStyle,
                                    sweep = sweep,
                                    bloomAmount = sustainGlow,
                                    lineAlpha = lineAlpha,
                                    unsungAlpha = unsungAlpha,
                                )
                            } else {
                                FallbackSweepSyllable(
                                    text = syllable.text,
                                    baseStyle = baseStyle,
                                    sweep = sweep,
                                    activeLine = activeLine,
                                    isMidSweep = isMidSweep,
                                    isSung = isSung,
                                    sustainGlow = sustainGlow,
                                    highQuality = highQuality,
                                    lineAlpha = lineAlpha,
                                    unsungAlpha = unsungAlpha,
                                    density = density.density,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgslSweepSyllable(
    text: String,
    baseStyle: TextStyle,
    sweep: Float,
    bloomAmount: Float,
    lineAlpha: Float,
    unsungAlpha: Float,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val density = LocalDensity.current.density
    val shader = remember(text) { RuntimeShader(LYRIC_SWEEP_AGSL) }
    var textWidthPx by remember(text) { mutableFloatStateOf(0f) }
    var textHeightPx by remember(text) { mutableFloatStateOf(0f) }
    val padHPx = 12f * density
    val padVPx = 10f * density

    Box(
        modifier = Modifier.onSizeChanged {
            if (it.width > 0) textWidthPx = it.width.toFloat()
            if (it.height > 0) textHeightPx = it.height.toFloat()
        },
    ) {
        // Constant-baseline dim unsung glyph underneath.
        Text(
            text = text,
            style = baseStyle.copy(color = Color.White.copy(alpha = unsungAlpha * lineAlpha)),
        )
        // Padded GPU RenderEffect overlay placed at (-padHPx, -padVPx) with zero layout footprint change
        // so the 3-ring exterior white bloom radiates freely outside every glyph without clipping.
        if (textWidthPx > 0f && textHeightPx > 0f) {
            val padHInt = padHPx.roundToInt()
            val padVInt = padVPx.roundToInt()
            val layerW = textWidthPx + padHInt * 2f
            val layerH = textHeightPx + padVInt * 2f
            Box(
                modifier = Modifier
                    .layout { measurable, _ ->
                        val placeable = measurable.measure(
                            Constraints.fixed(layerW.roundToInt(), layerH.roundToInt()),
                        )
                        layout(textWidthPx.roundToInt(), textHeightPx.roundToInt()) {
                            placeable.place(-padHInt, -padVInt)
                        }
                    }
                    .graphicsLayer {
                        clip = false
                        shader.setFloatUniform("itemSize", layerW, layerH)
                        shader.setFloatUniform("uBounds", padHInt.toFloat(), padHInt.toFloat() + textWidthPx)
                        shader.setFloatUniform("sweep", sweep)
                        shader.setFloatUniform("feather", 0.35f)
                        shader.setFloatUniform("bloomAmount", bloomAmount)
                        shader.setFloatUniform("density", (density * 0.62f).coerceIn(0.8f, 1.8f))
                        shader.setFloatUniform("sungColor", 1f, 1f, 1f, lineAlpha)
                        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
                            .asComposeRenderEffect()
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = text,
                    style = baseStyle.copy(color = Color.White.copy(alpha = lineAlpha)),
                )
            }
        }
    }
}

@Composable
private fun FallbackSweepSyllable(
    text: String,
    baseStyle: TextStyle,
    sweep: Float,
    activeLine: Boolean,
    isMidSweep: Boolean,
    isSung: Boolean,
    sustainGlow: Float,
    highQuality: Boolean,
    lineAlpha: Float,
    unsungAlpha: Float,
    density: Float,
) {
    val bloomAlpha = when {
        !highQuality || !activeLine -> 0f
        isMidSweep -> (sustainGlow * 0.42f * lineAlpha).coerceIn(0f, 0.85f)
        isSung -> (0.40f * lineAlpha).coerceIn(0f, 0.50f)
        else -> 0f
    }
    Box {
        if (!isSung) {
            val unsungColorAlpha = if (activeLine) unsungAlpha * lineAlpha else lineAlpha
            Text(
                text = text,
                style = baseStyle.copy(color = Color.White.copy(alpha = unsungColorAlpha)),
            )
        }
        if (isMidSweep) {
            val f = 0.35f
            val edge = -f + sweep * (1f + 2f * f)
            val c0 = (edge - f).coerceIn(0f, 1f)
            val c1 = (edge + f).coerceIn(0f, 1f)
            Text(
                text = text,
                style = baseStyle.copy(
                    brush = Brush.horizontalGradient(
                        0f to Color.White.copy(alpha = lineAlpha),
                        c0 to Color.White.copy(alpha = lineAlpha),
                        c1 to Color.Transparent,
                        1f to Color.Transparent,
                    ),
                    shadow = if (bloomAlpha > 0.02f) {
                        Shadow(
                            color = Color.White.copy(alpha = bloomAlpha),
                            offset = Offset.Zero,
                            blurRadius = 11f * density,
                        )
                    } else null,
                ),
            )
        } else if (isSung) {
            Text(
                text = text,
                style = baseStyle.copy(
                    color = Color.White.copy(alpha = lineAlpha),
                    shadow = if (bloomAlpha > 0.02f) {
                        Shadow(
                            color = Color.White.copy(alpha = bloomAlpha * 0.72f),
                            offset = Offset.Zero,
                            blurRadius = 8.5f * density,
                        )
                    } else null,
                ),
            )
        }
    }
}
