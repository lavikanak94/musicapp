package com.mochy.android.ui.components

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.lyrics.LrcParser
import com.mochy.android.lyrics.LyricLine
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.ui.theme.InterFontFamily
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Apple Music–grade word/syllable-synced lyrics renderer:
 * - Feathered left-to-right per-syllable sweep using real [startMs, endMs] timestamps
 * - Non-breaking lexical word groups (syllables never split mid-word)
 * - Active line blazing #FFFFFF, 0 px blur, subtle pop-out scale (1.03) + gentle word lift & glow
 * - Past & future lines symmetrically dimmed & blurred (RenderEffect on API 31+)
 * - Duet v2 right-alignment & tucked x-bg sub-lyrics
 * - Source pill + ±100 ms offset stepper + Refetch + songwriters credits footer
 */
@Composable
fun WordSweepLyricsPanel(
    lyrics: ParsedLyrics?,
    loading: Boolean,
    message: String,
    positionMs: Long,
    offsetMs: Long,
    onSeek: (Long) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onRefetch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val effectivePos = positionMs + offsetMs
    val activeIdx = remember(lyrics, effectivePos) { LrcParser.activeLineIndex(lyrics, effectivePos) }
    val listState = rememberLazyListState()

    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) {
            listState.animateScrollToItem(index = (activeIdx - 1).coerceAtLeast(0))
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                lyrics == null || lyrics.lines.isEmpty() -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = message.ifEmpty { "No synced lyrics found." },
                        color = Color.White.copy(alpha = 0.78f),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                    )
                    FooterPill("Retry Lyrics", onClick = onRefetch)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 64.dp, bottom = 140.dp),
                    verticalArrangement = Arrangement.spacedBy(26.dp),
                ) {
                    itemsIndexed(lyrics.lines, key = { idx, l -> "${l.startMs}_$idx" }) { idx, line ->
                        val isActive = idx == activeIdx
                        val dist = if (activeIdx >= 0) abs(idx - activeIdx) else if (idx == 0) 0 else 1
                        LyricEntryRow(
                            line = line,
                            isSynced = lyrics.isSynced,
                            isWordSynced = lyrics.isWordSynced,
                            isActive = isActive,
                            distance = dist,
                            positionMs = effectivePos,
                            onClick = { if (lyrics.isSynced) onSeek(line.startMs) },
                        )
                    }
                    if (lyrics.songWriters.isNotEmpty()) {
                        item {
                            Text(
                                text = "Written by: ${lyrics.songWriters.joinToString(", ")}",
                                color = Color.White.copy(alpha = 0.42f),
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 18.dp),
                            )
                        }
                    }
                }
            }
        }

        // Compact lyrics footer: fits cleanly on 720 px narrow phones with zero clipping.
        if (lyrics != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = buildString {
                            append(lyrics.source)
                            if (lyrics.isWordSynced) append(" • Word")
                        },
                        color = Color.White.copy(alpha = 0.90f),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                FooterPill("−") { onAdjustOffset(-100L) }
                FooterPill(if (offsetMs == 0L) "0ms" else "${if (offsetMs > 0) "+" else ""}${offsetMs}ms") {
                    onResetOffset()
                }
                FooterPill("+") { onAdjustOffset(100L) }
                FooterPill("↻", onClick = onRefetch)
            }
        }
    }
}

