package com.mochy.android.ui.components

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.lyrics.InterludeState
import com.mochy.android.lyrics.LineFrameState
import com.mochy.android.lyrics.LyricDisplayEntry
import com.mochy.android.lyrics.LyricsFrameSnapshot
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.buildLyricDisplayEntries
import com.mochy.android.lyrics.computeFrameSnapshot
import com.mochy.android.lyrics.computeInterludes
import com.mochy.android.lyrics.computeLyricsLayoutMetrics
import com.mochy.android.lyrics.interludeStateAt
import com.mochy.android.lyrics.isBackgroundRowHot
import com.mochy.android.lyrics.resolveActiveDisplayIndex
import com.mochy.android.lyrics.resolveScrollAnchorIndex
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

// Apple Music-inspired whole-page glide curve verified on device.
internal const val LYRIC_GLIDE_DURATION_MS = 580
internal val GlideEasing = CubicBezierEasing(0.30f, 0.05f, 0.22f, 1.0f)
internal val InOutCubicEasing = CubicBezierEasing(0.645f, 0.045f, 0.355f, 1f)
internal val OutCubicEasing = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)

/**
 * Computes Desktop's 34% focal offset (activeAnchorRatio = 0.34).
 * MochyAndroid uses [computeAndroidTopAnchorOffsetPx] instead to seat the active line directly
 * beneath the Now Playing header cover art; Desktop remains untouched at 0.34f.
 */
fun computeLyricsTargetOffsetPx(viewportHeightPx: Int): Int =
    (viewportHeightPx.coerceAtLeast(0) * 0.34f).roundToInt()

/** Android top-anchor offset: seats active line / intro dots directly beneath the header padding. */
fun computeAndroidTopAnchorOffsetPx(beforeContentPaddingPx: Int): Int =
    beforeContentPaddingPx.coerceAtLeast(0)

/**
 * Returns true if a tap at [tapY] falls inside the protected bottom controls zone:
 * at least 28% of the safe viewport height above [navInsetPx], or [measuredControlsHeightPx]
 * when taller. Guarantees taps inside empty/hidden controls space never leak to lyric seeking.
 */
fun isInControlsTouchZone(
    tapY: Float,
    viewportHeightPx: Int,
    measuredControlsHeightPx: Int,
    navInsetPx: Int = 0,
): Boolean {
    if (viewportHeightPx <= 0) return false
    val safeBottom = (viewportHeightPx - navInsetPx.coerceAtLeast(0)).coerceAtLeast(1)
    val minFloorPx = (safeBottom * 0.28f).roundToInt()
    val zoneHeightPx = maxOf(measuredControlsHeightPx.coerceAtLeast(0), minFloorPx)
    val zoneTop = (safeBottom - zoneHeightPx).coerceAtLeast(0)
    return tapY >= zoneTop.toFloat() && tapY <= viewportHeightPx.toFloat()
}

/**
 * Computes clamped audio output latency compensation from HAL properties and output route class
 * (wired/USB DAC need minimal extra lead; Bluetooth A2DP/LE Audio add output buffering delay).
 */
internal fun computeAudioLeadMs(
    framesPerBuffer: Double?,
    sampleRateHz: Double?,
    isBluetoothOutput: Boolean = false,
    isUsbOutput: Boolean = false,
): Double {
    val frames = framesPerBuffer?.takeIf { it > 0.0 } ?: 960.0
    val sr = sampleRateHz?.takeIf { it >= 8_000.0 } ?: 48_000.0
    val halMs = (frames / sr) * 1000.0
    val routeBiasMs = when {
        isBluetoothOutput -> 75.0
        isUsbOutput -> -15.0
        else -> 0.0
    }
    return (halMs * 2.5 + 85.0 + routeBiasMs).coerceIn(110.0, 260.0)
}

