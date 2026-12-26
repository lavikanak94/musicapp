package com.mochy.android.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import com.mochy.android.lyrics.computeInterludes
import com.mochy.android.lyrics.interludeStateAt
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Exact AGSL RuntimeShader port of /home/lavi/Musicapp/shaders/lyric_sweep.frag:
 * - Feathered left-to-right sweep across tight glyph bounds [uBounds.x..uBounds.y]
 * - Razor-sharp 0 px internal core blur
 * - 3-ring radiant exterior white bloom (t1=1.8, t2=3.8, t3=6.4, weights 0.52/0.30/0.18 * 0.54)
 * - Strict premultiplied alpha output
 */
private const val LYRIC_SWEEP_AGSL = """
uniform shader content;
uniform float2 uItemSize;
uniform float2 uBounds;
uniform float uSweep;
uniform float uFeather;
uniform float uBloomAmount;
uniform float uUnsungAlpha;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uItemSize, float2(1.0));
    half4 samplePx = content.eval(fragCoord);

    float spanX = max(0.0001, uBounds.y - uBounds.x);
    float localX = (uv.x - uBounds.x) / spanX;

    float f = max(uFeather, 0.08);
    float edge = mix(-f, 1.0 + f, clamp(uSweep, 0.0, 1.0));
    float lit = 1.0 - smoothstep(edge - f, edge + f, localX);

    // Core glyph stays razor sharp: lit letters pure #FFFFFF (1.0), unsung letters translucent white.
    float baseAlpha = float(samplePx.a) * mix(uUnsungAlpha, 1.0, lit);

    float bloom = 0.0;
    if (uBloomAmount > 0.001 && lit > 0.04 && float(samplePx.a) < 0.94) {
        float2 t1 = float2(1.8, 1.8);
        float2 t2 = float2(3.8, 3.8);
        float2 t3 = float2(6.4, 6.4);

        float ring1 = 0.25 * (
            float(content.eval(fragCoord + float2( t1.x, 0.0)).a) +
            float(content.eval(fragCoord + float2(-t1.x, 0.0)).a) +
            float(content.eval(fragCoord + float2(0.0,  t1.y)).a) +
            float(content.eval(fragCoord + float2(0.0, -t1.y)).a)
        );
        float ring2 = 0.25 * (
            float(content.eval(fragCoord + float2( t2.x,  t2.y)).a) +
            float(content.eval(fragCoord + float2(-t2.x,  t2.y)).a) +
            float(content.eval(fragCoord + float2( t2.x, -t2.y)).a) +
            float(content.eval(fragCoord + float2(-t2.x, -t2.y)).a)
        );
        float ring3 = 0.25 * (
            float(content.eval(fragCoord + float2( t3.x, 0.0)).a) +
            float(content.eval(fragCoord + float2(-t3.x, 0.0)).a) +
            float(content.eval(fragCoord + float2(0.0,  t3.y)).a) +
            float(content.eval(fragCoord + float2(0.0, -t3.y)).a)
        );

        float exteriorMask = 1.0 - smoothstep(0.0, 0.92, float(samplePx.a));
        bloom = (ring1 * 0.52 + ring2 * 0.30 + ring3 * 0.18) * exteriorMask * lit * clamp(uBloomAmount, 0.0, 2.0) * 0.54;
    }

    float outA = clamp(baseAlpha + bloom, 0.0, 1.0);
    return half4(outA, outA, outA, outA);
}
"""

private val GlideEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

