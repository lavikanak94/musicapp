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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.ui.theme.InterFontFamily
import java.text.BreakIterator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

private const val DESKTOP_BLOOM_AMOUNT = 0.95f
internal const val WHOLE_WORD_BLOOM_AMOUNT = 1.05f
private const val DESKTOP_REF_FONT_PX = 38.0f

// Target full sweep ramp width = 1.20x fontSize (~1.5-2.5 glyphs on medium/held words),
// clamped in normalized word space so short 1-2 letter words stay fluid without washing out.
internal const val SWEEP_FEATHER_HALF_FONT_RATIO = 0.60f
internal const val SWEEP_FEATHER_MIN = 0.18f
internal const val SWEEP_FEATHER_MAX = 0.46f

internal const val WORD_HOLD_THRESHOLD_MS = 750.0
internal const val WORD_HOLD_ATTACK_FRAC = 0.26f
internal const val WORD_HOLD_RELEASE_START = 0.74f

// Locked flat baseline constant kept for existing bloom/baseline unit tests.
internal const val WORD_LIFT_MAX_DP = 0f

// Covers worst-case held-word release tail (650 ms overhang + 1250 ms release = 1900 ms) plus 200 ms margin.
internal const val WORD_ELEVATION_RELEASE_TAIL_MS = 2100.0

// Dual-layer motion budget (total rest = 1.15dp, combined peak <= 2.65dp / ~1.0372x).
internal const val SUNG_REST_LIFT_DP = 1.15f
internal const val WORD_REST_LIFT_DP = 0.70f
internal const val LETTER_REST_LIFT_DP = 0.45f // 0.70 + 0.45 == 1.15
internal const val EMPHASIS_START_MS = 2000.0
internal const val EMPHASIS_FULL_MS = 2700.0
internal const val WORD_EXTRA_LIFT_DP = 0.30f // word peak = 1.00dp
internal const val LETTER_EXTRA_LIFT_DP = 1.20f // letter peak = 1.65dp, combined peak = 2.65dp
internal const val WORD_PULSE_SCALE_DELTA = 0.007f // word peak = 1.007x
internal const val LETTER_PULSE_SCALE_DELTA = 0.030f // letter peak = 1.030x, combined = 1.007 * 1.030 ~= 1.0372x
internal const val MAX_LETTER_CELLS = 20

// Trace-locked staircase rise -> hold flat until allUpMs -> unified C2 release constants:
// each letter rises smoothly (C2 cosine-tapered glide, min 950ms, bounded 2.00x/+500ms stretch,
// <= +650ms past wordEndMs) on [charStartMs, traceEndMs], holds flat until allUpMs, then all
// letters and the outer word carrier descend together in exact unison.
private const val HOLD_LETTER_MIN_TRACE_MS = 950.0
private const val HOLD_LETTER_RISE_STRETCH = 2.00
private const val HOLD_LETTER_MAX_OVERHANG_MS = 500.0
private const val HOLD_LETTER_MAX_WORD_OVERHANG_MS = 650.0
private const val HOLD_WORD_RISE_FRAC = 0.35
private const val HOLD_WORD_RISE_MIN_MS = 450.0
private const val HOLD_WORD_RISE_MAX_MS = 950.0
private const val HOLD_RELEASE_TAIL_FRAC = 0.34
private const val HOLD_RELEASE_TAIL_MIN_MS = 750.0
private const val HOLD_RELEASE_TAIL_MAX_MS = 1250.0 // worst case: +650 + 1250 = +1900 < 2100.0

// Single-pass AGSL sweep shader:
// - Kerning-safe per-letter lift & micro-scale around each glyph's box center (shared charCenterY).
// - Applies `lineAlpha` EXACTLY ONCE (never `lineAlpha^2` muddy darkening).
// - Wide feathered sweep gradient + soft 12-tap 3-ring diffused white exterior halo.
private const val WHOLE_WORD_SWEEP_AGSL = """
uniform shader content;
uniform float2 itemSize;
uniform float2 uBounds;
uniform float sweep;
uniform float feather;
uniform float bloomAmount;
uniform float fontPx;
uniform float glowScale;
uniform float unsungAlpha;
uniform float lineAlpha;
uniform int charCount;
uniform float charEnds[20];
uniform float charCenterX[20];
uniform float charCenterY;
uniform float charLiftPx[20];
uniform float charScale[20];

half4 main(float2 fragCoord) {
    float2 maxCoord = max(itemSize - float2(1.0), float2(1.0));

    float2 srcCoord = fragCoord;
    float cellMinX = -1000.0;
    float cellMaxX = 100000.0;
    if (charCount > 0) {
        float prevEnd = -1000.0;
        float cx = fragCoord.x;
        float lift = 0.0;
        float s = 1.0;
        int found = 0;
        for (int i = 0; i < 20; i++) {
            if (found == 0 && i < charCount) {
                if (fragCoord.x <= charEnds[i] || i == charCount - 1) {
                    cellMinX = (i == 0) ? -1000.0 : prevEnd;
                    cellMaxX = (i == charCount - 1) ? 100000.0 : charEnds[i];
                    cx = charCenterX[i];
                    lift = charLiftPx[i];
                    s = max(charScale[i], 0.5);
                    found = 1;
                }
                prevEnd = charEnds[i];
            }
        }
        srcCoord = float2(
            cx + (fragCoord.x - cx) / s,
            charCenterY + (fragCoord.y - charCenterY) / s + lift
        );
    }

    float baseA = 0.0;
    if (srcCoord.x >= cellMinX && srcCoord.x <= cellMaxX) {
        baseA = float(content.eval(clamp(srcCoord, float2(0.0), maxCoord)).a);
    }

    float spanX = max(1.0, uBounds.y - uBounds.x);
    float localX = (srcCoord.x - uBounds.x) / spanX;

    float f = max(feather, 0.08);
    float edge = mix(-f, 1.0 + f, clamp(sweep, 0.0, 1.0));
    float lit = (sweep >= 0.999) ? 1.0 : (1.0 - smoothstep(edge - f, edge + f, localX));

    float cov = mix(unsungAlpha, lineAlpha, lit);
    float textAlpha = baseA * cov;

    float bloom = 0.0;
    if (bloomAmount > 0.004 && lit > 0.03 && baseA < 0.94) {
        float t1 = fontPx * (2.0 / 38.0) * glowScale;
        float t2 = fontPx * (4.3 / 38.0) * glowScale;
        float t3 = fontPx * (7.2 / 38.0) * glowScale;

        float ring1 = (
            float(content.eval(clamp(srcCoord + float2( t1,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2(-t1,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2( 0.0,  t1), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2( 0.0, -t1), float2(0.0), maxCoord)).a)
        ) * 0.25;

        float ring2 = (
            float(content.eval(clamp(srcCoord + float2( t2,  t2), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2(-t2,  t2), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2( t2, -t2), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2(-t2, -t2), float2(0.0), maxCoord)).a)
        ) * 0.25;

        float ring3 = (
            float(content.eval(clamp(srcCoord + float2( t3,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2(-t3,  0.0), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2( 0.0,  t3), float2(0.0), maxCoord)).a) +
            float(content.eval(clamp(srcCoord + float2( 0.0, -t3), float2(0.0), maxCoord)).a)
        ) * 0.25;

        float exteriorMask = 1.0 - smoothstep(0.0, 0.92, baseA);
        bloom = (ring1 * 0.48 + ring2 * 0.32 + ring3 * 0.20) * exteriorMask * lit * clamp(bloomAmount, 0.0, 2.2) * 0.56 * lineAlpha;
    }

    float outA = clamp(textAlpha + bloom, 0.0, 1.0);
    return half4(half3(outA), half(outA));
}
"""

