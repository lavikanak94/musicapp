package com.mochy.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.lyrics.computeSyllableSweep
import com.mochy.android.ui.theme.InterFontFamily

/** Explicit sweep rendering state so queued pre-mounted rows never fall through to bright sungColor. */
internal enum class SyllableVisualState {
    /** Waiting to sing (anchorDist > 0 or before word 0): forced sweep=0f, uniform unlit lineAlpha. */
    QUEUED,
    /** Currently tracing word-by-word from sungColor (lineAlpha) to unsungColor. */
    ACTIVE,
    /** Already sung outgoing/past line: uniform sungColor (lineAlpha) fading out cleanly. */
    PAST,
}

/**
 * Single-pass per-syllable horizontal sweep renderer.
 * Draws each syllable once using a monotonic horizontal gradient directly from sung white to
 * unsung translucent white — zero double-drawn glyph edges, zero RuntimeShader edge clamping,
 * zero exterior glow or vertical sweep streak, and locked horizontal baseline between lit and unlit glyphs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordGroupFlow(
    clusters: List<List<WordGroup>>,
    effectivePosDouble: Double,
    sweepState: SyllableVisualState,
    lineAlpha: Float,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    letterSpacing: TextUnit,
    fontWeight: FontWeight,
    alignment: Arrangement.Horizontal,
    unsungAlpha: Float = 0.44f,
    modifier: Modifier = Modifier,
) {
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
                            val sweep = computeSyllableSweep(
                                sweepAllowed = sweepState == SyllableVisualState.ACTIVE,
                                effectiveMs = effectivePosDouble,
                                startMs = syllable.startMs,
                                endMs = syllable.endMs,
                            )
                            SweepSyllable(
                                text = syllable.text,
                                baseStyle = baseStyle,
                                sweep = sweep,
                                sweepState = sweepState,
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
private fun SweepSyllable(
    text: String,
    baseStyle: TextStyle,
    sweep: Float,
    sweepState: SyllableVisualState,
    lineAlpha: Float,
    unsungAlpha: Float,
) {
    // Queued pre-mounted rows MUST render at uniform unlit lineAlpha (identical to inactive Text)
    // and never fall through to bright sungColor.
    if (sweepState == SyllableVisualState.QUEUED || sweepState == SyllableVisualState.PAST || sweep >= 0.998f) {
        val solidColor = remember(lineAlpha) { Color.White.copy(alpha = lineAlpha) }
        Text(
            text = text,
            style = baseStyle,
            color = solidColor,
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
        )
    } else {
        val sungColor = Color.White.copy(alpha = lineAlpha)
        val unsungColor = Color.White.copy(alpha = effUnsungAlpha)
        val feather = 0.08f
        val edge = -feather + sweep * (1f + 2f * feather)
        val c0 = (edge - feather).coerceIn(0f, 0.999f)
        val c1 = (edge + feather).coerceIn(c0 + 0.001f, 1f)
        val sweepBrush = Brush.horizontalGradient(
            colorStops = arrayOf(
                0f to sungColor,
                c0 to sungColor,
                c1 to unsungColor,
                1f to unsungColor,
            ),
        )
        Text(
            text = text,
            style = baseStyle.copy(brush = sweepBrush),
        )
    }
}