@Composable
fun WordSweepLyricsPanel(
    lyrics: ParsedLyrics?,
    loading: Boolean,
    message: String,
    positionMs: Long,
    offsetMs: Long,
    isPlaying: Boolean,
    highQuality: Boolean = true,
    onTapSurface: () -> Unit = {},
    onSeek: (Long) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onRefetch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val effectivePos = positionMs + offsetMs
    val rawActiveIdx = remember(lyrics, effectivePos) { LrcParser.activeLineIndex(lyrics, effectivePos) }

    // Monotonic forward scroll anchor (prevents backward jumps on overlapping/duplicate lines unless user seeks back).
    var anchorIdx by remember(lyrics) { mutableIntStateOf(-1) }
    var lastPosMs by remember(lyrics) { mutableLongStateOf(0L) }
    LaunchedEffect(rawActiveIdx, effectivePos) {
        val soughtBackward = effectivePos + 1500L < lastPosMs
        lastPosMs = effectivePos
        if (soughtBackward || anchorIdx < 0 || rawActiveIdx > anchorIdx) {
            anchorIdx = rawActiveIdx
        } else if (rawActiveIdx < 0 && effectivePos < 3000L) {
            anchorIdx = -1
        }
    }

    val listState = rememberLazyListState()
    var viewportHeightPx by remember { mutableIntStateOf(600) }
    var autoFollow by remember { mutableStateOf(true) }
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }
    val density = LocalDensity.current

    // ONLY real touch input disables autoFollow — programmatic animateScrollBy MUST NEVER flip autoFollow off!
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    val userScrollWatcher = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    autoFollow = false
                    lastUserScrollMs = System.currentTimeMillis()
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(isDragged) {
        if (isDragged) {
            autoFollow = false
            lastUserScrollMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(autoFollow, lastUserScrollMs, isDragged) {
        if (!autoFollow && !isDragged && lastUserScrollMs > 0L) {
            delay(3_200L)
            if (System.currentTimeMillis() - lastUserScrollMs >= 3_100L) {
                autoFollow = true
            }
        }
    }

    val manualCenterIdx by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val targetY = info.viewportStartOffset + ((info.viewportEndOffset - info.viewportStartOffset) * 0.34f)
            info.visibleItemsInfo.minByOrNull { abs((it.offset + it.size * 0.5f) - targetY) }?.index ?: anchorIdx
        }
    }

    // Active line anchored ~34% down from top, with desktop's silky ~760 ms glide!
    LaunchedEffect(anchorIdx, autoFollow, viewportHeightPx) {
        if (!autoFollow || lyrics == null || !lyrics.isSynced || anchorIdx < 0 || viewportHeightPx <= 0) return@LaunchedEffect
        val info = listState.layoutInfo
        val targetOffset = (viewportHeightPx * 0.34f).roundToInt()
        val visible = info.visibleItemsInfo.firstOrNull { it.index == anchorIdx }
        if (visible != null) {
            val delta = (visible.offset - targetOffset).toFloat()
            if (abs(delta) > 6f) {
                listState.animateScrollBy(delta, animationSpec = tween(durationMillis = 760, easing = GlideEasing))
            }
        } else {
            listState.animateScrollToItem(index = anchorIdx, scrollOffset = -targetOffset)
        }
        // Re-check after viewport/header settles (e.g. controls auto-hiding or opening mid-song).
        val after = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == anchorIdx }
        if (after != null && abs(after.offset - targetOffset) > 18) {
            listState.animateScrollBy(
                (after.offset - targetOffset).toFloat(),
                animationSpec = tween(durationMillis = 360, easing = GlideEasing),
            )
        }
    }

    // Exact desktop LyricsModel::interludeStateAt() progressive dots.
    val interludeGaps = remember(lyrics) { lyrics?.computeInterludes().orEmpty() }
    val interludeState = remember(lyrics, effectivePos, interludeGaps) {
        lyrics?.interludeStateAt(effectivePos, interludeGaps)
            ?: com.mochy.android.lyrics.InterludeState()
    }

    val badgeLabel = remember(lyrics) {
        if (lyrics == null) ""
        else when {
            lyrics.isOfficialTtml && lyrics.isWordSynced -> "TTML"
            lyrics.isWordSynced -> "Word"
            lyrics.isSynced -> "LRC"
            else -> "Text"
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapSurface,
            ),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { if (it.height > 0) viewportHeightPx = it.height },
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                lyrics == null || lyrics.lines.isEmpty() -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(horizontal = 24.dp),
                ) {
                    Text(
                        text = message.ifEmpty { "No lyrics for this song" },
                        color = Color.White.copy(alpha = 0.86f),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        textAlign = TextAlign.Center,
                    )
                    FooterPill("↻  Refetch", onClick = onRefetch)
                }
                else -> {
                    val topPad = with(density) { (viewportHeightPx * 0.30f).toDp().coerceAtLeast(80.dp) }
                    val botPad = with(density) { (viewportHeightPx * 0.42f).toDp().coerceAtLeast(140.dp) }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(userScrollWatcher)
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0.0f to Color.Transparent,
                                        0.08f to Color.White,
                                        0.92f to Color.White,
                                        1.0f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            },
                        contentPadding = PaddingValues(top = topPad, bottom = botPad),
                        verticalArrangement = Arrangement.spacedBy(30.dp),
                    ) {
                        if (interludeState.active && interludeState.isIntro) {
                            item(key = "intro_dots") {
                                InterludeDotsRow(
                                    rightAligned = interludeState.nextIsSecondary,
                                    progress = interludeState.progress,
                                    active = isPlaying,
                                )
                            }
                        }
                        itemsIndexed(lyrics.lines, key = { idx, l -> "${l.startMs}_$idx" }) { idx, line ->
                            val isActive = if (autoFollow) idx == anchorIdx else idx == manualCenterIdx
                            val refIdx = if (autoFollow) anchorIdx else manualCenterIdx
                            val dist = if (refIdx >= 0) abs(idx - refIdx) else (idx + 1)

                            LyricEntryRow(
                                line = line,
                                isSynced = lyrics.isSynced,
                                isWordSynced = lyrics.isWordSynced,
                                isActive = isActive,
                                isManualScroll = !autoFollow,
                                distance = dist,
                                positionMs = effectivePos,
                                highQuality = highQuality,
                                onClick = {
                                    if (lyrics.isSynced) {
                                        anchorIdx = idx
                                        autoFollow = true
                                        onSeek(line.startMs)
                                    } else {
                                        onTapSurface()
                                    }
                                },
                            )

                            val showMid = interludeState.active && !interludeState.isIntro && interludeState.afterLineIndex == idx
                            androidx.compose.animation.AnimatedVisibility(
                                visible = showMid,
                                enter = fadeIn(tween(340)) + expandVertically(tween(480, easing = GlideEasing)),
                                exit = fadeOut(tween(260)) + shrinkVertically(tween(420, easing = GlideEasing)),
                            ) {
                                InterludeDotsRow(
                                    rightAligned = interludeState.nextIsSecondary,
                                    progress = interludeState.progress,
                                    active = isPlaying,
                                )
                            }
                        }
                        if (lyrics.songWriters.isNotEmpty()) {
                            item(key = "credits") {
                                Text(
                                    text = "Written by: ${lyrics.songWriters.joinToString(", ")}",
                                    color = Color.White.copy(alpha = 0.42f),
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(top = 14.dp),
                                )
                            }
                        }
                    }

                    if (!autoFollow) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.16f))
                                .clickable { autoFollow = true }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                "Sync",
                                color = Color.White,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }

        // Clean, spacious bottom pill strip matching desktop NowPlayingView.qml (TTML / Word / LRC + offset + refetch).
        if (lyrics != null && lyrics.lines.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FooterPill(badgeLabel, onClick = {})
                Spacer(Modifier.weight(1f))
                FooterPill("−") { onAdjustOffset(-100L) }
                FooterPill(if (offsetMs == 0L) "0 ms" else "${if (offsetMs > 0) "+" else ""}$offsetMs ms") {
                    onResetOffset()
                }
                FooterPill("+") { onAdjustOffset(100L) }
                FooterPill("↻", onClick = onRefetch)
            }
        }
    }
}