/** Explicit sweep rendering state so queued pre-mounted rows never fall through to bright sungColor. */
internal enum class SyllableVisualState {
    /** Waiting to sing (anchorDist > 0 or before word 0): forced sweep=0f, uniform unlit lineAlpha. */
    QUEUED,
    /** Currently tracing whole-word with wide feathered gradient & soft diffused exterior halo. */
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

/**
 * Font-size-proportional sweep feather half-width in normalized word coordinates (`0..1`).
 * Total ramp width is `2 * f * spanX` (~`1.20x fontSize` ≈ `1.5–2.5` glyphs on medium/held words),
 * clamped to `0.18..0.46` so short 1–2 letter words stay fluid without washing out.
 */
internal fun computeSweepFeather(spanWidthPx: Float, fontPx: Float): Float =
    ((fontPx * SWEEP_FEATHER_HALF_FONT_RATIO) / spanWidthPx.coerceAtLeast(1f))
        .coerceIn(SWEEP_FEATHER_MIN, SWEEP_FEATHER_MAX)

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** C2-continuous quintic smootherstep (zero 1st & 2nd derivatives at endpoints 0 and 1). */
private fun quinticStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * x * (x * (x * 6f - 15f) + 10f)
}

/**
 * Smooth, zero-slope entry/exit envelope driving optical halo/bloom depth:
 * - Short words (`durationMs < 750 ms`): C1-smooth `sin^2(pi * p)` (`0.5 - 0.5 * cos(2*pi*p)`).
 * - Held words (`durationMs >= 750 ms`): C2 quintic attack (`0..0.26`), flat sustained plateau
 *   (`0.26..0.74`, zero mid-hold dip), C2 quintic release (`0.74..1.0`).
 * Strictly exact `0f` at `p = 0` and `p = 1`.
 */
internal fun computeWordEnvelope(progress: Float, durationMs: Double): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0f || p >= 1f) return 0f
    return if (durationMs < WORD_HOLD_THRESHOLD_MS) {
        (0.5 - 0.5 * cos(2.0 * PI * p)).toFloat().coerceIn(0f, 1f)
    } else {
        when {
            p < WORD_HOLD_ATTACK_FRAC -> quinticStep(p / WORD_HOLD_ATTACK_FRAC)
            p <= WORD_HOLD_RELEASE_START -> 1f
            else -> quinticStep((1f - p) / WORD_HOLD_ATTACK_FRAC)
        }
    }
}

/** C2-continuous quintic smootherstep in Double precision (zero 1st & 2nd derivatives at 0 and 1). */
private fun quinticStepDouble(u: Double): Double {
    val x = u.coerceIn(0.0, 1.0)
    return x * x * x * (x * (x * 6.0 - 15.0) + 10.0)
}

internal data class WordMotion(val liftDp: Float, val scale: Float)

private fun wordEmphasisWeight(wordDurMs: Double): Double = quinticStepDouble(
    ((wordDurMs - EMPHASIS_START_MS) / (EMPHASIS_FULL_MS - EMPHASIS_START_MS)).coerceIn(0.0, 1.0),
)

private fun smoothGlideEase01(u: Double): Double = when {
    u <= 0.0 -> 0.0
    u >= 1.0 -> 1.0
    else -> {
        val r = 1.0 / 3.0
        val vMax = 1.0 / (1.0 - r) // 1.5
        when {
            u < r -> vMax * (0.5 * u - (r / (2.0 * PI)) * sin(PI * u / r))
            u <= 1.0 - r -> vMax * (u - 0.5 * r)
            else -> {
                val t = (u - (1.0 - r)) / r
                vMax * (1.0 - 1.5 * r + 0.5 * r * t + (r / (2.0 * PI)) * sin(PI * t))
            }
        }
    }
}

private fun letterTraceRiseEndMs(
    charStartMs: Double,
    charEndMs: Double,
    wordEndMs: Double,
): Double {
    val charDurMs = (charEndMs - charStartMs).coerceAtLeast(1.0)
    val stretchExtra = (charDurMs * (HOLD_LETTER_RISE_STRETCH - 1.0))
        .coerceAtMost(HOLD_LETTER_MAX_OVERHANG_MS)
    val targetDurMs = maxOf(charDurMs + stretchExtra, HOLD_LETTER_MIN_TRACE_MS)
    return minOf(
        charStartMs + targetDurMs,
        wordEndMs + HOLD_LETTER_MAX_WORD_OVERHANG_MS,
    )
}

private fun wordHoldRiseDurMs(wordDurMs: Double): Double =
    minOf(
        (wordDurMs * HOLD_WORD_RISE_FRAC).coerceIn(HOLD_WORD_RISE_MIN_MS, HOLD_WORD_RISE_MAX_MS),
        wordDurMs.coerceAtLeast(1.0),
    )

