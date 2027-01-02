package com.mochy.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.ui.components.AudioQualityBadge
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun MiniPlayerProgressBar(
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    // Read positionMs strictly inside Canvas draw lambda so 31 Hz ticks never recompose.
    val positionMsState = positionMsFlow.collectAsState()
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 2.dp)
            .height(2.dp)
            .clip(RoundedCornerShape(1.dp)),
    ) {
        val progress = if (durationMs > 0L) (positionMsState.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        drawRect(color = Color.White.copy(alpha = 0.16f))
        val fillW = size.width * progress
        if (fillW > 0.5f) {
            drawRect(color = Color.White.copy(alpha = 0.88f), size = Size(fillW, size.height))
        }
    }
}

@Composable
internal fun MiniPlayerBar(
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    hideThumbForHero: Boolean,
    onArtPositioned: (Rect) -> Unit,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onOpenQueue: () -> Unit,
    onQualityClick: () -> Unit,
) {
    val track = state.currentTrack ?: return
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clickable(onClick = onOpen),
        cornerRadius = 32.dp,
        tintAlpha = 0.94f,
        tintColor = Color(0xFF0C0C0E),
        borderAlpha = 0.32f,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            MiniPlayerProgressBar(
                positionMsFlow = positionMsFlow,
                durationMs = state.durationMs,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { onArtPositioned(it.boundsInRoot()) }
                        .graphicsLayer { alpha = if (hideThumbForHero) 0f else 1f },
                ) {
                    if (track.preferVideo) {
                        Box(
                            modifier = Modifier
                                .size(width = 64.dp, height = 36.dp)
                                .clip(RoundedCornerShape(8.dp)),
                        )
                    } else {
                        ArtworkBox(bitmap = state.artwork, size = 44.dp, corner = 12.dp)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        val cleanArtist = FormatBadge.cleanDisplayLabel(track.artist)
                        if (cleanArtist.isNotEmpty()) {
                            Text(
                                cleanArtist,
                                color = Color.White.copy(alpha = 0.72f),
                                fontFamily = InterFontFamily,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        if (!track.preferVideo) {
                            AudioQualityBadge(track = track, compact = true, onClick = onQualityClick)
                        }
                    }
                }
                IconButton(onClick = onPrevious, modifier = Modifier.size(32.dp)) {
                    Icon(painterResource(R.drawable.ic_prev), contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onPlayPause, modifier = Modifier.size(36.dp)) {
                    Icon(painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play), contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onNext, modifier = Modifier.size(32.dp)) {
                    Icon(painterResource(R.drawable.ic_next), contentDescription = "Next", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onOpenQueue, modifier = Modifier.size(32.dp)) {
                    Icon(painterResource(R.drawable.ic_queue), contentDescription = "Queue", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}
