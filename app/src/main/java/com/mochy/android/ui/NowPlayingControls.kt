package com.mochy.android.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.ui.components.AudioQualityBadge
import com.mochy.android.ui.glass.AppleScrubber
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun TimeLabelsRow(
    track: Track,
    isResolvingStream: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onQualityClick: () -> Unit,
) {
    // Only emit at 1 Hz second boundaries instead of every 32 ms tick (31x fewer recompositions).
    val positionSecFlow = remember(positionMsFlow) {
        positionMsFlow.map { it / 1_000L }.distinctUntilChanged()
    }
    val positionSec by positionSecFlow.collectAsState(initial = 0L)
    val positionMs = positionSec * 1_000L
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    ) {
        Text(
            text = FormatBadge.formatDuration(positionMs),
            color = Color.White.copy(alpha = 0.72f),
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .heightIn(min = 26.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!isResolvingStream) {
                AudioQualityBadge(track = track, onClick = onQualityClick)
            }
        }
        Text(
            text = FormatBadge.formatRemaining(positionMs, durationMs),
            color = Color.White.copy(alpha = 0.72f),
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
internal fun NowPlayingTransportBlock(
    track: Track,
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    activePage: String,
    lyricsArmed: Boolean = activePage == "lyrics",
    isLyricsMorphedContext: Boolean,
    morphProgressProvider: () -> Float,
    onSeek: (Long) -> Unit,
    onOpenQualityDialog: () -> Unit,
    onToggleShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit,
    onPageChange: (String) -> Unit,
    onLyricsTap: () -> Unit = { onPageChange(if (activePage == "lyrics") "artwork" else "lyrics") },
    onQueueTap: () -> Unit = { onPageChange(if (activePage == "queue") "artwork" else "queue") },
) {
    AppleScrubber(positionMsFlow = positionMsFlow, durationMs = state.durationMs, onSeek = onSeek)
    TimeLabelsRow(
        track = track,
        isResolvingStream = state.isResolvingStream,
        positionMsFlow = positionMsFlow,
        durationMs = state.durationMs,
        onQualityClick = onOpenQualityDialog,
    )
    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TransportGlyphButton(
            onClick = onToggleShuffle,
            size = 40.dp,
            contentDescription = "Shuffle",
        ) {
            Icon(
                painterResource(R.drawable.ic_shuffle),
                contentDescription = "Shuffle",
                tint = if (state.shuffleEnabled) Color.White else Color.White.copy(alpha = 0.48f),
                modifier = Modifier.size(19.dp),
            )
        }
        TransportGlyphButton(
            onClick = onPrevious,
            size = 52.dp,
            contentDescription = "Previous",
        ) {
            Icon(painterResource(R.drawable.ic_prev), contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(32.dp))
        }
        TransportGlyphButton(
            onClick = onPlayPause,
            size = 64.dp,
            contentDescription = "Play/Pause",
        ) {
            if (state.isResolvingStream) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
            } else {
                val showPause = state.isPlayIntended || state.isPlaying
                Icon(
                    painterResource(if (showPause) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = if (showPause) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        TransportGlyphButton(
            onClick = onNext,
            size = 52.dp,
            contentDescription = "Next",
        ) {
            Icon(painterResource(R.drawable.ic_next), contentDescription = "Next", tint = Color.White, modifier = Modifier.size(32.dp))
        }
        TransportGlyphButton(
            onClick = onCycleRepeat,
            size = 40.dp,
            contentDescription = "Repeat",
        ) {
            Icon(
                painterResource(if (state.repeatMode == RepeatModeState.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat),
                contentDescription = "Repeat",
                tint = if (state.repeatMode != RepeatModeState.OFF) Color.White else Color.White.copy(alpha = 0.48f),
                modifier = Modifier.size(19.dp),
            )
        }
    }
    Spacer(Modifier.height(14.dp))
    Box(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(width = 38.dp, height = 34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (lyricsArmed) Color.White.copy(alpha = 0.20f) else Color.Transparent)
                .clickable(onClick = onLyricsTap),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_lyrics),
                contentDescription = "Lyrics",
                tint = if (lyricsArmed) Color.White else Color.White.copy(alpha = 0.56f),
                modifier = Modifier.size(20.dp),
            )
        }

        // Single non-duplicate borderless glass lyrics badge ("TTML" / "Word" / "LRC" / "Text") dead-center on utility row.
        val lyricsFormatLabel = when {
            state.lyrics == null -> ""
            state.lyrics.formatTag.isNotEmpty() -> state.lyrics.formatTag
            state.lyrics.isOfficialTtml && state.lyrics.isWordSynced -> "TTML"
            state.lyrics.isWordSynced -> "Word"
            state.lyrics.isSynced -> "LRC"
            else -> "Text"
        }
        var lastBadgeLabel by remember { mutableStateOf("") }
        if (lyricsFormatLabel.isNotEmpty() && lastBadgeLabel != lyricsFormatLabel) {
            lastBadgeLabel = lyricsFormatLabel
        }
        // Lyrics -> Artwork: badgeSwitchAlpha holds 1f so opacity follows pure morphProgress across the full 420 ms.
        // Queue -> Artwork: badgeSwitchAlpha holds 0f so the pill never flashes.
        // Lyrics <-> Queue: morphProgress holds 1f and badgeSwitchAlpha runs a smooth 420 ms InOutCubic fade.
        val badgeSwitchAlpha by animateFloatAsState(
            targetValue = if (isLyricsMorphedContext && lyricsFormatLabel.isNotEmpty()) 1f else 0f,
            animationSpec = tween(durationMillis = 420, easing = CubicBezierEasing(0.42f, 0.0f, 0.58f, 1.0f)),
            label = "lyricsBadgeAlpha",
        )
        if (lastBadgeLabel.isNotEmpty() && (isLyricsMorphedContext || badgeSwitchAlpha > 0.005f)) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer {
                        val m = morphProgressProvider().coerceIn(0f, 1f)
                        val effectiveAlpha = (badgeSwitchAlpha * m).coerceIn(0f, 1f)
                        val s = 0.92f + 0.08f * effectiveAlpha
                        alpha = effectiveAlpha
                        scaleX = s
                        scaleY = s
                    }
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = lastBadgeLabel,
                    color = Color.White.copy(alpha = 0.94f),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(width = 38.dp, height = 34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (activePage == "queue") Color.White.copy(alpha = 0.20f) else Color.Transparent)
                .clickable(onClick = onQueueTap),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_queue),
                contentDescription = "Queue & Automix",
                tint = if (activePage == "queue") Color.White else Color.White.copy(alpha = 0.56f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun TransportGlyphButton(
    onClick: () -> Unit,
    size: Dp,
    @Suppress("UNUSED_PARAMETER") contentDescription: String,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.72f),
        label = "transportPressScale",
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) 0.18f else 0.0f,
        animationSpec = tween(durationMillis = if (pressed) 80 else 180),
        label = "transportPressBg",
    )
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(CircleShape)
            .drawBehind {
                if (pressAlpha > 0.002f) {
                    drawRect(color = Color.White, alpha = pressAlpha)
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