internal fun computeWordHoldReleaseEndMs(
    wordStartMs: Double,
    wordEndMs: Double,
    allUpMs: Double = wordEndMs,
): Double {
    val wordDurMs = (wordEndMs - wordStartMs).coerceAtLeast(1.0)
    val tailMs = (wordDurMs * HOLD_RELEASE_TAIL_FRAC)
        .coerceIn(HOLD_RELEASE_TAIL_MIN_MS, HOLD_RELEASE_TAIL_MAX_MS)
    return maxOf(allUpMs, wordEndMs) + tailMs
}

private fun unifiedReleaseFactor(
    posMs: Double,
    allUpMs: Double,
    releaseEndMs: Double,
): Double = when {
    posMs <= allUpMs -> 1.0
    posMs >= releaseEndMs -> 0.0
    else -> 1.0 - quinticStepDouble(
        (posMs - allUpMs) / (releaseEndMs - allUpMs).coerceAtLeast(1.0)
    )
}

private fun wordBaseRiseMs(wordDurMs: Double): Double = (wordDurMs * 1.55).coerceIn(580.0, 1650.0)
private fun letterBaseRiseMs(charDurMs: Double): Double = (charDurMs * 1.65).coerceIn(520.0, 1380.0)

internal fun computeWordLayerSettleEndMs(
    wordStartMs: Double,
    wordEndMs: Double,
    allUpMs: Double = wordEndMs,
): Double {
    val wordDurMs = (wordEndMs - wordStartMs).coerceAtLeast(1.0)
    val baseDoneMs = wordStartMs + wordBaseRiseMs(wordDurMs)
    val emphasisWeight = wordEmphasisWeight(wordDurMs)
    val holdEnd = if (emphasisWeight > 0.0) {
        computeWordHoldReleaseEndMs(wordStartMs, wordEndMs, allUpMs)
    } else {
        wordStartMs
    }
    return maxOf(wordEndMs, baseDoneMs, holdEnd)
}

/**
 * Outer word-carrier layer (rise -> hold flat until wordEndMs -> unified C2 release):
 * - Unsung (`posMs <= wordStartMs`): `(0dp, 1.000f)`.
 * - Normal (`<= 2000 ms`): one-way C2 lift `0 -> 0.70dp`, `scale = 1.000f`, parked at `0.70dp`.
 * - Held (`>= 2700 ms`, soft ramp from `2000 ms`): rises C2-smoothly in `450..950 ms` to
 *   `(1.00dp, 1.007f)`, holds flat until `allUpMs` (`wordEndMs`), then descends in exact unison
 *   with all letters over `750..1250 ms` to `(0.70dp, 1.000f)`.
 */
internal fun computeWordLayerMotion(
    posMs: Double,
    wordStartMs: Double,
    wordEndMs: Double,
    allUpMs: Double = wordEndMs,
    releaseEndMs: Double = computeWordHoldReleaseEndMs(wordStartMs, wordEndMs, allUpMs),
): WordMotion {
    if (posMs <= wordStartMs) return WordMotion(0f, 1f)
    val wordDurMs = (wordEndMs - wordStartMs).coerceAtLeast(1.0)
    val baseRiseMs = wordBaseRiseMs(wordDurMs)
    val rawBaseLift = WORD_REST_LIFT_DP * quinticStepDouble(((posMs - wordStartMs) / baseRiseMs).coerceIn(0.0, 1.0))
    val emphasisWeight = wordEmphasisWeight(wordDurMs)
    if (emphasisWeight <= 0.0) return WordMotion(rawBaseLift.toFloat(), 1f)

    val rise = quinticStepDouble(((posMs - wordStartMs) / wordHoldRiseDurMs(wordDurMs)).coerceIn(0.0, 1.0))
    val baseLift = rawBaseLift + (WORD_REST_LIFT_DP * rise - rawBaseLift) * emphasisWeight
    val release = unifiedReleaseFactor(posMs, allUpMs, releaseEndMs)
    val hold = rise * release
    return WordMotion(
        liftDp = (baseLift + WORD_EXTRA_LIFT_DP * emphasisWeight * hold).toFloat(),
        scale = (1.0 + WORD_PULSE_SCALE_DELTA * emphasisWeight * hold).toFloat(),
    )
}

/**
 * Inner per-letter trace-locked rise -> hold flat -> unified C2 release layer:
 * - Unsung (`posMs <= wordStartMs`): `(0dp, 1.000f)`.
 * - Normal (`<= 2000 ms`): staggered one-way C2 lift `0 -> 0.45dp`, `scale = 1.000f`, parked at `0.45dp`.
 * - Held (`>= 2700 ms`, soft ramp from `2000 ms`): each letter rises (both `pulse` and `baseLift`
 *   blended by `emphasisWeight`) directly over `[charStartMs, minOf(maxOf(charEndMs, charStartMs + 320), wordEndMs)]`
 *   to exact `(1.65dp, 1.030f)`, holds flat until `allUpMs` (`wordEndMs`), then ALL letters descend
 *   together in exact unison (`allUpMs..releaseEndMs`) to `(0.45dp, 1.000f)`.
 */
internal fun computeLetterLayerMotion(
    posMs: Double,
    wordStartMs: Double,
    wordEndMs: Double,
    charStartMs: Double,
    charEndMs: Double,
    allUpMs: Double = wordEndMs,
    releaseEndMs: Double = computeWordHoldReleaseEndMs(wordStartMs, wordEndMs, allUpMs),
): WordMotion {
    if (posMs <= wordStartMs) return WordMotion(0f, 1f)
    val wordDurMs = (wordEndMs - wordStartMs).coerceAtLeast(1.0)
    val charDurMs = (charEndMs - charStartMs).coerceAtLeast(1.0)
    val baseRiseMs = letterBaseRiseMs(charDurMs)
    val rawBaseLift = when {
        posMs <= charStartMs -> 0.0
        posMs < charStartMs + baseRiseMs -> LETTER_REST_LIFT_DP * quinticStepDouble((posMs - charStartMs) / baseRiseMs)
        else -> LETTER_REST_LIFT_DP.toDouble()
    }
    val emphasisWeight = wordEmphasisWeight(wordDurMs)
    if (emphasisWeight <= 0.0) return WordMotion(rawBaseLift.toFloat(), 1f)

    val traceEndMs = letterTraceRiseEndMs(charStartMs, charEndMs, wordEndMs)
    val traceDurMs = (traceEndMs - charStartMs).coerceAtLeast(1.0)
    val rise = smoothGlideEase01((posMs - charStartMs) / traceDurMs)
    val baseLift = rawBaseLift + (LETTER_REST_LIFT_DP * rise - rawBaseLift) * emphasisWeight
    val release = unifiedReleaseFactor(posMs, allUpMs, releaseEndMs)
    val hold = rise * release
    return WordMotion(
        liftDp = (baseLift + LETTER_EXTRA_LIFT_DP * emphasisWeight * hold).toFloat(),
        scale = (1.0 + LETTER_PULSE_SCALE_DELTA * emphasisWeight * hold).toFloat(),
    )
}

