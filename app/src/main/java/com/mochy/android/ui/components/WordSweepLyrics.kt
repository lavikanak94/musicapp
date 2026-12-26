package com.mochy.android.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.lyrics.InterludeState
import com.mochy.android.lyrics.LrcParser
import com.mochy.android.lyrics.LyricLine
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.lyrics.computeInterludes
import com.mochy.android.lyrics.interludeStateAt
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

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

// Exact match to desktop NowPlayingView.qml:1335 gentle glide Bezier curve (gradual lift, zero upward snap!).
private val GlideEasing = CubicBezierEasing(0.28f, 0.08f, 0.22f, 1.0f)

/** Pure helper tested by ParityFixesTest to lock top active-line anchor (~18% below header). */
fun computeLyricsTargetOffsetPx(viewportHeightPx: Int): Int =
    (viewportHeightPx.coerceAtLeast(0) * 0.18f).roundToInt()

@Composable
fun WordSweepLyricsPanel(
    lyrics: ParsedLyrics?,
    loading: Boolean,
    message: String,
    positionMsFlow: StateFlow<Long>,
    offsetMs: Long,
    isPlaying: Boolean,
    highQuality: Boolean = true,
    showTimingFooter: Boolean = true,
    onTapSurface: () -> Unit = {},
    onRevealControls: () -> Unit = {},
    onSeek: (Long) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onRefetch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Collected ONLY here inside Lyrics panel so sibling views never recompose on playback ticks!
    val positionMs by positionMsFlow.collectAsState()
    val effectivePos = positionMs + offsetMs
    val rawActiveIdx = remember(lyrics, effectivePos) { LrcParser.activeLineIndex(lyrics, effectivePos) }

    // Monotonic forward scroll anchor (never jumps backward during overlapping duets unless sought back).
    var anchorIdx by remember(lyrics) { mutableIntStateOf(-1) }
    var lastPosMs by remember(lyrics) { mutableLongStateOf(0L) }
    var staggerSerial by remember(lyrics) { mutableIntStateOf(0) }
    LaunchedEffect(rawActiveIdx, effectivePos) {
        val soughtBackward = effectivePos + 1500L < lastPosMs
        lastPosMs = effectivePos
        val next = when {
            soughtBackward || anchorIdx < 0 || rawActiveIdx > anchorIdx -> rawActiveIdx
            rawActiveIdx < 0 && effectivePos < 3000L -> -1
            else -> anchorIdx
        }
        if (next != anchorIdx) {
            anchorIdx = next
            staggerSerial++
        }
    }

    val listState = rememberLazyListState()
    var viewportHeightPx by remember { mutableIntStateOf(900) }
    var autoFollow by remember { mutableStateOf(true) }
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }
    val density = LocalDensity.current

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
            delay(3_000L)
            if (System.currentTimeMillis() - lastUserScrollMs >= 2_900L) {
                autoFollow = true
            }
        }
    }

    val manualCenterIdx by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val targetY = info.viewportStartOffset + ((info.viewportEndOffset - info.viewportStartOffset) * 0.22f)
            info.visibleItemsInfo.minByOrNull { abs((it.offset + it.size * 0.5f) - targetY) }?.index ?: anchorIdx
        }
    }

    // Active line anchored UP RIGHT BELOW THE SONG HEADER (~18% of lyrics pane) with gentle desktop glide!
    LaunchedEffect(anchorIdx, autoFollow) {
        if (!autoFollow || lyrics == null || !lyrics.isSynced || anchorIdx < 0 || viewportHeightPx <= 0) return@LaunchedEffect
        val targetOffset = computeLyricsTargetOffsetPx(viewportHeightPx)
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo.firstOrNull { it.index == anchorIdx }
        if (visible != null) {
            val delta = (visible.offset - targetOffset).toFloat()
            if (abs(delta) > 6f) {
                listState.animateScrollBy(delta, animationSpec = tween(durationMillis = 760, easing = GlideEasing))
            }
        } else {
            val firstVis = info.visibleItemsInfo.firstOrNull()
            val avgH = info.visibleItemsInfo.takeIf { it.isNotEmpty() }?.map { it.size + 26 }?.average()?.toFloat() ?: 120f
            if (firstVis != null && abs(anchorIdx - firstVis.index) <= 8) {
                val estDelta = ((anchorIdx - firstVis.index) * avgH) + firstVis.offset - targetOffset
                listState.animateScrollBy(estDelta, animationSpec = tween(durationMillis = 760, easing = GlideEasing))
            } else {
                listState.animateScrollToItem(index = anchorIdx, scrollOffset = -targetOffset)
            }
        }
        val after = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == anchorIdx }
        if (after != null && abs(after.offset - targetOffset) > 24) {
            listState.animateScrollBy(
                (after.offset - targetOffset).toFloat(),
                animationSpec = tween(durationMillis = 480, easing = GlideEasing),
            )
        }
    }

    val interludeGaps = remember(lyrics) { lyrics?.computeInterludes().orEmpty() }
    val interludeState = remember(lyrics, effectivePos, interludeGaps) {
        lyrics?.interludeStateAt(effectivePos, interludeGaps) ?: InterludeState()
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
                    FooterPill("Refetch", iconRes = R.drawable.ic_refresh, onClick = onRefetch)
                }
                else -> {
                    // Tight top padding keeps active line high right under the song header!
                    val topPad = with(density) { (viewportHeightPx * 0.14f).toDp().coerceIn(18.dp, 120.dp) }
                    val botPad = with(density) { (viewportHeightPx * 0.56f).toDp().coerceAtLeast(220.dp) }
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
                                        0.06f to Color.White,
                                        0.90f to Color.White,
                                        1.0f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            },
                        contentPadding = PaddingValues(top = topPad, bottom = botPad),
                        verticalArrangement = Arrangement.spacedBy(26.dp),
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
                                staggerSerial = staggerSerial,
                                autoFollow = autoFollow,
                                positionMs = effectivePos,
                                highQuality = highQuality,
                                onClick = {
                                    if (lyrics.isSynced && idx != anchorIdx) {
                                        anchorIdx = idx
                                        autoFollow = true
                                        onSeek(line.startMs)
                                        onRevealControls()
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
                                .background(Color.White.copy(alpha = 0.22f))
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

        if (showTimingFooter && lyrics != null && lyrics.lines.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 10.dp),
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
                FooterPill("", iconRes = R.drawable.ic_refresh, onClick = onRefetch)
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
            .padding(vertical = 10.dp),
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
private fun FooterPill(
    text: String,
    iconRes: Int? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = text,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(13.dp),
            )
        }
        if (text.isNotEmpty()) {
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
    staggerSerial: Int,
    autoFollow: Boolean,
    positionMs: Long,
    highQuality: Boolean,
    onClick: () -> Unit,
) {
    val targetAlpha = when {
        !isSynced -> 0.88f
        isManualScroll -> when {
            isActive -> 0.94f
            distance == 1 -> 0.64f
            distance == 2 -> 0.36f
            else -> 0.20f
        }
        isActive -> 1.0f
        distance == 1 -> 0.38f
        distance == 2 -> 0.23f
        else -> 0.13f
    }
    val targetBlur: Dp = when {
        !isSynced || isActive -> 0.dp
        isManualScroll && distance <= 1 -> 0.dp
        distance == 1 -> 1.5.dp
        distance == 2 -> 2.8.dp
        else -> 4.2.dp
    }
    val targetScale = if (isActive && !isManualScroll) 1.035f else 0.98f

    val alpha by animateFloatAsState(targetAlpha, tween(380), label = "lAlpha")
    val blurDp by animateDpAsState(targetBlur, tween(380), label = "lBlur")
    val scale by animateFloatAsState(
        targetScale,
        spring(stiffness = Spring.StiffnessLow, dampingRatio = 0.82f),
        label = "lScale",
    )

    // Port of NowPlayingView.qml's liquid staggerY cascade on line advances!
    val staggerAnim = remember { Animatable(0f) }
    LaunchedEffect(staggerSerial) {
        if (staggerSerial > 0 && autoFollow && distance in 1..6) {
            staggerAnim.snapTo(minOf(14f, maxOf(2.5f, distance * 3.0f)))
            delay(minOf(200L, distance * 38L))
            staggerAnim.animateTo(0f, animationSpec = tween(durationMillis = 680, easing = GlideEasing))
        } else {
            staggerAnim.snapTo(0f)
        }
    }

    val horizAlign = if (line.isDuetRight) Alignment.End else Alignment.Start
    val textAlign = if (line.isDuetRight) TextAlign.End else TextAlign.Start

    // Standalone backing vocals render at compact sub-lyric scale (20 sp), main lines at desktop 31 sp Bold.
    val isStandaloneBg = line.isBackground
    val mainFontSize = if (isStandaloneBg) 20.sp else 31.sp
    val mainLineHeight = if (isStandaloneBg) 24.sp else 36.sp
    val mainLetterSpacing = -( (if (isStandaloneBg) 20f else 31f) * 0.015f ).sp
    val effectiveAlpha = if (isStandaloneBg) alpha * 0.82f else alpha

    val baseModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationY = staggerAnim.value * density
            transformOrigin = TransformOrigin(if (line.isDuetRight) 1f else 0f, 0.5f)
        }
        .let { m ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurDp > 0.2.dp) m.blur(blurDp) else m
        }
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = isSynced,
            onClick = onClick,
        )

    val bgEndMs = line.backgroundWords.lastOrNull()?.endMs
        ?: if (line.endMs > line.startMs) line.endMs else line.startMs + 4_000L
    val bgVisible = line.backgroundText.isNotEmpty() && isActive && !isManualScroll && positionMs <= (bgEndMs + 220L)

    Column(modifier = baseModifier, horizontalAlignment = horizAlign) {
        if (isWordSynced && line.words.isNotEmpty() && isActive && !isManualScroll) {
            WordGroupFlow(
                groups = line.wordGroups,
                positionMs = positionMs,
                fontSize = mainFontSize,
                lineHeight = mainLineHeight,
                letterSpacing = mainLetterSpacing,
                alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                highQuality = highQuality,
            )
        } else {
            Text(
                text = line.text,
                color = Color.White.copy(alpha = effectiveAlpha),
                fontFamily = InterFontFamily,
                fontWeight = if (isStandaloneBg) FontWeight.SemiBold else FontWeight.Bold,
                fontSize = mainFontSize,
                lineHeight = mainLineHeight,
                letterSpacing = mainLetterSpacing,
                textAlign = textAlign,
            )
        }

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
                        letterSpacing = -(20f * 0.015f).sp,
                        alignment = if (line.isDuetRight) Arrangement.End else Arrangement.Start,
                        highQuality = highQuality,
                        modifier = Modifier.alpha(0.84f),
                    )
                } else {
                    Text(
                        text = line.backgroundText,
                        color = Color.White.copy(alpha = 0.78f),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        letterSpacing = -(20f * 0.015f).sp,
                        textAlign = textAlign,
                    )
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
    letterSpacing: TextUnit,
    alignment: Arrangement.Horizontal,
    highQuality: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val padHPx = remember(density) { with(density) { 12.dp.roundToPx() } }
    val padVPx = remember(density) { with(density) { 8.dp.roundToPx() } }

    val baseStyle = remember(fontSize, lineHeight, letterSpacing) {
        TextStyle(
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize,
            lineHeight = lineHeight,
            letterSpacing = letterSpacing,
            color = Color.White,
        )
    }

    FlowRow(modifier = modifier, horizontalArrangement = alignment) {
        for (group in groups) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (syllable in group.syllables) {
                    val dur = (syllable.endMs - syllable.startMs).coerceAtLeast(1L)
                    val sweep = ((positionMs - syllable.startMs).toFloat() / dur).coerceIn(0f, 1f)
                    val isMid = sweep > 0.002f && sweep < 0.998f
                    val isSung = sweep >= 0.998f

                    val inv = 1f - sweep
                    val riseDp = -1.85f * (1f - inv * inv * inv)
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
                                .layout { measurable, constraints ->
                                    val p = measurable.measure(constraints)
                                    val w = (p.width - 2 * padHPx).coerceAtLeast(1)
                                    val h = (p.height - 2 * padVPx).coerceAtLeast(1)
                                    layout(w, h) { p.place(-padHPx, -padVPx) }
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
                            Text(text = syllable.text, style = baseStyle)
                        }
                    } else if (isMid) {
                        val f = 0.25f
                        val edge = -f + sweep * (1f + 2f * f)
                        val c0 = (edge - f).coerceIn(0f, 1f)
                        val c1 = (edge + f).coerceIn(0f, 1f)
                        Text(
                            text = syllable.text,
                            style = baseStyle.copy(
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
                            style = if (isSung) baseStyle else baseStyle.copy(color = Color.White.copy(alpha = 0.44f)),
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