@Composable
private fun FooterPill(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.90f),
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricEntryRow(
    line: LyricLine,
    isSynced: Boolean,
    isWordSynced: Boolean,
    isActive: Boolean,
    distance: Int,
    positionMs: Long,
    onClick: () -> Unit,
) {
    val targetAlpha = when {
        !isSynced -> 0.88f
        isActive -> 1.0f
        distance == 1 -> 0.36f
        distance == 2 -> 0.22f
        else -> 0.13f
    }
    val targetBlur: Dp = when {
        !isSynced || isActive -> 0.dp
        distance == 1 -> 1.5.dp
        distance == 2 -> 2.8.dp
        else -> 4.2.dp
    }
    val targetScale = if (isActive) 1.03f else 0.97f

    val alpha by animateFloatAsState(targetAlpha, tween(380), label = "lAlpha")
    val blurDp by animateDpAsState(targetBlur, tween(380), label = "lBlur")
    val scale by animateFloatAsState(
        targetScale,
        spring(stiffness = Spring.StiffnessLow, dampingRatio = 0.82f),
        label = "lScale",
    )

    val horizAlign = if (line.isDuetRight) Alignment.End else Alignment.Start
    val textAlign = if (line.isDuetRight) TextAlign.End else TextAlign.Start
    val baseModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (line.isDuetRight) 1f else 0f, 0.5f)
        }
        .let { m ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurDp > 0.2.dp) m.blur(blurDp) else m
        }
        .clickable(enabled = isSynced, onClick = onClick)

    Column(modifier = baseModifier, horizontalAlignment = horizAlign) {
        if (isWordSynced && line.words.isNotEmpty() && isActive) {
            WordGroupFlow(
                groups = line.wordGroups,
                positionMs = positionMs,
                fontSize = 30.sp,
                lineHeight = 35.sp,
                alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
            )
        } else {
            Text(
                text = line.text,
                color = Color.White.copy(alpha = alpha),
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = if (isActive) 30.sp else 25.sp,
                lineHeight = if (isActive) 35.sp else 29.sp,
                letterSpacing = (-0.5).sp,
                textAlign = textAlign,
            )
        }

        // Tucked background vocal (x-bg)
        if (line.backgroundText.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            if (isActive && isWordSynced && line.backgroundWords.isNotEmpty()) {
                WordGroupFlow(
                    groups = line.backgroundWordGroups,
                    positionMs = positionMs,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                    alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                    modifier = Modifier.alpha(0.84f),
                )
            } else {
                Text(
                    text = line.backgroundText,
                    color = Color.White.copy(alpha = alpha * 0.72f),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    lineHeight = 23.sp,
                    textAlign = textAlign,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordGroupFlow(
    groups: List<WordGroup>,
    positionMs: Long,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    alignment: Arrangement.Horizontal,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = alignment,
    ) {
        for (group in groups) {
            // Non-breaking lexical word container: syllables inside one word never wrap apart!
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (syllable in group.syllables) {
                    val dur = (syllable.endMs - syllable.startMs).coerceAtLeast(1L)
                    val sweep = ((positionMs - syllable.startMs).toFloat() / dur).coerceIn(0f, 1f)
                    val isMid = sweep > 0.002f && sweep < 0.998f
                    val isSung = sweep >= 0.998f
                    val liftY = if (isMid) {
                        val env = sin(sweep * PI).toFloat()
                        -2.2f * env
                    } else if (isSung) {
                        -0.6f
                    } else {
                        0f
                    }
                    val glowRadius = if (isMid) {
                        val durScale = (dur / 650f).coerceIn(0.6f, 1.8f)
                        14f * durScale * sin(sweep * PI).toFloat()
                    } else {
                        0f
                    }

                    val textStyle = when {
                        isSung -> TextStyle(
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            letterSpacing = (-0.5).sp,
                            color = Color.White,
                        )
                        isMid -> {
                            // Smooth feathered left-to-right sweep across this exact syllable!
                            val f = 0.24f
                            val edge = -f + sweep * (1f + 2f * f)
                            val c0 = (edge - f).coerceIn(0f, 1f)
                            val c1 = (edge + f).coerceIn(0f, 1f)
                            val brush = Brush.horizontalGradient(
                                0f to Color.White,
                                c0 to Color.White,
                                c1 to Color.White.copy(alpha = 0.40f),
                                1f to Color.White.copy(alpha = 0.40f),
                            )
                            TextStyle(
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                                letterSpacing = (-0.5).sp,
                                brush = brush,
                                shadow = if (glowRadius > 1f) {
                                    Shadow(
                                        color = Color.White.copy(alpha = 0.62f),
                                        offset = Offset.Zero,
                                        blurRadius = glowRadius,
                                    )
                                } else null,
                            )
                        }
                        else -> TextStyle(
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            letterSpacing = (-0.5).sp,
                            color = Color.White.copy(alpha = 0.40f),
                        )
                    }

                    Text(
                        text = syllable.text,
                        style = textStyle,
                        modifier = Modifier.graphicsLayer {
                            translationY = liftY * density
                        },
                    )
                }
            }
        }
    }
}