/**
 * Combined fallback motion (API < 33, >20-char words, unmapped layouts, and `computeWordElevationDp`):
 * uses the exact hold-then-unified-release `wordLayer` curve with combined rest (`1.15dp`),
 * extra lift (`1.50dp`, peak `2.65dp`), and combined scale (`1.007 * 1.030 ~= 1.0372x`).
 */
internal fun computeWordMotion(
    posMs: Double,
    wordStartMs: Double,
    wordEndMs: Double,
    allUpMs: Double = wordEndMs,
    releaseEndMs: Double = computeWordHoldReleaseEndMs(wordStartMs, wordEndMs, allUpMs),
): WordMotion {
    if (posMs <= wordStartMs) return WordMotion(0f, 1f)
    val wordDurMs = (wordEndMs - wordStartMs).coerceAtLeast(1.0)
    val baseRiseMs = wordBaseRiseMs(wordDurMs)
    val rawBaseLift = SUNG_REST_LIFT_DP * quinticStepDouble(((posMs - wordStartMs) / baseRiseMs).coerceIn(0.0, 1.0))
    val emphasisWeight = wordEmphasisWeight(wordDurMs)
    if (emphasisWeight <= 0.0) return WordMotion(rawBaseLift.toFloat(), 1f)

    val rise = quinticStepDouble(((posMs - wordStartMs) / wordHoldRiseDurMs(wordDurMs)).coerceIn(0.0, 1.0))
    val baseLift = rawBaseLift + (SUNG_REST_LIFT_DP * rise - rawBaseLift) * emphasisWeight
    val release = unifiedReleaseFactor(posMs, allUpMs, releaseEndMs)
    val hold = rise * release
    val combinedExtraLift = WORD_EXTRA_LIFT_DP + LETTER_EXTRA_LIFT_DP
    val combinedScaleDelta = (1.0 + WORD_PULSE_SCALE_DELTA) * (1.0 + LETTER_PULSE_SCALE_DELTA) - 1.0
    return WordMotion(
        liftDp = (baseLift + combinedExtraLift * emphasisWeight * hold).toFloat(),
        scale = (1.0 + combinedScaleDelta * emphasisWeight * hold).toFloat(),
    )
}

/** Alias delegating directly to [computeLetterLayerMotion]. */
internal fun computeLetterMotion(
    posMs: Double,
    wordStartMs: Double,
    wordEndMs: Double,
    charStartMs: Double,
    charEndMs: Double,
    allUpMs: Double = wordEndMs,
    releaseEndMs: Double = computeWordHoldReleaseEndMs(wordStartMs, wordEndMs, allUpMs),
): WordMotion = computeLetterLayerMotion(
    posMs,
    wordStartMs,
    wordEndMs,
    charStartMs,
    charEndMs,
    allUpMs,
    releaseEndMs,
)

internal class LetterCellLayout(
    val charCount: Int,
    val cellEndLocalX: FloatArray,
    val cellCenterLocalX: FloatArray,
    val centerLocalY: Float,
    val charStartMs: DoubleArray,
    val charEndMs: DoubleArray,
    val allUpMs: Double,
    val releaseEndMs: Double,
    val maxSettleEndMs: Double,
)