internal fun computeLyricsBottomFadeBand(
    controlsVisible: Boolean,
    viewportHeightPx: Int,
    navInsetPx: Int,
    blockedBottomPx: Int,
    topFeatherEnd: Float,
    hiddenFadeHeightPx: Float,
    visibleFadeHeightPx: Float,
): Pair<Float, Float> {
    val fullH = viewportHeightPx.coerceAtLeast(1).toFloat()
    val safeH = (viewportHeightPx - navInsetPx.coerceAtLeast(0)).coerceAtLeast(1).toFloat()
    return if (controlsVisible) {
        if (blockedBottomPx > 0) {
            val rawBotEnd = ((fullH - blockedBottomPx.toFloat()) / fullH).coerceIn(0.45f, 0.90f)
            val rawBotStart = ((fullH - blockedBottomPx.toFloat() - visibleFadeHeightPx.coerceAtLeast(0f)) / fullH)
                .coerceIn(topFeatherEnd + 0.02f, (rawBotEnd - 0.02f).coerceAtLeast(topFeatherEnd + 0.02f))
            rawBotStart to rawBotEnd
        } else {
            0.56f to 0.69f
        }
    } else {
        val rawBotStart = ((safeH - hiddenFadeHeightPx.coerceAtLeast(0f)) / fullH).coerceIn(0.78f, 0.91f)
        val rawBotEnd = (safeH / fullH).coerceIn(rawBotStart + 0.03f, 0.99f)
        rawBotStart to rawBotEnd
    }
}

private fun measureCurrentAudioLeadMs(am: AudioManager?): Double {
    val frames = am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toDoubleOrNull()
    val sr = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toDoubleOrNull()
    val outputs: List<AudioDeviceInfo> = if (am == null) {
        emptyList()
    } else {
        val routed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                am.getAudioDevicesForAttributes(attrs)
            }.getOrNull().orEmpty()
        } else {
            emptyList()
        }
        routed.ifEmpty { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }
    }
    val hasBt = outputs.any {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
    }
    val hasUsb = outputs.any {
        it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
    }
    return computeAudioLeadMs(frames, sr, isBluetoothOutput = hasBt, isUsbOutput = hasUsb)
}

private val EmptyInterludeState = InterludeState()

