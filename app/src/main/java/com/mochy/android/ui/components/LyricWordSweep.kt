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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.lyrics.computeSyllableSweep
import com.mochy.android.ui.theme.InterFontFamily
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

// Desktop Musicapp (/home/lavi/Musicapp/qml/glass/LyricWord.qml + /home/lavi/Musicapp/shaders/lyric_sweep.frag)
// 1:1 AGSL port: 12-tap, 3-ring exterior bloom around traced glyph shapes (font-relative radii),
// feather = 0.35, exteriorMask = 1.0 - smoothstep(0.0, 0.92, a), strict premultiplied alpha.
private const val DESKTOP_BLOOM_AMOUNT = 0.95f
private const val DESKTOP_SWEEP_FEATHER = 0.35f
private const val DESKTOP_REF_FONT_PX = 38.0f

private const val DESKTOP_LYRIC_SWEEP_AGSL = """
uniform shader content;
uniform float2 itemSize;
uniform float2 uBounds;
uniform float sweep;
uniform float feather;
uniform float bloomAmount;
uniform float fontPx;
uniform float glowScale;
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
    if (bloomAmount > 0.004 && lit > 0.04 && float(samplePx.a) < 0.94) {
        float t1 = fontPx * (1.8 / 38.0) * glowScale;
        float t2 = fontPx * (3.8 / 38.0) * glowScale;
        float t3 = fontPx * (6.4 / 38.0) * glowScale;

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

        float ring3 = (
            float(content.eval(clamp(fragCoord + float2( t3,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2(-t3,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2( 0.0,  t3), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(fragCoord + float2( 0.0, -t3), float2(0.0), maxCoord)).a)
        ) * 0.25;

        float exteriorMask = 1.0 - smoothstep(0.0, 0.92, float(samplePx.a));
        bloom = (ring1 * 0.52 + ring2 * 0.30 + ring3 * 0.18) * exteriorMask * lit * clamp(bloomAmount, 0.0, 2.0) * 0.54;
    }

    float outA = clamp(textAlpha + bloom, 0.0, 1.0) * float(sungColor.a);
    return half4(sungColor.rgb * half(outA), half(outA));
}
"""

/** Explicit sweep rendering state so queued pre-mounted rows never fall through to bright sungColor. */
internal enum class SyllableVisualState {
    /** Waiting to sing (anchorDist > 0 or before word 0): forced sweep=0f, uniform unlit lineAlpha. */
    QUEUED,
    /** Currently tracing word-by-word with Desktop's exterior glyph bloom during mid-sweep. */
    ACTIVE,
    /** Already sung outgoing/past line: uniform sungColor (lineAlpha) with zero bloom. */
    PAST,
}

/**
 * Device-agnostic viewing-distance scale factor for lyric word glow:
 * 360dp compact phone -> 0.75f, 412dp phone -> ~0.777f, 600dp tablet -> 0.875f, >= 840dp -> 1.00f.
 */
internal fun computeGlowScale(windowWidthDp: Float): Float =
    0.75f + 0.25f * ((windowWidthDp - 360f) / (840f - 360f)).coerceIn(0f, 1f)

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Apple Music–style sustained-word glow gate:
 * - Short/medium words (< 650 ms) return 0f, ramping smoothly to 1f at 1100 ms.
 * - Fast polysyllables (< 110 ms per letter/digit) return 0f, ramping smoothly to 1f at 180 ms/glyph.
 * Punctuation is excluded from the glyph count so trailing commas/marks don't penalize pace.
 */
internal fun computeSustainGate(durMs: Long, wordText: String): Float {
    val durGate = smoothstep(650f, 1100f, durMs.toFloat())
    val glyphCount = wordText.count { it.isLetterOrDigit() }.coerceAtLeast(1)
    val paceGate = if (wordText.isBlank()) {
        1f
    } else {
        smoothstep(110f, 180f, durMs.toFloat() / glyphCount)
    }
    return durGate * paceGate
}

/**
 * Desktop sustainGlow curve scaled by viewing-distance [glowScale] and gated to sustained words
 * via [computeSustainGate] so qualifying notes bloom smoothly from 0 and fade back to 0.
 * Strictly 0f unless [highQuality], [sweepState] == ACTIVE, and 0.002 < [sweep] < 0.998.
 */