private fun buildLetterCellLayout(
    fullText: String,
    syllables: List<LyricWord>,
    wordStartMs: Double,
    wordEndMs: Double,
    layout: TextLayoutResult,
): LetterCellLayout? {
    if (fullText.isEmpty() || syllables.isEmpty()) return null
    val trimmedLen = fullText.trimEnd().length
    if (trimmedLen <= 0) return null

    val cellLeft = ArrayList<Float>(trimmedLen)
    val cellRight = ArrayList<Float>(trimmedLen)
    val cellTop = ArrayList<Float>(trimmedLen)
    val cellBottom = ArrayList<Float>(trimmedLen)
    val cellStart = ArrayList<Double>(trimmedLen)
    val cellEnd = ArrayList<Double>(trimmedLen)

    val iter = BreakIterator.getCharacterInstance()
    var cursor = 0
    for (syl in syllables) {
        val sylText = syl.text
        if (sylText.isEmpty()) continue
        val sylBegin = cursor
        val sylFinish = (cursor + sylText.length).coerceAtMost(trimmedLen)
        cursor = (cursor + sylText.length).coerceAtMost(fullText.length)
        if (sylBegin >= sylFinish) continue

        val slice = fullText.substring(sylBegin, sylFinish)
        iter.setText(slice)
        val gStarts = ArrayList<Int>(slice.length)
        val gEnds = ArrayList<Int>(slice.length)
        var start = iter.first()
        var end = iter.next()
        while (end != BreakIterator.DONE) {
            gStarts.add(sylBegin + start)
            gEnds.add(sylBegin + end)
            start = end
            end = iter.next()
        }
        if (gStarts.isEmpty()) continue

        val sStartMs = syl.startMs.toDouble()
        val sEndMs = maxOf(syl.endMs.toDouble(), sStartMs + 1.0)
        val sDurMs = sEndMs - sStartMs
        val weights = DoubleArray(gStarts.size)
        var totalWeight = 0.0
        for (i in gStarts.indices) {
            val gIdx = gStarts[i]
            val box = runCatching { layout.getBoundingBox(gIdx) }.getOrNull()
            val w = if (box != null && box.right > box.left) {
                (box.right - box.left).toDouble()
            } else {
                val x0 = runCatching { layout.getHorizontalPosition(gIdx, usePrimaryDirection = true) }.getOrDefault(0f)
                val x1 = runCatching { layout.getHorizontalPosition(gEnds[i].coerceAtMost(fullText.length), usePrimaryDirection = true) }.getOrDefault(x0)
                (x1 - x0).toDouble().coerceAtLeast(1.0)
            }
            val safeW = w.coerceAtLeast(1.0)
            weights[i] = safeW
            totalWeight += safeW
        }
        if (totalWeight <= 0.0) continue

        var tCursor = sStartMs
        for (i in gStarts.indices) {
            val gIdx = gStarts[i]
            val gDur = sDurMs * (weights[i] / totalWeight)
            val tNext = if (i == gStarts.lastIndex) sEndMs else (tCursor + gDur)
            val box = runCatching { layout.getBoundingBox(gIdx) }.getOrNull()
            val left: Float
            val right: Float
            val top: Float
            val bottom: Float
            if (box != null && box.right > box.left && box.bottom > box.top) {
                left = box.left
                right = box.right
                top = box.top
                bottom = box.bottom
            } else {
                val x0 = runCatching { layout.getHorizontalPosition(gIdx, usePrimaryDirection = true) }.getOrDefault(0f)
                val x1 = runCatching { layout.getHorizontalPosition(gEnds[i].coerceAtMost(fullText.length), usePrimaryDirection = true) }.getOrDefault(x0 + 1f)
                left = minOf(x0, x1)
                right = maxOf(x0, x1).coerceAtLeast(left + 1f)
                top = 0f
                bottom = layout.size.height.toFloat().coerceAtLeast(1f)
            }
            cellLeft.add(left)
            cellRight.add(right)
            cellTop.add(top)
            cellBottom.add(bottom)
            cellStart.add(tCursor)
            cellEnd.add(maxOf(tNext, tCursor + 1.0))
            tCursor = tNext
        }
    }

    val n = cellLeft.size
    if (n <= 0 || n > MAX_LETTER_CELLS) return null

    val ends = FloatArray(n)
    val centers = FloatArray(n)
    val startsMs = DoubleArray(n)
    val endsMs = DoubleArray(n)
    var minTop = Float.POSITIVE_INFINITY
    var maxBot = Float.NEGATIVE_INFINITY
    var prevEnd = Float.NEGATIVE_INFINITY
    val wordDurMs = (wordEndMs - wordStartMs).coerceAtLeast(1.0)
    val hasEmphasis = wordEmphasisWeight(wordDurMs) > 0.0
    var maxCharTraceEndMs = wordEndMs
    if (hasEmphasis) {
        for (i in 0 until n) {
            val traceEnd = letterTraceRiseEndMs(cellStart[i], cellEnd[i], wordEndMs)
            if (traceEnd > maxCharTraceEndMs) maxCharTraceEndMs = traceEnd
        }
    }
    val allUpMs = if (hasEmphasis) maxOf(wordEndMs, maxCharTraceEndMs) else wordEndMs
    val releaseEndMs = if (hasEmphasis) {
        computeWordHoldReleaseEndMs(wordStartMs, wordEndMs, allUpMs)
    } else {
        wordStartMs
    }
    var maxSettle = computeWordLayerSettleEndMs(wordStartMs, wordEndMs, allUpMs)

    for (i in 0 until n) {
        centers[i] = 0.5f * (cellLeft[i] + cellRight[i])
        if (i < n - 1) {
            val mid = 0.5f * (cellRight[i] + cellLeft[i + 1])
            val safeMid = if (prevEnd.isFinite()) maxOf(mid, prevEnd + 0.5f) else mid
            ends[i] = safeMid
            prevEnd = safeMid
        } else {
            ends[i] = Float.POSITIVE_INFINITY
        }
        if (cellTop[i] < minTop) minTop = cellTop[i]
        if (cellBottom[i] > maxBot) maxBot = cellBottom[i]
        val cStart = cellStart[i]
        val cEnd = cellEnd[i]
        startsMs[i] = cStart
        endsMs[i] = cEnd
        val cDur = (cEnd - cStart).coerceAtLeast(1.0)
        val cBaseEnd = cStart + letterBaseRiseMs(cDur)
        maxSettle = maxOf(maxSettle, cBaseEnd, if (hasEmphasis) releaseEndMs else 0.0)
    }
    val centerY = if (minTop.isFinite() && maxBot.isFinite() && maxBot > minTop) {
        0.5f * (minTop + maxBot)
    } else {
        layout.size.height * 0.5f
    }
    return LetterCellLayout(
        charCount = n,
        cellEndLocalX = ends,
        cellCenterLocalX = centers,
        centerLocalY = centerY,
        charStartMs = startsMs,
        charEndMs = endsMs,
        allUpMs = allUpMs,
        releaseEndMs = releaseEndMs,
        maxSettleEndMs = maxSettle,
    )
}

/** Convenience delegate returning vertical lift (dp) from [computeWordMotion]. */
internal fun computeWordElevationDp(
    posMs: Double,
    wordStartMs: Double,
    wordEndMs: Double,
): Float = computeWordMotion(posMs, wordStartMs, wordEndMs).liftDp

/** Locked flat baseline: zero vertical word lift / hopping across all durations and progress values. */
internal fun computeWordLiftDp(
    progress: Float,
    durationMs: Double,
    sweepAllowed: Boolean,
): Float = 0f

/**
 * Maps a [WordGroup]'s real per-syllable start/end timestamps onto normalized cumulative prefix
 * width breakpoints (`widthFractions[0]=0f <= ... <= widthFractions[n]=1f`) so multi-syllable
 * words like `"Good|bye"` sweep continuously across the full measured glyph width with zero
 * seam restart or flat equal-speed distortion.
 */
internal fun computeWholeWordSweep(
    sweepAllowed: Boolean,
    effectiveMs: Double,
    syllables: List<LyricWord>,
    widthFractions: FloatArray,
): Float {
    if (!sweepAllowed || syllables.isEmpty()) return 0f
    val firstStart = syllables.first().startMs.toDouble()
    val lastEnd = syllables.last().endMs.toDouble()
    if (effectiveMs <= firstStart) return 0f
    if (effectiveMs >= lastEnd) return 1f
    val n = syllables.size
    if (widthFractions.size != n + 1) {
        val totalDur = (lastEnd - firstStart).coerceAtLeast(1.0)
        return ((effectiveMs - firstStart) / totalDur).coerceIn(0.0, 1.0).toFloat()
    }
    for (i in 0 until n) {
        val s = syllables[i]
        val sStart = s.startMs.toDouble()
        val sEnd = maxOf(s.endMs.toDouble(), sStart + 1.0)
        if (effectiveMs < sStart) {
            return widthFractions[i].coerceIn(0f, 1f)
        }
        if (effectiveMs <= sEnd) {
            val localP = ((effectiveMs - sStart) / (sEnd - sStart)).coerceIn(0.0, 1.0).toFloat()
            val w0 = widthFractions[i]
            val w1 = widthFractions[i + 1]
            return (w0 + (w1 - w0) * localP).coerceIn(0f, 1f)
        }
    }
    return 1f
}