@Composable
private fun InterludeDotsRow(
    rightAligned: Boolean,
    progress: Float,
    active: Boolean,
) {
    // Exact desktop NowPlayingView.qml interlude dots: progressive 3-dot fill + gentle bobbing.
    val infinite = rememberInfiniteTransition(label = "dots")
    val clock by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "dotClock",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(
            10.dp,
            alignment = if (rightAligned) Alignment.End else Alignment.Start,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0..2) {
            val sliceStart = i / 3.0f
            val lit = ((progress - sliceStart) * 3.0f / 0.65f).coerceIn(0f, 1f)
            val bobDp = if (active) sin((clock * PI * 2.0) - i * 0.9).toFloat() * 2.2f else 0f
            val dotAlpha = 0.30f + 0.70f * lit
            Box(
                modifier = Modifier
                    .graphicsLayer { translationY = bobDp * density }
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = dotAlpha)),
            )
        }
    }
}

@Composable
private fun FooterPill(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.11f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.92f),
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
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
    isManualScroll: Boolean,
    distance: Int,
    positionMs: Long,
    highQuality: Boolean,
    onClick: () -> Unit,
) {
    val targetAlpha = when {
        !isSynced -> 0.88f
        isManualScroll -> when {
            isActive -> 0.92f
            distance == 1 -> 0.62f
            distance == 2 -> 0.36f
            else -> 0.20f
        }
        isActive -> 1.0f
        distance == 1 -> 0.36f
        distance == 2 -> 0.22f
        else -> 0.13f
    }
    val targetBlur: Dp = when {
        !isSynced || isActive -> 0.dp
        isManualScroll && distance == 1 -> 0.dp
        distance == 1 -> 1.5.dp
        distance == 2 -> 2.8.dp
        else -> 4.2.dp
    }
    // Apple Music pop-out scale: 1.04 active, 0.98 resting.
    val targetScale = if (isActive && !isManualScroll) 1.04f else 0.98f

    val alpha by animateFloatAsState(targetAlpha, tween(420), label = "lAlpha")
    val blurDp by animateDpAsState(targetBlur, tween(420), label = "lBlur")
    val scale by animateFloatAsState(
        targetScale,
        spring(stiffness = Spring.StiffnessLow, dampingRatio = 0.82f),
        label = "lScale",
    )

    val horizAlign = if (line.isDuetRight) Alignment.End else Alignment.Start
    val textAlign = if (line.isDuetRight) TextAlign.End else TextAlign.Start
    val mainFontSize = 31.sp
    val mainLineHeight = 36.sp

    val baseModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(if (line.isDuetRight) 1f else 0f, 0.5f)
        }
        .let { m ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurDp > 0.2.dp) m.blur(blurDp) else m
        }
        .clickable(enabled = isSynced, onClick = onClick)

    // Sub-lyric (x-bg) emerge & vanish-back collapse animation (360 ms after bgEnd + 220 ms linger).
    val bgEndMs = line.backgroundWords.lastOrNull()?.endMs
        ?: if (line.endMs > line.startMs) line.endMs else line.startMs + 4_000L
    val bgVisible = line.backgroundText.isNotEmpty() && isActive && !isManualScroll && positionMs <= (bgEndMs + 220L)

    Row(modifier = baseModifier, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), horizontalAlignment = horizAlign) {
            if (isWordSynced && line.words.isNotEmpty() && isActive && !isManualScroll) {
                WordGroupFlow(
                    groups = line.wordGroups,
                    positionMs = positionMs,
                    fontSize = mainFontSize,
                    lineHeight = mainLineHeight,
                    alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                    highQuality = highQuality,
                )
            } else {
                Text(
                    text = line.text,
                    color = Color.White.copy(alpha = alpha),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = mainFontSize,
                    lineHeight = mainLineHeight,
                    letterSpacing = (-0.45).sp,
                    textAlign = textAlign,
                )
            }

            // Tucked x-bg vocal with smooth emerge + reverse vanish-back into parent line edge.
            AnimatedVisibility(
                visible = bgVisible,
                enter = fadeIn(tween(340)) + expandVertically(tween(360, easing = GlideEasing), expandFrom = Alignment.Top),
                exit = fadeOut(tween(320)) + shrinkVertically(tween(380, easing = GlideEasing), shrinkTowards = Alignment.Top),
            ) {
                Box(modifier = Modifier.padding(top = 6.dp)) {
                    if (isWordSynced && line.backgroundWords.isNotEmpty()) {
                        WordGroupFlow(
                            groups = line.backgroundWordGroups,
                            positionMs = positionMs,
                            fontSize = 20.sp,
                            lineHeight = 24.sp,
                            alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                            highQuality = highQuality,
                            modifier = Modifier.alpha(0.84f),
                        )
                    } else {
                        Text(
                            text = line.backgroundText,
                            color = Color.White.copy(alpha = 0.78f),
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            lineHeight = 24.sp,
                            textAlign = textAlign,
                        )
                    }
                }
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
    highQuality: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val padHPx = remember(density) { with(density) { 12.dp.roundToPx() } }
    val padVPx = remember(density) { with(density) { 8.dp.roundToPx() } }

    FlowRow(
        modifier = modifier,
        horizontalArrangement = alignment,
    ) {
        for (group in groups) {
            // Non-breaking lexical word container: syllables never split mid-word!
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (syllable in group.syllables) {
                    val dur = (syllable.endMs - syllable.startMs).coerceAtLeast(1L)
                    val sweep = ((positionMs - syllable.startMs).toFloat() / dur).coerceIn(0f, 1f)
                    val isMid = sweep > 0.002f && sweep < 0.998f
                    val isSung = sweep >= 0.998f

                    // Monotonic GPU lift: rises cleanly to -1.85 dp during sweep (matches NowPlayingView.qml).
                    val inv = 1f - sweep
                    val riseDp = -1.85f * (1f - inv * inv * inv)

                    // Sustain glow matching LyricWord.qml: durScale = clamp(dur / 750.0, 0.65, 1.85).
                    val durScale = (dur / 750f).coerceIn(0.65f, 1.85f)
                    val sustainGlow = if (highQuality && isMid) {
                        0.95f * (0.65f + 0.95f * durScale * sin(sweep * PI).toFloat())
                    } else 0f

                    if (isMid && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val shader = remember { RuntimeShader(LYRIC_SWEEP_AGSL) }
                        var boxW by remember { mutableIntStateOf(0) }
                        var boxH by remember { mutableIntStateOf(0) }

                        Box(
                            modifier = Modifier
                                // Expand draw bounds by padH/padV WITHOUT changing flow layout size -> zero edge clipping & zero jitter!
                                .layout { measurable, constraints ->
                                    val p = measurable.measure(constraints)
                                    val w = (p.width - 2 * padHPx).coerceAtLeast(1)
                                    val h = (p.height - 2 * padVPx).coerceAtLeast(1)
                                    layout(w, h) {
                                        p.place(-padHPx, -padVPx)
                                    }
                                }
                                .onSizeChanged {
                                    boxW = it.width
                                    boxH = it.height
                                }
                                .graphicsLayer {
                                    translationY = riseDp * density.density
                                    if (boxW > 0 && boxH > 0) {
                                        val wF = boxW.toFloat()
                                        val hF = boxH.toFloat()
                                        shader.setFloatUniform("uItemSize", wF, hF)
                                        shader.setFloatUniform(
                                            "uBounds",
                                            padHPx / wF,
                                            (wF - padHPx).coerceAtLeast(padHPx + 1f) / wF,
                                        )
                                        shader.setFloatUniform("uSweep", sweep)
                                        shader.setFloatUniform("uFeather", 0.35f)
                                        shader.setFloatUniform("uBloomAmount", sustainGlow)
                                        shader.setFloatUniform("uUnsungAlpha", 0.44f)
                                        renderEffect = RenderEffect
                                            .createRuntimeShaderEffect(shader, "content")
                                            .asComposeRenderEffect()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = syllable.text,
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = fontSize,
                                    lineHeight = lineHeight,
                                    letterSpacing = (-0.45).sp,
                                    color = Color.White,
                                ),
                            )
                        }
                    } else if (isMid) {
                        val f = 0.25f
                        val edge = -f + sweep * (1f + 2f * f)
                        val c0 = (edge - f).coerceIn(0f, 1f)
                        val c1 = (edge + f).coerceIn(0f, 1f)
                        Text(
                            text = syllable.text,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                                letterSpacing = (-0.45).sp,
                                brush = Brush.horizontalGradient(
                                    0f to Color.White,
                                    c0 to Color.White,
                                    c1 to Color.White.copy(alpha = 0.44f),
                                    1f to Color.White.copy(alpha = 0.44f),
                                ),
                            ),
                            modifier = Modifier.graphicsLayer { translationY = riseDp * density.density },
                        )
                    } else {
                        Text(
                            text = syllable.text,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                                letterSpacing = (-0.45).sp,
                                color = if (isSung) Color.White else Color.White.copy(alpha = 0.44f),
                            ),
                            modifier = Modifier.graphicsLayer {
                                translationY = if (isSung) (-1.85f * density.density) else 0f
                            },
                        )
                    }
                }
            }
        }
    }
}