internal fun computeDesktopSustainGlow(
    sweepState: SyllableVisualState,
    sweep: Float,
    durationMs: Double,
    highQuality: Boolean,
    bloomAmount: Float = DESKTOP_BLOOM_AMOUNT,
    glowScale: Float = 1f,
    wordText: String = "",
): Float {
    val isMidSweep = sweepState == SyllableVisualState.ACTIVE && sweep > 0.002f && sweep < 0.998f
    if (!highQuality || !isMidSweep) return 0f
    val effBloom = bloomAmount * glowScale
    val peak = 0.65f + 0.95f * (durationMs.toFloat() / 750f).coerceIn(0.65f, 1.85f)
    val gate = computeSustainGate(durationMs.roundToLong(), wordText)
    val curve = sin(sweep.coerceIn(0f, 1f) * PI).toFloat().coerceIn(0f, 1f)
    return effBloom * peak * gate * curve
}

/**
 * 1:1 Desktop LyricWord.qml + lyric_sweep.frag renderer:
 * - QUEUED: flat uniform unlit text (0 sweep, 0 bloom).
 * - ACTIVE (mid-sweep 0.002..0.998): base dim glyph text + padded 3-ring exterior bloom AGSL pass (API 33+)
 *   or soft feathered horizontal gradient + Shadow fallback (API 26–32).
 * - ACTIVE (sung >= 0.998) / PAST: razor-sharp native white text with 0 shader/FBO overhead.
 * Horizontal baseline is strictly locked across lit and unlit glyphs (0.00 px lift).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordGroupFlow(
    clusters: List<List<WordGroup>>,
    effectivePosDouble: Double,
    sweepState: SyllableVisualState,
    highQuality: Boolean,
    lineAlpha: Float,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    letterSpacing: TextUnit,
    fontWeight: FontWeight,
    alignment: Arrangement.Horizontal,
    unsungAlpha: Float = 0.44f,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width.toFloat()
    val windowWidthDp = containerWidthPx / density.density.coerceAtLeast(0.5f)
    val glowScale = computeGlowScale(windowWidthDp)
    val fontPx = with(density) { fontSize.toPx() }.coerceAtLeast(DESKTOP_REF_FONT_PX * 0.5f)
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        for (syllable in group.syllables) {
                            val durMs = (syllable.endMs - syllable.startMs).coerceAtLeast(60L).toDouble()
                            val sweep = computeSyllableSweep(
                                sweepAllowed = sweepState == SyllableVisualState.ACTIVE,
                                effectiveMs = effectivePosDouble,
                                startMs = syllable.startMs,
                                endMs = syllable.endMs,
                            )
                            DesktopSweepSyllable(
                                text = syllable.text,
                                baseStyle = baseStyle,
                                sweep = sweep,
                                durationMs = durMs,
                                sweepState = sweepState,
                                highQuality = highQuality,
                                fontPx = fontPx,
                                glowScale = glowScale,
                                lineAlpha = lineAlpha,
                                unsungAlpha = unsungAlpha,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopSweepSyllable(
    text: String,
    baseStyle: TextStyle,
    sweep: Float,
    durationMs: Double,
    sweepState: SyllableVisualState,
    highQuality: Boolean,
    fontPx: Float,
    glowScale: Float,
    lineAlpha: Float,
    unsungAlpha: Float,
) {
    // Queued pre-mounted rows render flat at uniform unlit lineAlpha with zero sweep and zero bloom,
    // while recording layout bounds so mid-sweep overlay never flashes on frame 0.
    var textWidthPx by remember(text, fontPx) { mutableFloatStateOf(0f) }
    var textHeightPx by remember(text, fontPx) { mutableFloatStateOf(0f) }

    if (sweepState == SyllableVisualState.QUEUED || sweepState == SyllableVisualState.PAST || sweep >= 0.998f) {
        val solidColor = remember(lineAlpha) { Color.White.copy(alpha = lineAlpha) }
        Text(
            text = text,
            style = baseStyle,
            color = solidColor,
            modifier = Modifier.onSizeChanged {
                if (it.width > 0) textWidthPx = it.width.toFloat()
                if (it.height > 0) textHeightPx = it.height.toFloat()
            },
        )
        return
    }

    // Keep unsungAlpha monotonic across lineAlpha ramp-in so frame 0 of activation never dips dimmer.
    val effUnsungAlpha = maxOf(unsungAlpha * lineAlpha, minOf(lineAlpha, unsungAlpha))
    if (sweep <= 0.002f) {
        val unsungColor = remember(effUnsungAlpha) { Color.White.copy(alpha = effUnsungAlpha) }
        Text(
            text = text,
            style = baseStyle,
            color = unsungColor,
            modifier = Modifier.onSizeChanged {
                if (it.width > 0) textWidthPx = it.width.toFloat()
                if (it.height > 0) textHeightPx = it.height.toFloat()
            },
        )
        return
    }

    val sustainGlow = computeDesktopSustainGlow(
        sweepState = sweepState,
        sweep = sweep,
        durationMs = durationMs,
        highQuality = highQuality,
        glowScale = glowScale,
        wordText = text,
    )

    // Use the padded AGSL 12-tap bloom RenderEffect only when sustainGlow > 0.004f.
    // Short/fast words use a lightweight single-pass feathered horizontal gradient sweep with
    // zero offscreen RenderEffect/layer allocation so their fill sweep stays smooth at lower cost.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sustainGlow > 0.004f) {
        // Desktop LyricWord.qml:19-20 proportional padding (18/38 horizontal, 14/38 vertical).
        val padHInt = (fontPx * (18f / DESKTOP_REF_FONT_PX)).roundToInt().coerceAtLeast(8)
        val padVInt = (fontPx * (14f / DESKTOP_REF_FONT_PX)).roundToInt().coerceAtLeast(6)
        val padHDp = with(LocalDensity.current) { padHInt.toDp() }
        val padVDp = with(LocalDensity.current) { padVInt.toDp() }
        val shader = remember { RuntimeShader(DESKTOP_LYRIC_SWEEP_AGSL) }
        val unsungColor = remember(effUnsungAlpha) { Color.White.copy(alpha = effUnsungAlpha) }
        val sungColor = remember(lineAlpha) { Color.White.copy(alpha = lineAlpha) }

        Box(
            modifier = Modifier.onSizeChanged {
                if (it.width > 0) textWidthPx = it.width.toFloat()
                if (it.height > 0) textHeightPx = it.height.toFloat()
            },
        ) {
            Text(
                text = text,
                style = baseStyle,
                color = unsungColor,
            )
            if (textWidthPx > 0f && textHeightPx > 0f) {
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
                            shader.setFloatUniform("feather", DESKTOP_SWEEP_FEATHER)
                            shader.setFloatUniform("bloomAmount", sustainGlow)
                            shader.setFloatUniform("fontPx", fontPx)
                            shader.setFloatUniform("glowScale", glowScale)
                            shader.setFloatUniform("sungColor", 1f, 1f, 1f, lineAlpha)
                            renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
                                .asComposeRenderEffect()
                        }
                        .padding(horizontal = padHDp, vertical = padVDp),
                ) {
                    Text(
                        text = text,
                        style = baseStyle,
                        color = sungColor,
                    )
                }
            }
        }
    } else {
        // Lightweight sweep-only pass (API 33+ when sustainGlow <= 0.004f) and API 26–32 fallback.
        val unsungColor = remember(effUnsungAlpha) { Color.White.copy(alpha = effUnsungAlpha) }
        val sungColor = remember(lineAlpha) { Color.White.copy(alpha = lineAlpha) }
        val edge = -DESKTOP_SWEEP_FEATHER + sweep * (1f + 2f * DESKTOP_SWEEP_FEATHER)
        val c0 = (edge - DESKTOP_SWEEP_FEATHER).coerceIn(0f, 0.999f)
        val c1 = (edge + DESKTOP_SWEEP_FEATHER).coerceIn(c0 + 0.001f, 1f)
        val bloomAlpha = if (sustainGlow > 0.004f) (sustainGlow * 0.27f * lineAlpha).coerceIn(0f, 0.54f) else 0f
        val softShadow = if (bloomAlpha > 0.015f) {
            Shadow(
                color = Color.White.copy(alpha = bloomAlpha),
                offset = Offset.Zero,
                blurRadius = fontPx * (6.4f / DESKTOP_REF_FONT_PX) * glowScale,
            )
        } else {
            null
        }
        Text(
            text = text,
            style = baseStyle.copy(
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0f to sungColor,
                        c0 to sungColor,
                        c1 to unsungColor,
                        1f to unsungColor,
                    ),
                ),
                shadow = softShadow,
            ),
            modifier = Modifier.onSizeChanged {
                if (it.width > 0) textWidthPx = it.width.toFloat()
                if (it.height > 0) textHeightPx = it.height.toFloat()
            },
        )
    }
}