/**
 * Diffused white exterior halo intensity creating perceived Z-depth lift:
 * stronger & sustained on held words (`"Why"`, `"above?"`), light whisper on quick connectors
 * (`"do"`, `"the"`), fading cleanly to exact `0f` at `sweep >= 1f`.
 */
internal fun computeWholeWordBloom(
    sweepState: SyllableVisualState,
    sweep: Float,
    durationMs: Double,
    highQuality: Boolean,
    bloomAmount: Float = WHOLE_WORD_BLOOM_AMOUNT,
    glowScale: Float = 1f,
): Float {
    if (!highQuality || sweepState != SyllableVisualState.ACTIVE || sweep <= 0f || sweep >= 1f) {
        return 0f
    }
    val env = computeWordEnvelope(sweep, durationMs)
    if (env <= 0.002f) return 0f
    val durNorm = (durationMs.toFloat() / WORD_HOLD_THRESHOLD_MS.toFloat()).coerceIn(0f, 1.4f)
    val durWeight = (0.24f + 1.06f * durNorm).coerceIn(0.24f, 1.72f)
    return bloomAmount * glowScale * durWeight * env
}

/** Sustained-word glow gate kept for pure unit-test compatibility. */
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

private data class ShaderUniformState(
    val w: Int,
    val h: Int,
    val padH: Int,
    val padV: Int,
    val sweepQ: Int,
    val featherQ: Int,
    val bloomQ: Int,
    val alphaQ: Int,
    val unsungQ: Int,
    val fontQ: Int,
    val glowQ: Int,
    val charCount: Int,
    val letterMotionHash: Int,
)

private class CachedShaderEffect {
    var key: ShaderUniformState? = null
    var effect: androidx.compose.ui.graphics.RenderEffect? = null
}

private class LetterShaderUniformBuffers {
    val ends = FloatArray(MAX_LETTER_CELLS)
    val centerX = FloatArray(MAX_LETTER_CELLS)
    val liftPx = FloatArray(MAX_LETTER_CELLS)
    val scale = FloatArray(MAX_LETTER_CELLS)
}

private data class FallbackStyleKey(
    val sweepQ: Int,
    val featherQ: Int,
    val bloomQ: Int,
    val alphaQ: Int,
    val unsungQ: Int,
)