/** Non-Compose mutable tracker committed from SideEffect/onClick so recomposition restarts cannot skew seek detection. */
private class LyricAnchorState {
    var lastAnchorEffMs: Double = -1.0
    var monotonicAnchor: Int = -1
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
    onTapSurface: () -> Unit = {},
    onRevealControls: () -> Unit = {},
    onSeek: (Long) -> Unit,
    onRefetch: () -> Unit,
    modifier: Modifier = Modifier,
    pagePadX: Dp = 24.dp,
    blockedBottomPx: Int = 0,
    controlsGuardHeightPx: Int = blockedBottomPx,
) {
    val glassQualityStr = if (highQuality) "high" else "reduced"
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var audioLeadMs by remember(audioManager) {
        mutableDoubleStateOf(measureCurrentAudioLeadMs(audioManager))
    }
    DisposableEffect(audioManager) {
        if (audioManager == null) return@DisposableEffect onDispose {}
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                audioLeadMs = measureCurrentAudioLeadMs(audioManager)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                audioLeadMs = measureCurrentAudioLeadMs(audioManager)
            }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { audioManager.unregisterAudioDeviceCallback(callback) }
    }
    LaunchedEffect(isPlaying, audioManager) {
        if (isPlaying && audioManager != null) {
            audioLeadMs = measureCurrentAudioLeadMs(audioManager)
        }
    }

    // Low-jitter vsync clock compensating AudioTrack HAL output buffer latency without reset jitter.
    val reportedPosMs by positionMsFlow.collectAsState()
    var livePosMs by remember(lyrics) { mutableDoubleStateOf(reportedPosMs.toDouble()) }
    var anchorPosMs by remember(lyrics) { mutableDoubleStateOf(reportedPosMs.toDouble()) }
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
    val hasIntroSlot = (lyrics?.lines?.firstOrNull()?.startMs ?: 0L) >= 2_000L
    val interludeGaps = remember(lyrics) { lyrics?.computeInterludes().orEmpty() }
    val displayEntries = remember(lyrics, interludeGaps) { buildLyricDisplayEntries(lyrics, interludeGaps) }
    val interludeState = remember(lyrics, effectivePos, interludeGaps, hasIntroSlot) {
        if (lyrics == null || (interludeGaps.isEmpty() && !hasIntroSlot)) {
            EmptyInterludeState
        } else {
            lyrics.interludeStateAt(effectivePos, interludeGaps)
        }
    }
    var lastMidGapAfterLine by remember(lyrics) { mutableIntStateOf(-2) }
    SideEffect {
        if (interludeState.active && !interludeState.isIntro) {
            lastMidGapAfterLine = interludeState.afterLineIndex
        } else if (lastMidGapAfterLine >= 0) {
            val nextStart = lyrics?.lines?.getOrNull(lastMidGapAfterLine + 1)?.startMs ?: Long.MAX_VALUE
            if (effectivePosDouble >= nextStart.toDouble() || effectivePosDouble < (lyrics?.lines?.getOrNull(lastMidGapAfterLine)?.startMs ?: 0L).toDouble()) {
                lastMidGapAfterLine = -2
            }
        }
    }
    val exitingMidGapAfterLine = if (!interludeState.active && lastMidGapAfterLine >= 0) lastMidGapAfterLine else -2

    val anchorState = remember(lyrics) { LyricAnchorState() }

    val frameSnapshot = remember(lyrics, effectivePosDouble, glassQualityStr, interludeGaps) {
        if (lyrics == null) {
            LyricsFrameSnapshot(-1, emptyList())
        } else {
            val soughtBackward = anchorState.lastAnchorEffMs >= 0.0 && effectivePosDouble < anchorState.lastAnchorEffMs - 550.0
            lyrics.computeFrameSnapshot(
                effectiveMs = effectivePosDouble,
                glassQuality = glassQualityStr,
                cachedGaps = interludeGaps,
                prevAnchor = anchorState.monotonicAnchor,
                soughtBackward = soughtBackward,
            )
        }
    }
    val anchorIdx = frameSnapshot.anchorIndex
    // Hold scroll anchor on the previous line until word 0 actually starts sweeping so
    // scroll glide, active-line scale, and word tracing all start on the exact same frame.
    val scrollAnchorIdx = resolveScrollAnchorIndex(lyrics, anchorIdx, effectivePosDouble)
    SideEffect {
        if (lyrics != null) {
            anchorState.lastAnchorEffMs = effectivePosDouble
            if (scrollAnchorIdx != anchorState.monotonicAnchor) {
                val firstW = lyrics.lines.getOrNull(scrollAnchorIdx)?.words?.firstOrNull()?.startMs ?: -1L
                Log.i(
                    "Mochy",
                    "[anchor-glide] idx=$scrollAnchorIdx effMs=${effectivePosDouble.roundToInt()} firstWordMs=$firstW leadMs=${if (firstW >= 0L) (effectivePosDouble - firstW).roundToInt() else 0}",
                )
                anchorState.monotonicAnchor = scrollAnchorIdx
            }
        }
    }

    val listState = remember(lyrics) { LazyListState() }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    // Lock the height used for typography/spacing to the largest height seen for the current width
    // so appearing/disappearing controls or transient overlays never resize fontSp or re-wrap lyrics.
    var layoutHeightPx by remember { mutableIntStateOf(0) }
    var autoFollow by remember(lyrics) { mutableStateOf(true) }
    var lastUserScrollMs by remember(lyrics) { mutableLongStateOf(0L) }
    var hasSettledInitialScroll by remember(lyrics) { mutableStateOf(false) }
    val density = LocalDensity.current
    val winSize = LocalWindowInfo.current.containerSize
    // Drive ALL typography, spacing, scale headroom, and padding from the actual lyrics container
    // dimensions + fontScale (seeded from LocalWindowInfo so frame 0 already matches the settled size).
    val metrics = remember(viewportWidthPx, layoutHeightPx, winSize.width, winSize.height, density.density, density.fontScale) {
        val wPx = if (viewportWidthPx > 0) viewportWidthPx else winSize.width.coerceAtLeast(1)
        val hPx = if (layoutHeightPx > 0) layoutHeightPx else (winSize.height * 0.85f).roundToInt().coerceAtLeast(1)
        computeLyricsLayoutMetrics(wPx / density.density, hPx / density.density, fontScale = density.fontScale)
    }
    val mainFontSp = metrics.mainFontSp
    val entrySpacingDp = metrics.entrySpacingDp.dp
    val currentAnchorState = rememberUpdatedState(scrollAnchorIdx)

    LaunchedEffect(lyrics, mainFontSp, entrySpacingDp) {
        if (lyrics != null) {
            var orphanParens = 0
            for (l in lyrics.lines) {
                var depth = 0
                var bad = false
                for (ch in l.text) {
                    if (ch == '(') depth++ else if (ch == ')') {
                        depth--
                        if (depth < 0) bad = true
                    }
                }
                if (depth != 0) bad = true
                if (bad || l.backgroundText.contains('(') || l.backgroundText.contains(')')) orphanParens++
            }
            Log.i(
                "Mochy",
                "[lyric-telemetry] source=\"${lyrics.source}\" fmt=${lyrics.formatTag} wordSynced=${lyrics.isWordSynced} lines=${lyrics.lines.size} bgAttached=${lyrics.lines.count { it.backgroundText.isNotEmpty() }} bgStandalone=${lyrics.lines.count { it.isBackground }} duetRight=${lyrics.lines.count { it.isDuetRight }} writers=${lyrics.songWriters.size} orphanParens=$orphanParens fontSp=${"%.1f".format(mainFontSp)} gapDp=${entrySpacingDp.value.toInt()}",
            )
        }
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

    val manualTargetOffsetPx = with(density) { (mainFontSp * 1.4f).sp.toPx() }
    val manualCenterIdx by remember(manualTargetOffsetPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            val targetY = info.viewportStartOffset + info.beforeContentPadding + manualTargetOffsetPx
            info.visibleItemsInfo.minByOrNull { abs((it.offset + it.size * 0.5f) - targetY) }?.index
                ?: currentAnchorState.value
        }
    }

    val activeDisplayIdx = resolveActiveDisplayIndex(
        entries = displayEntries,
        scrollAnchorLineIdx = scrollAnchorIdx,
        interludeState = interludeState,
        exitingMidGapAfterLine = exitingMidGapAfterLine,
    )
    // Track whether an intro or mid-song interlude row is currently collapsing to 0.dp.
    // Its own height collapse already pulls the upcoming line smoothly up to the top anchor slot,
    // so we MUST skip animateScrollBy when stepping off an interlude row (prevents double-scroll overshoot).
    val isFirstLineStarting = scrollAnchorIdx >= 0
    var lastScrolledTargetItem by remember(lyrics) { mutableIntStateOf(Int.MIN_VALUE) }
    LaunchedEffect(lyrics, autoFollow, viewportWidthPx, viewportHeightPx, activeDisplayIdx) {
        if (!autoFollow || lyrics == null || viewportWidthPx <= 0 || viewportHeightPx <= 0) return@LaunchedEffect
        val desiredItem = if (!lyrics.isSynced) 0 else activeDisplayIdx
        if (!hasSettledInitialScroll) {
            listState.scrollToItem(index = desiredItem, scrollOffset = 0)
            withFrameNanos { }
            val settled = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == desiredItem }
            Log.i(
                "Mochy",
                "[lyrics-settle] vw=${viewportWidthPx}x$viewportHeightPx item=$desiredItem offset=${settled?.offset ?: 0} fontSp=${"%.1f".format(mainFontSp)} gapDp=${"%.1f".format(metrics.entrySpacingDp)} textWFrac=${"%.3f".format(metrics.textWidthFraction)}",
            )
            lastScrolledTargetItem = desiredItem
            hasSettledInitialScroll = true
            return@LaunchedEffect
        }
        if (!lyrics.isSynced || desiredItem == lastScrolledTargetItem) return@LaunchedEffect
        val prevEntry = displayEntries.getOrNull(lastScrolledTargetItem)
        val curEntry = displayEntries.getOrNull(desiredItem)
        lastScrolledTargetItem = desiredItem
        // Stepping straight from a collapsing IntroDots / MidInterludeDots to the very next Line:
        // let the interlude slot's own height collapse glide that Line up to offset 0 with zero overshoot.
        val followsCollapsingDots = (prevEntry is LyricDisplayEntry.IntroDots || prevEntry is LyricDisplayEntry.MidInterludeDots) &&
            curEntry is LyricDisplayEntry.Line
        if (followsCollapsingDots && isFirstLineStarting) {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo.firstOrNull { it.index == desiredItem }
            val desiredOffset = computeAndroidTopAnchorOffsetPx(info.beforeContentPadding) - info.beforeContentPadding
            if (visible == null) {
                listState.scrollToItem(index = desiredItem, scrollOffset = 0)
            } else if (visible.offset < desiredOffset - 6) {
                listState.animateScrollBy(
                    (visible.offset - desiredOffset).toFloat(),
                    animationSpec = tween(durationMillis = LYRIC_GLIDE_DURATION_MS, easing = GlideEasing),
                )
            }
            return@LaunchedEffect
        }
        val info = listState.layoutInfo
        val targetFromTop = computeAndroidTopAnchorOffsetPx(info.beforeContentPadding)
        val desiredOffset = targetFromTop - info.beforeContentPadding
        val visible = info.visibleItemsInfo.firstOrNull { it.index == desiredItem }
        if (visible != null) {
            val delta = (visible.offset - desiredOffset).toFloat()
            if (abs(delta) > 4f) {
                listState.animateScrollBy(
                    delta,
                    animationSpec = tween(durationMillis = LYRIC_GLIDE_DURATION_MS, easing = GlideEasing),
                )
            }
        } else {
            listState.scrollToItem(index = desiredItem, scrollOffset = 0)
            withFrameNanos { }
            val afterInfo = listState.layoutInfo
            val laidOut = afterInfo.visibleItemsInfo.firstOrNull { it.index == desiredItem }
            val afterTarget = computeAndroidTopAnchorOffsetPx(afterInfo.beforeContentPadding)
            val afterDesired = afterTarget - afterInfo.beforeContentPadding
            if (laidOut != null && abs(laidOut.offset - afterDesired) > 6) {
                listState.animateScrollBy(
                    (laidOut.offset - afterDesired).toFloat(),
                    animationSpec = tween(durationMillis = LYRIC_GLIDE_DURATION_MS, easing = GlideEasing),
                )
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
                .onSizeChanged {
                    if (it.width > 0 && it.width != viewportWidthPx) {
                        viewportWidthPx = it.width
                        layoutHeightPx = it.height
                    }
                    if (it.height > 0) {
                        viewportHeightPx = it.height
                        if (it.height > layoutHeightPx) layoutHeightPx = it.height
                    }
                },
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
                    // Minimal 16.dp breathing room beneath the header cover art; narrow 4.dp top edge feather
                    // keeps 100% alpha across the active line while outgoing lines fade cleanly.
                    val navInsetDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
                    val navInsetPx = with(density) { WindowInsets.navigationBars.getBottom(density) }
                    val fullH = viewportHeightPx.coerceAtLeast(1).toFloat()
                    val topPad = metrics.topPadDp.dp
                    val botPad = with(density) { (viewportHeightPx * metrics.bottomPaddingRatio).toDp().coerceAtLeast(240.dp) } + navInsetDp
                    val topFeatherEnd = (with(density) { 4.dp.toPx() } / fullH).coerceIn(0.004f, 0.015f)
                    val (rawBotStart, rawBotEnd) = computeLyricsBottomFadeBand(
                        controlsVisible = controlsVisible,
                        viewportHeightPx = viewportHeightPx,
                        navInsetPx = navInsetPx,
                        blockedBottomPx = blockedBottomPx,
                        topFeatherEnd = topFeatherEnd,
                        hiddenFadeHeightPx = with(density) { 52.dp.toPx() },
                        visibleFadeHeightPx = with(density) { 72.dp.toPx() },
                    )
                    val maskAnimMs = if (controlsVisible) 400 else 820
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
                    val guardHeightState = rememberUpdatedState(controlsGuardHeightPx)
                    val navInsetState = rememberUpdatedState(navInsetPx)
                    val viewportHState = rememberUpdatedState(viewportHeightPx)
                    val listRevealAlpha by animateFloatAsState(
                        targetValue = if (hasSettledInitialScroll) 1f else 0f,
                        animationSpec = tween(durationMillis = 80, easing = OutCubicEasing),
                        label = "lyricsRevealAlpha",
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = listRevealAlpha }
                            .pointerInput(Unit) {
                                val slop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    val startX = down.position.x
                                    val startY = down.position.y
                                    val inControlsZone = isInControlsTouchZone(
                                        tapY = startY,
                                        viewportHeightPx = viewportHState.value,
                                        measuredControlsHeightPx = guardHeightState.value,
                                        navInsetPx = navInsetState.value,
                                    )
                                    var exceededSlop = false
                                    while (true) {
                                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!exceededSlop) {
                                            val dx = change.position.x - startX
                                            val dy = change.position.y - startY
                                            if (hypot(dx.toDouble(), dy.toDouble()) > slop) {
                                                exceededSlop = true
                                            }
                                        }
                                        if (change.changedToUp()) {
                                            if (!exceededSlop && inControlsZone) {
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
                            .drawWithCache {
                                val fadeBrush = Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    topFeatherEnd to Color.White,
                                    botFadeStart to Color.White,
                                    botFadeEnd to Color.Transparent,
                                    1.0f to Color.Transparent,
                                    startY = 0f,
                                    endY = size.height,
                                )
                                onDrawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = fadeBrush,
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                            },
                        contentPadding = PaddingValues(start = pagePadX, end = pagePadX, top = topPad, bottom = botPad),
                    ) {
                        items(displayEntries, key = { it.stableKey }) { entry ->
                            when (entry) {
                                is LyricDisplayEntry.IntroDots -> {
                                    InterludeDotsSlot(
                                        visible = interludeState.active && interludeState.isIntro,
                                        progress = interludeState.progress,
                                        active = isPlaying,
                                        mainFontSp = mainFontSp,
                                        bottomSpacingDp = entrySpacingDp,
                                        isIntro = true,
                                    )
                                }
                                is LyricDisplayEntry.MidInterludeDots -> {
                                    val showMid = interludeState.active &&
                                        !interludeState.isIntro &&
                                        interludeState.afterLineIndex == entry.gap.afterLineIndex
                                    InterludeDotsSlot(
                                        visible = showMid,
                                        progress = interludeState.progress,
                                        active = isPlaying,
                                        mainFontSp = mainFontSp,
                                        bottomSpacingDp = entrySpacingDp,
                                        isIntro = false,
                                    )
                                }
                                is LyricDisplayEntry.Line -> {
                                    val idx = entry.lineIndex
                                    val line = entry.line
                                    val st = frameSnapshot.states.getOrElse(idx) { LineFrameState() }
                                    val isManual = !autoFollow && lyrics.isSynced
                                    val manualEntry = displayEntries.getOrNull(manualCenterIdx)
                                    val manualFocus = when (manualEntry) {
                                        is LyricDisplayEntry.Line -> manualEntry.lineIndex
                                        is LyricDisplayEntry.MidInterludeDots -> manualEntry.gap.afterLineIndex
                                        else -> maxOf(0, scrollAnchorIdx)
                                    }
                                    val isMidGapActive = interludeState.active && !interludeState.isIntro
                                    val rowAnchorDist = when {
                                        isMidGapActive && idx <= interludeState.afterLineIndex -> idx - interludeState.afterLineIndex - 1
                                        isMidGapActive -> idx - interludeState.afterLineIndex
                                        exitingMidGapAfterLine >= 0 && idx <= exitingMidGapAfterLine -> idx - exitingMidGapAfterLine - 1
                                        exitingMidGapAfterLine >= 0 -> idx - exitingMidGapAfterLine
                                        scrollAnchorIdx >= 0 -> idx - scrollAnchorIdx
                                        else -> idx + 1
                                    }
                                    // Only pass the 60-120 Hz clock to rows that actually read it (active, bg-vocal, or fading bg slot)
                                    // so Compose skips all ordinary inactive rows on every animation frame.
                                    val hasBg = line.isBackground || line.backgroundText.isNotEmpty()
                                    val bgStartMs = line.backgroundWords.firstOrNull()?.startMs ?: line.startMs
                                    val bgEndMs = line.backgroundWords.lastOrNull()?.endMs
                                        ?: (if (line.endMs > line.startMs) line.endMs else line.startMs + 4_000L)
                                    val lineEndMs = maxOf(
                                        line.endMs.toDouble(),
                                        line.words.lastOrNull()?.endMs?.toDouble() ?: 0.0,
                                    )
                                    val inElevationReleaseTail = lyrics.isWordSynced &&
                                        line.words.isNotEmpty() &&
                                        effectivePosDouble >= line.startMs.toDouble() &&
                                        effectivePosDouble <= lineEndMs + WORD_ELEVATION_RELEASE_TAIL_MS
                                    val rowPosDouble = if (
                                        st.active ||
                                        st.awakening > 0f ||
                                        rowAnchorDist in -1..1 ||
                                        inElevationReleaseTail ||
                                        (hasBg && isBackgroundRowHot(effectivePosDouble, line.startMs, line.endMs, bgStartMs, bgEndMs))
                                    ) {
                                        effectivePosDouble
                                    } else {
                                        0.0
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = if (idx < lyrics.lines.lastIndex) entrySpacingDp else 0.dp),
                                    ) {
                                        LyricEntryRow(
                                            line = line,
                                            frameState = st,
                                            anchorDist = rowAnchorDist,
                                            manualDist = idx - manualFocus,
                                            isSynced = lyrics.isSynced,
                                            isWordSynced = lyrics.isWordSynced,
                                            isManualScroll = isManual,
                                            effectivePosDouble = rowPosDouble,
                                            metrics = metrics,
                                            glassQuality = glassQualityStr,
                                            onClick = {
                                                if (lyrics.isSynced && !st.active) {
                                                    anchorState.lastAnchorEffMs = line.startMs.toDouble()
                                                    anchorState.monotonicAnchor = idx
                                                    lastMidGapAfterLine = -2
                                                    autoFollow = true
                                                    onSeek(line.startMs)
                                                    onRevealControls()
                                                } else {
                                                    onTapSurface()
                                                }
                                            },
                                        )
                                    }
                                }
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
                                            "https://unison.betterlyrics.org/song/${Uri.encode(lyrics.unisonSongId)}"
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
                                .offset { IntOffset(0, -syncBottomPad.roundToPx()) }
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
