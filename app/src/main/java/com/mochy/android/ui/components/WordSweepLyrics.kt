package com.mochy.android.ui.components

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import com.mochy.android.lyrics.LineFrameState
import com.mochy.android.lyrics.LyricLine
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.lyrics.computeFrameSnapshot
import com.mochy.android.lyrics.computeInterludes
import com.mochy.android.lyrics.desktopManualScrollBlurRadius
import com.mochy.android.lyrics.desktopManualScrollTargetOpacity
import com.mochy.android.lyrics.interludeStateAt
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

// Exact match to desktop NowPlayingView.qml gentle glide Bezier curve [0.28, 0.08, 0.22, 1.0].
private val GlideEasing = CubicBezierEasing(0.28f, 0.08f, 0.22f, 1.0f)
private val InOutCubicEasing = CubicBezierEasing(0.645f, 0.045f, 0.355f, 1f)
private val OutCubicEasing = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)

/** Anchor active line ~34% down the lyrics viewport (matching Desktop activeAnchorRatio = 0.34). */
fun computeLyricsTargetOffsetPx(viewportHeightPx: Int): Int =
    (viewportHeightPx.coerceAtLeast(0) * 0.34f).roundToInt()

/** Exact port of desktop NowPlayingView.qml wordClusterRiseYAt() (-maxLiftDp cubic lift on active cluster). */
private fun wordClusterRiseYDp(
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

@Composable
fun WordSweepLyricsPanel(
    lyrics: ParsedLyrics?,
    loading: Boolean,
    message: String,
    positionMsFlow: StateFlow<Long>,
    offsetMs: Long,
    isPlaying: Boolean,
    highQuality: Boolean = true,
    controlsVisible: Boolean = true,
    @Suppress("UNUSED_PARAMETER") showTimingFooter: Boolean = false,
    onTapSurface: () -> Unit = {},
    onRevealControls: () -> Unit = {},
    onSeek: (Long) -> Unit,
    @Suppress("UNUSED_PARAMETER") onAdjustOffset: (Long) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onResetOffset: () -> Unit = {},
    onRefetch: () -> Unit,
    modifier: Modifier = Modifier,
    pagePadX: Dp = 24.dp,
    blockedBottomPx: Int = 0,
) {
    val glassQualityStr = if (highQuality) "high" else "reduced"
    val context = LocalContext.current
    val audioLeadMs = remember(context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val frames = am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toDoubleOrNull() ?: 960.0
        val sr = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toDoubleOrNull() ?: 48000.0
        val halMs = (frames / sr.coerceAtLeast(8000.0)) * 1000.0
        (halMs * 2.5 + 85.0).coerceIn(110.0, 220.0)
    }

    // Low-jitter vsync clock compensating AudioTrack HAL output buffer latency without reset jitter.
    val reportedPosMs by positionMsFlow.collectAsState()
    var livePosMs by remember(lyrics) { mutableStateOf(reportedPosMs.toDouble()) }
    var anchorPosMs by remember(lyrics) { mutableStateOf(reportedPosMs.toDouble()) }
    var anchorWallNs by remember(lyrics) { mutableLongStateOf(System.nanoTime()) }

    LaunchedEffect(reportedPosMs, isPlaying) {
        val mpvMs = reportedPosMs.toDouble()
        val nowNs = System.nanoTime()
        val curPred = if (isPlaying) {
            anchorPosMs + ((nowNs - anchorWallNs) / 1_000_000.0)
        } else {
            anchorPosMs
        }
        if (!isPlaying || abs(mpvMs - curPred) > 120.0) {
            anchorPosMs = mpvMs
            anchorWallNs = nowNs
        }
        if (abs(mpvMs - livePosMs) > 250.0 || !isPlaying) {
            livePosMs = mpvMs
        }
    }
    LaunchedEffect(lyrics, isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        var prevNs = 0L
        while (isActive) {
            withFrameNanos { nowNs ->
                if (prevNs == 0L) {
                    prevNs = nowNs
                    return@withFrameNanos
                }
                val dtMs = ((nowNs - prevNs) / 1_000_000.0).coerceIn(0.0, 100.0)
                prevNs = nowNs
                val reported = anchorPosMs + ((nowNs - anchorWallNs) / 1_000_000.0)
                val predicted = livePosMs + dtMs
                val err = reported - predicted
                // Converge quickly on drift while suppressing +/-15ms AudioTrack polling jitter.
                var next = if (abs(err) > 220.0) reported else predicted + err * 0.24
                if (abs(err) <= 220.0 && next < livePosMs) {
                    next = livePosMs
                }
                livePosMs = next.coerceAtLeast(0.0)
            }
        }
    }

    val effectivePosDouble = (livePosMs + offsetMs.toDouble() + (if (isPlaying) audioLeadMs else 0.0)).coerceAtLeast(0.0)
    val effectivePos = effectivePosDouble.roundToInt().toLong()
    val interludeGaps = remember(lyrics) { lyrics?.computeInterludes().orEmpty() }
    val interludeState = remember(lyrics, effectivePos, interludeGaps) {
        lyrics?.interludeStateAt(effectivePos, interludeGaps) ?: InterludeState()
    }

    var lastAnchorEffMs by remember(lyrics) { mutableStateOf(-1.0) }
    var monotonicAnchor by remember(lyrics) { mutableIntStateOf(-1) }
    var staggerSerial by remember(lyrics) { mutableIntStateOf(0) }

    val frameSnapshot = remember(lyrics, effectivePosDouble, glassQualityStr, interludeGaps) {
        if (lyrics == null) {
            com.mochy.android.lyrics.LyricsFrameSnapshot(-1, emptyList())
        } else {
            val soughtBackward = lastAnchorEffMs >= 0.0 && effectivePosDouble < lastAnchorEffMs - 550.0
            lastAnchorEffMs = effectivePosDouble
            val snap = lyrics.computeFrameSnapshot(
                effectiveMs = effectivePosDouble,
                glassQuality = glassQualityStr,
                cachedGaps = interludeGaps,
                prevAnchor = monotonicAnchor,
                soughtBackward = soughtBackward,
            )
            if (snap.anchorIndex != monotonicAnchor) {
                monotonicAnchor = snap.anchorIndex
                staggerSerial++
            }
            snap
        }
    }
    val anchorIdx = frameSnapshot.anchorIndex

    val listState = rememberLazyListState()
    var viewportHeightPx by remember { mutableIntStateOf(900) }
    var autoFollow by remember { mutableStateOf(true) }
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }
    val density = LocalDensity.current
    val cfg = LocalConfiguration.current
    // Portrait-tuned scale matching Desktop visual weight (Inter SemiBold) and generous vertical breathing room.
    val screenW = cfg.screenWidthDp
    val screenH = cfg.screenHeightDp
    val mainFontSp = minOf(screenW * 0.083f, screenH * 0.040f).coerceIn(28f, 34f)
    val entrySpacingDp = (mainFontSp * 0.90f).roundToInt().coerceIn(24, 32).dp
    val maxLiftDp = (mainFontSp * 0.068f).coerceIn(1.8f, 2.5f)
    LaunchedEffect(screenW, screenH, mainFontSp, audioLeadMs) {
        Log.i(
            "Mochy",
            "[font] android sizeSp=${"%.2f".format(mainFontSp)} weight=600(SemiBold) letterSp=${"%.2f".format(-(mainFontSp * 0.018f))} lineH=${"%.2f".format(mainFontSp * 1.14f)} spacingDp=$entrySpacingDp screen=${screenW}x${screenH}",
        )
        Log.i(
            "Mochy",
            "[lift] android maxLiftDp=-${"%.2f".format(maxLiftDp)} audioLeadMs=${"%.1f".format(audioLeadMs)} settleMs=420",
        )
    }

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
            val targetY = info.viewportStartOffset + ((info.viewportEndOffset - info.viewportStartOffset) * 0.25f)
            info.visibleItemsInfo.minByOrNull { abs((it.offset + it.size * 0.5f) - targetY) }?.index ?: anchorIdx
        }
    }

    val hasIntroSlot = (lyrics?.lines?.firstOrNull()?.startMs ?: 0L) >= 2_000L
    val listHeaderOffset = if (hasIntroSlot) 1 else 0

    // Non-blocking snapshotFlow.collectLatest scroll follower: keeps idx <= 0 right under header and ~25% afterward.
    val currentAnchorState = androidx.compose.runtime.rememberUpdatedState(anchorIdx)
    LaunchedEffect(lyrics, autoFollow, listHeaderOffset, viewportHeightPx) {
        if (!autoFollow || lyrics == null || !lyrics.isSynced || viewportHeightPx <= 0) return@LaunchedEffect
        var lastTargetItem = Int.MIN_VALUE
        snapshotFlow { currentAnchorState.value }.collectLatest { idx ->
            val desiredItem = if (idx < 0) 0 else (idx + listHeaderOffset)
            if (desiredItem == lastTargetItem) return@collectLatest
            lastTargetItem = desiredItem
            val info = listState.layoutInfo
            val targetFromTop = if (idx <= 0) {
                info.beforeContentPadding
            } else {
                maxOf(
                    info.beforeContentPadding,
                    minOf(
                        computeLyricsTargetOffsetPx(viewportHeightPx),
                        (viewportHeightPx * 0.25f).roundToInt(),
                    ),
                )
            }
            val desiredOffset = targetFromTop - info.beforeContentPadding
            val visible = info.visibleItemsInfo.firstOrNull { it.index == desiredItem }
            if (visible != null) {
                val delta = (visible.offset - desiredOffset).toFloat()
                if (abs(delta) > 4f) {
                    listState.animateScrollBy(delta, animationSpec = tween(durationMillis = 680, easing = GlideEasing))
                }
            } else {
                listState.scrollToItem(index = desiredItem, scrollOffset = 0)
                withFrameNanos { }
                val afterInfo = listState.layoutInfo
                val laidOut = afterInfo.visibleItemsInfo.firstOrNull { it.index == desiredItem }
                val afterTarget = if (idx <= 0) {
                    afterInfo.beforeContentPadding
                } else {
                    maxOf(
                        afterInfo.beforeContentPadding,
                        minOf(
                            computeLyricsTargetOffsetPx(viewportHeightPx),
                            (viewportHeightPx * 0.25f).roundToInt(),
                        ),
                    )
                }
                val afterDesired = afterTarget - afterInfo.beforeContentPadding
                if (laidOut != null && abs(laidOut.offset - afterDesired) > 6) {
                    listState.animateScrollBy(
                        (laidOut.offset - afterDesired).toFloat(),
                        animationSpec = tween(durationMillis = 320, easing = GlideEasing),
                    )
                }
            }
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
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onRefetch)
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_refresh), contentDescription = "Refetch", tint = Color.White, modifier = Modifier.size(14.dp))
                        Text("Refetch", color = Color.White, fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                }
                else -> {
                    // Anchor lyrics right below the compact header (14.dp) at 0:00 and scroll active lines near ~25%.
                    val navInsetDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
                    val navInsetPx = with(density) { WindowInsets.navigationBars.getBottom(density) }
                    val safeH = (viewportHeightPx - navInsetPx).coerceAtLeast(1).toFloat()
                    val fullH = viewportHeightPx.coerceAtLeast(1).toFloat()
                    val topPad = 14.dp
                    val botPad = with(density) { (viewportHeightPx * 0.62f).toDp().coerceAtLeast(240.dp) } + navInsetDp
                    val topFeatherEnd = (with(density) { 12.dp.toPx() } / fullH).coerceIn(0.015f, 0.05f)
                    val rawBotStart = if (controlsVisible) 0.56f else ((safeH - with(density) { 52.dp.toPx() }) / fullH).coerceIn(0.78f, 0.91f)
                    val rawBotEnd = if (controlsVisible) 0.69f else (safeH / fullH).coerceIn(rawBotStart + 0.03f, 0.99f)
                    val maskAnimMs = if (controlsVisible) 380 else 820
                    val maskEasing = if (controlsVisible) OutCubicEasing else InOutCubicEasing
                    val botFadeStart by animateFloatAsState(
                        targetValue = rawBotStart,
                        animationSpec = tween(maskAnimMs, easing = maskEasing),
                        label = "lyrBotFadeStart",
                    )
                    val botFadeEnd by animateFloatAsState(
                        targetValue = rawBotEnd,
                        animationSpec = tween(maskAnimMs, easing = maskEasing),
                        label = "lyrBotFadeEnd",
                    )
                    val controlsVisibleState = androidx.compose.runtime.rememberUpdatedState(controlsVisible)
                    val blockedBottomState = androidx.compose.runtime.rememberUpdatedState(blockedBottomPx)
                    val viewportHState = androidx.compose.runtime.rememberUpdatedState(viewportHeightPx)
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                val slop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    val startX = down.position.x
                                    val startY = down.position.y
                                    val bPx = blockedBottomState.value
                                    val vH = viewportHState.value
                                    val inControlsZone = bPx > 0 && vH > 0 && startY >= (vH - bPx).toFloat()
                                    var exceededSlop = false
                                    while (true) {
                                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!exceededSlop) {
                                            val dx = change.position.x - startX
                                            val dy = change.position.y - startY
                                            if (kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > slop) {
                                                exceededSlop = true
                                            }
                                        }
                                        if (change.changedToUp()) {
                                            if (!exceededSlop && inControlsZone && !controlsVisibleState.value) {
                                                change.consume()
                                                onRevealControls()
                                            }
                                            break
                                        }
                                    }
                                }
                            }
                            .nestedScroll(userScrollWatcher)
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0.0f to Color.Transparent,
                                        topFeatherEnd to Color.White,
                                        botFadeStart to Color.White,
                                        botFadeEnd to Color.Transparent,
                                        1.0f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            },
                        contentPadding = PaddingValues(start = pagePadX, end = pagePadX, top = topPad, bottom = botPad),
                        verticalArrangement = Arrangement.spacedBy(entrySpacingDp),
                    ) {
                        if (hasIntroSlot) {
                            item(key = "intro_dots") {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = interludeState.active && interludeState.isIntro,
                                    enter = fadeIn(tween(300)) + expandVertically(tween(420, easing = GlideEasing)),
                                    exit = fadeOut(tween(260)) + shrinkVertically(tween(420, easing = GlideEasing)),
                                ) {
                                    InterludeDotsRow(
                                        rightAligned = interludeState.nextIsSecondary,
                                        progress = interludeState.progress,
                                        active = isPlaying,
                                        isIntro = true,
                                    )
                                }
                            }
                        }
                        itemsIndexed(lyrics.lines, key = { idx, l -> "${l.startMs}_$idx" }) { idx, line ->
                            val visualIdx = idx + listHeaderOffset
                            val st = frameSnapshot.states.getOrElse(idx) { LineFrameState() }
                            val isManual = !autoFollow && lyrics.isSynced
                            val manualFocus = if (manualCenterIdx >= listHeaderOffset) manualCenterIdx - listHeaderOffset else maxOf(0, anchorIdx)

                            LyricEntryRow(
                                line = line,
                                frameState = st,
                                anchorDist = if (anchorIdx >= 0) (idx - anchorIdx) else (idx + 1),
                                manualDist = idx - manualFocus,
                                isSynced = lyrics.isSynced,
                                isWordSynced = lyrics.isWordSynced,
                                isManualScroll = isManual,
                                staggerSerial = staggerSerial,
                                autoFollow = autoFollow,
                                effectivePosDouble = effectivePosDouble,
                                mainFontSp = mainFontSp,
                                maxLiftDp = maxLiftDp,
                                glassQuality = glassQualityStr,
                                onClick = {
                                    if (lyrics.isSynced && !st.active) {
                                        lastAnchorEffMs = line.startMs.toDouble()
                                        monotonicAnchor = idx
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
                        if (lyrics.songWriters.isNotEmpty() || lyrics.source.contains("Unison", ignoreCase = true) || lyrics.curator.isNotEmpty()) {
                            item(key = "credits") {
                                val linkStyle = TextLinkStyles(
                                    style = SpanStyle(
                                        color = Color.White.copy(alpha = 0.62f),
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                )
                                Column(
                                    modifier = Modifier.padding(top = 18.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (lyrics.songWriters.isNotEmpty()) {
                                        Text(
                                            text = "Written by: ${lyrics.songWriters.joinToString(", ")}",
                                            color = Color.White.copy(alpha = 0.46f),
                                            fontFamily = InterFontFamily,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp,
                                        )
                                    }
                                    if (lyrics.source.contains("Unison", ignoreCase = true) || lyrics.curator.isNotEmpty()) {
                                        val songUrl = if (lyrics.unisonSongId.isNotEmpty()) {
                                            "https://unison.betterlyrics.org/song/${lyrics.unisonSongId}"
                                        } else {
                                            "https://unison.betterlyrics.org"
                                        }
                                        val curatorTarget = lyrics.unisonCuratorId.ifEmpty { lyrics.curator }
                                        val curatorUrl = if (curatorTarget.isNotEmpty()) {
                                            "https://unison.betterlyrics.org/curator/${Uri.encode(curatorTarget)}"
                                        } else ""
                                        val attr = buildAnnotatedString {
                                            withLink(LinkAnnotation.Url(songUrl, linkStyle)) {
                                                append("Lyrics from Unison")
                                            }
                                            if (lyrics.curator.isNotEmpty()) {
                                                append(" • Curated by ")
                                                withLink(LinkAnnotation.Url(curatorUrl, linkStyle)) {
                                                    append(lyrics.curator)
                                                }
                                            }
                                        }
                                        Text(
                                            text = attr,
                                            color = Color.White.copy(alpha = 0.46f),
                                            fontFamily = InterFontFamily,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!autoFollow) {
                        val syncBottomPad by animateDpAsState(
                            targetValue = with(density) {
                                if (controlsVisible && blockedBottomPx > 0) {
                                    blockedBottomPx.toDp() + 10.dp
                                } else {
                                    navInsetDp + 14.dp
                                }
                            },
                            animationSpec = tween(maskAnimMs, easing = maskEasing),
                            label = "syncBotPad",
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = syncBottomPad)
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
    }
}

@Composable
private fun InterludeDotsRow(
    rightAligned: Boolean,
    progress: Float,
    active: Boolean,
    isIntro: Boolean = false,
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
            .padding(
                top = if (isIntro) 12.dp else 8.dp,
                bottom = if (isIntro) 10.dp else 8.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(
            11.dp,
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
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = dotAlpha)),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricEntryRow(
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordGroupFlow(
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