private class CachedFallbackStyle {
    var key: FallbackStyleKey? = null
    var style: TextStyle? = null
}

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
    unsungAlpha: Float = 0.40f,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width.toFloat()
    val windowWidthDp = containerWidthPx / density.density.coerceAtLeast(0.5f)
    val glowScale = computeGlowScale(windowWidthDp)
    val fontPx = with(density) { fontSize.toPx() }.coerceAtLeast(DESKTOP_REF_FONT_PX * 0.5f)
    val textMeasurer = rememberTextMeasurer()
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
                    val fullText = remember(group) { group.syllables.joinToString("") { it.text } }
                    val groupStartMs = group.syllables.firstOrNull()?.startMs?.toDouble() ?: 0.0
                    val groupEndMs = maxOf(
                        group.syllables.lastOrNull()?.endMs?.toDouble() ?: (groupStartMs + 1.0),
                        groupStartMs + 1.0,
                    )
                    val groupDurationMs = (groupEndMs - groupStartMs).coerceAtLeast(60.0)
                    val measuredGroup = remember(fullText, group.syllables, groupStartMs, groupEndMs, baseStyle) {
                        val n = group.syllables.size
                        val widths = FloatArray(n + 1)
                        val textLayout = if (fullText.isNotEmpty() && group.syllables.isNotEmpty()) {
                            runCatching { textMeasurer.measure(fullText, style = baseStyle) }.getOrNull()
                        } else {
                            null
                        }
                        if (n <= 1 || fullText.isEmpty() || textLayout == null) {
                            widths[0] = 0f
                            widths[widths.lastIndex] = 1f
                        } else {
                            val trimmedEnd = fullText.trimEnd().length.coerceIn(1, fullText.length)
                            val maxX = runCatching {
                                textLayout.getHorizontalPosition(trimmedEnd, usePrimaryDirection = true)
                            }.getOrDefault(textLayout.size.width.toFloat()).coerceAtLeast(1f)
                            var cursor = 0
                            var lastFrac = 0f
                            widths[0] = 0f
                            for (i in 0 until n) {
                                cursor = (cursor + group.syllables[i].text.length).coerceAtMost(fullText.length)
                                val posIdx = cursor.coerceAtMost(trimmedEnd)
                                val x = runCatching {
                                    textLayout.getHorizontalPosition(posIdx, usePrimaryDirection = true)
                                }.getOrDefault(maxX)
                                val frac = (x / maxX).coerceIn(lastFrac, 1f)
                                widths[i + 1] = frac
                                lastFrac = frac
                            }
                            widths[n] = 1f
                        }
                        val letterLayout = if (textLayout != null) {
                            buildLetterCellLayout(
                                fullText = fullText,
                                syllables = group.syllables,
                                wordStartMs = groupStartMs,
                                wordEndMs = groupEndMs,
                                layout = textLayout,
                            )
                        } else {
                            null
                        }
                        widths to letterLayout
                    }
                    val widthFractions = measuredGroup.first
                    val letterLayout = measuredGroup.second
                    val sweepAllowed = sweepState == SyllableVisualState.ACTIVE
                    val sweep = computeWholeWordSweep(
                        sweepAllowed = sweepAllowed,
                        effectiveMs = effectivePosDouble,
                        syllables = group.syllables,
                        widthFractions = widthFractions,
                    )
                    val motion = when {
                        group.syllables.isEmpty() || sweepState == SyllableVisualState.QUEUED -> WordMotion(0f, 1f)
                        sweepState == SyllableVisualState.PAST && effectivePosDouble <= 0.0 -> WordMotion(SUNG_REST_LIFT_DP, 1f)
                        else -> computeWordMotion(
                            posMs = effectivePosDouble,
                            wordStartMs = groupStartMs,
                            wordEndMs = groupEndMs,
                        )
                    }
                    WholeWordSweepUnit(
                        text = fullText,
                        baseStyle = baseStyle,
                        sweep = sweep,
                        durationMs = groupDurationMs,
                        wordStartMs = groupStartMs,
                        wordEndMs = groupEndMs,
                        effectivePosDouble = effectivePosDouble,
                        letterLayout = letterLayout,
                        motion = motion,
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

@Composable
private fun WholeWordSweepUnit(
    text: String,
    baseStyle: TextStyle,
    sweep: Float,
    durationMs: Double,
    wordStartMs: Double,
    wordEndMs: Double,
    effectivePosDouble: Double,
    letterLayout: LetterCellLayout?,
    motion: WordMotion,
    sweepState: SyllableVisualState,
    highQuality: Boolean,
    fontPx: Float,
    glowScale: Float,
    lineAlpha: Float,
    unsungAlpha: Float,
) {
    var textWidthPx by remember(text, fontPx) { mutableFloatStateOf(0f) }
    var textHeightPx by remember(text, fontPx) { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val elevationPx = with(density) { motion.liftDp.dp.toPx() }
    val elevationModifier = Modifier.graphicsLayer {
        translationY = -elevationPx
        clip = false
        scaleX = motion.scale
        scaleY = motion.scale
        transformOrigin = TransformOrigin.Center
    }

    val canUsePerLetter = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        letterLayout != null &&
        letterLayout.charCount in 1..MAX_LETTER_CELLS &&
        textWidthPx > 0f &&
        textHeightPx > 0f
    val letterStillSettling = canUsePerLetter &&
        sweepState != SyllableVisualState.QUEUED &&
        effectivePosDouble > wordStartMs &&
        effectivePosDouble < letterLayout!!.maxSettleEndMs

    val isDone = sweepState == SyllableVisualState.QUEUED ||
        (sweepState == SyllableVisualState.PAST && !letterStillSettling) ||
        (sweep >= 1f && !letterStillSettling)
    if (isDone) {
        val solidColor = remember(lineAlpha) { Color.White.copy(alpha = lineAlpha) }
        val parkedMotion = if (sweepState == SyllableVisualState.PAST) {
            Modifier.graphicsLayer {
                translationY = -with(density) { SUNG_REST_LIFT_DP.dp.toPx() }
                clip = false
                scaleX = 1f
                scaleY = 1f
                transformOrigin = TransformOrigin.Center
            }
        } else {
            elevationModifier
        }
        Text(
            text = text,
            style = baseStyle,
            color = solidColor,
            modifier = parkedMotion.onSizeChanged {
                if (it.width > 0) textWidthPx = it.width.toFloat()
                if (it.height > 0) textHeightPx = it.height.toFloat()
            },
        )
        return
    }

    val effectiveSweep = if (sweepState == SyllableVisualState.PAST) 1f else sweep
    // Keep unsungAlpha monotonic across lineAlpha ramp-in so activation frame 0 never dips dimmer.
    val effUnsungAlpha = maxOf(unsungAlpha * lineAlpha, minOf(lineAlpha, unsungAlpha))
    if (effectiveSweep <= 0f) {
        val unsungColor = remember(effUnsungAlpha) { Color.White.copy(alpha = effUnsungAlpha) }
        Text(
            text = text,
            style = baseStyle,
            color = unsungColor,
            modifier = elevationModifier.onSizeChanged {
                if (it.width > 0) textWidthPx = it.width.toFloat()
                if (it.height > 0) textHeightPx = it.height.toFloat()
            },
        )
        return
    }

    val feather = computeSweepFeather(textWidthPx, fontPx)
    val wordBloom = if (sweepState == SyllableVisualState.PAST) {
        0f
    } else {
        computeWholeWordBloom(
            sweepState = sweepState,
            sweep = effectiveSweep,
            durationMs = durationMs,
            highQuality = highQuality,
            glowScale = glowScale,
        )
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Generous halo margin (~3x outer ring tap radius) so soft diffused bloom never clips.
        val padHInt = (fontPx * (22f / DESKTOP_REF_FONT_PX)).roundToInt().coerceAtLeast(10)
        val padVInt = (fontPx * (18f / DESKTOP_REF_FONT_PX)).roundToInt().coerceAtLeast(8)
        val padHDp = with(density) { padHInt.toDp() }
        val padVDp = with(density) { padVInt.toDp() }
        val effectCache = remember(text, fontPx) { CachedShaderEffect() }
        val letterBuffers = remember(text, fontPx) { LetterShaderUniformBuffers() }
        val usePerLetter = canUsePerLetter

        // Dual-layer AGSL branch: outer layer carries word motion ONLY; inner shader carries letter staircase/hold/release.
        val outerMod = if (usePerLetter) {
            val ll = letterLayout!!
            val wordLayerMotion = computeWordLayerMotion(
                posMs = effectivePosDouble,
                wordStartMs = wordStartMs,
                wordEndMs = wordEndMs,
                allUpMs = ll.allUpMs,
                releaseEndMs = ll.releaseEndMs,
            )
            val wordLiftPx = with(density) { wordLayerMotion.liftDp.dp.toPx() }
            Modifier.graphicsLayer {
                translationY = -wordLiftPx
                scaleX = wordLayerMotion.scale
                scaleY = wordLayerMotion.scale
                transformOrigin = TransformOrigin.Center
                clip = false
            }
        } else {
            elevationModifier
        }

        Box(
            modifier = outerMod
                .onSizeChanged {
                    if (it.width > 0) textWidthPx = it.width.toFloat()
                    if (it.height > 0) textHeightPx = it.height.toFloat()
                },
        ) {
            if (textWidthPx > 0f && textHeightPx > 0f) {
                val layerW = textWidthPx + padHInt * 2f
                val layerH = textHeightPx + padVInt * 2f
                val activeCharCount = if (usePerLetter) letterLayout!!.charCount else 0
                var letterMotionHash = 0
                val layerCenterY = if (usePerLetter) padVInt + letterLayout!!.centerLocalY else layerH * 0.5f
                if (usePerLetter) {
                    val ll = letterLayout!!
                    val dpScale = density.density
                    var h = activeCharCount
                    for (i in 0 until activeCharCount) {
                        val endVal = ll.cellEndLocalX[i]
                        letterBuffers.ends[i] = if (endVal.isFinite()) padHInt + endVal else layerW + padHInt
                        letterBuffers.centerX[i] = padHInt + ll.cellCenterLocalX[i]
                        val lm = computeLetterLayerMotion(
                            posMs = effectivePosDouble,
                            wordStartMs = wordStartMs,
                            wordEndMs = wordEndMs,
                            charStartMs = ll.charStartMs[i],
                            charEndMs = ll.charEndMs[i],
                            allUpMs = ll.allUpMs,
                            releaseEndMs = ll.releaseEndMs,
                        )
                        val liftPx = lm.liftDp * dpScale
                        letterBuffers.liftPx[i] = liftPx
                        letterBuffers.scale[i] = lm.scale
                        val liftQ = (liftPx * 32f).roundToInt() // 0.03125 px step
                        val scaleQ = (lm.scale * 4096f).roundToInt() // 1/4096 step
                        h = 31 * h + liftQ
                        h = 31 * h + scaleQ
                    }
                    letterMotionHash = h
                }
                val uniformKey = ShaderUniformState(
                    w = layerW.roundToInt(),
                    h = layerH.roundToInt(),
                    padH = padHInt,
                    padV = padVInt,
                    sweepQ = (effectiveSweep * 2048f).roundToInt(),
                    featherQ = (feather * 512f).roundToInt(),
                    bloomQ = (wordBloom * 512f).roundToInt(),
                    alphaQ = (lineAlpha * 2048f).roundToInt(),
                    unsungQ = (effUnsungAlpha * 2048f).roundToInt(),
                    fontQ = (fontPx * 16f).roundToInt(),
                    glowQ = (glowScale * 256f).roundToInt(),
                    charCount = activeCharCount,
                    letterMotionHash = letterMotionHash,
                )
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
                            if (effectCache.key != uniformKey || effectCache.effect == null) {
                                // Fresh RuntimeShader + RenderEffect per quantized change so HWUI never
                                // serves stale display-list uniforms.
                                val freshShader = RuntimeShader(WHOLE_WORD_SWEEP_AGSL).apply {
                                    setFloatUniform("itemSize", layerW, layerH)
                                    setFloatUniform("uBounds", padHInt.toFloat(), padHInt.toFloat() + textWidthPx)
                                    setFloatUniform("sweep", effectiveSweep)
                                    setFloatUniform("feather", feather)
                                    setFloatUniform("bloomAmount", wordBloom)
                                    setFloatUniform("fontPx", fontPx)
                                    setFloatUniform("glowScale", glowScale)
                                    setFloatUniform("unsungAlpha", effUnsungAlpha)
                                    setFloatUniform("lineAlpha", lineAlpha)
                                    setIntUniform("charCount", activeCharCount)
                                    setFloatUniform("charEnds", letterBuffers.ends)
                                    setFloatUniform("charCenterX", letterBuffers.centerX)
                                    setFloatUniform("charCenterY", layerCenterY)
                                    setFloatUniform("charLiftPx", letterBuffers.liftPx)
                                    setFloatUniform("charScale", letterBuffers.scale)
                                }
                                effectCache.key = uniformKey
                                effectCache.effect = RenderEffect.createRuntimeShaderEffect(freshShader, "content")
                                    .asComposeRenderEffect()
                            }
                            renderEffect = effectCache.effect
                        }
                        .padding(horizontal = padHDp, vertical = padVDp),
                ) {
                    // Opaque white glyphs: shader applies `lineAlpha` & `unsungAlpha` ONCE in a single pass.
                    Text(
                        text = text,
                        style = baseStyle,
                        color = Color.White,
                    )
                }
            } else {
                Text(
                    text = text,
                    style = baseStyle,
                    color = Color.White.copy(alpha = effUnsungAlpha),
                )
            }
        }
    } else {
        // API < 33 fallback: cached wide-feathered gradient + diffused halo shadow, exiting at sweep >= 1f.
        val fallbackCache = remember(text, baseStyle, fontPx, glowScale) { CachedFallbackStyle() }
        val fKey = FallbackStyleKey(
            sweepQ = (effectiveSweep * 512f).roundToInt(),
            featherQ = (feather * 256f).roundToInt(),
            bloomQ = (wordBloom * 256f).roundToInt(),
            alphaQ = (lineAlpha * 512f).roundToInt(),
            unsungQ = (effUnsungAlpha * 512f).roundToInt(),
        )
        if (fallbackCache.key != fKey || fallbackCache.style == null) {
            val unsungColor = Color.White.copy(alpha = effUnsungAlpha)
            val sungColor = Color.White.copy(alpha = lineAlpha)
            val edge = -feather + effectiveSweep * (1f + 2f * feather)
            val c0 = (edge - feather).coerceIn(0f, 0.999f)
            val c1 = (edge + feather).coerceIn(c0 + 0.001f, 1f)
            val bloomAlpha = if (wordBloom > 0.004f) (wordBloom * 0.28f * lineAlpha).coerceIn(0f, 0.56f) else 0f
            val softShadow = if (bloomAlpha > 0.015f) {
                Shadow(
                    color = Color.White.copy(alpha = bloomAlpha),
                    offset = Offset.Zero,
                    blurRadius = fontPx * (7.2f / DESKTOP_REF_FONT_PX) * glowScale,
                )
            } else {
                null
            }
            fallbackCache.key = fKey
            fallbackCache.style = baseStyle.copy(
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0f to sungColor,
                        c0 to sungColor,
                        c1 to unsungColor,
                        1f to unsungColor,
                    ),
                ),
                shadow = softShadow,
            )
        }
        Text(
            text = text,
            style = fallbackCache.style!!,
            modifier = elevationModifier
                .onSizeChanged {
                    if (it.width > 0) textWidthPx = it.width.toFloat()
                    if (it.height > 0) textHeightPx = it.height.toFloat()
                },
        )
    }
}
