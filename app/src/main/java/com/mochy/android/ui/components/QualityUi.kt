package com.mochy.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.theme.InterFontFamily

@Composable
fun AudioQualityBadge(
    track: Track,
    compact: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLossless = !track.isOnline && FormatBadge.isLossless(track.mimeType, track.filePath)
    val label = when {
        isLossless && track.bitsPerSample >= 24 && track.sampleRateHz > 48_000 -> "Hi-Res Lossless"
        isLossless -> "Lossless"
        else -> FormatBadge.formatAudioBadge(track)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.11f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 8.dp else 11.dp, vertical = if (compact) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        if (isLossless) {
            Icon(
                painter = painterResource(R.drawable.ic_lossless_wave),
                contentDescription = "Lossless",
                tint = Color.White.copy(alpha = 0.94f),
                modifier = Modifier
                    .width(if (compact) 14.dp else 18.dp)
                    .height(if (compact) 8.dp else 10.dp),
            )
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.95f),
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = if (compact) 10.sp else 11.sp,
            maxLines = 1,
        )
    }
}

/**
 * Two-tone frosted Liquid Glass Audio Quality modal matching
 * /home/lavi/Musicapp/qml/components/AudioQualityDialog.qml.
 */
@Composable
fun AudioQualityDialog(
    visible: Boolean,
    track: Track?,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible && track != null,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        val t = track ?: return@AnimatedVisibility
        val isLossless = !t.isOnline && FormatBadge.isLossless(t.mimeType, t.filePath)
        val tier = when {
            isLossless && t.bitsPerSample >= 24 && t.sampleRateHz > 48_000 -> "Hi-Res Lossless"
            isLossless -> "Lossless"
            t.isOnline -> "Online Audio Stream"
            else -> "Compressed Audio"
        }
        val spec = FormatBadge.formatAudioBadge(t)
        val desc = when {
            isLossless -> "Bit-accurate local lossless audio decoded directly via Media3 / ExoPlayer with no lossy transcoding."
            t.isOnline -> "Adaptive compressed audio stream fetched live via YouTube extractor and decoded natively by ExoPlayer."
            else -> "Standard local compressed audio playback decoded cleanly by Media3 / ExoPlayer."
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            LiquidGlassSurface(
                modifier = Modifier
                    .padding(horizontal = 28.dp)
                    .fillMaxWidth()
                    .animateEnterExit(enter = scaleIn(initialScale = 0.92f), exit = scaleOut(targetScale = 0.94f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
                cornerRadius = 24.dp,
                tintColor = Color(0xFF161822),
                tintAlpha = 0.92f,
                borderAlpha = 0.28f,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 26.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (isLossless) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lossless_wave),
                            contentDescription = "Lossless wave",
                            tint = Color.White,
                            modifier = Modifier
                                .width(76.dp)
                                .height(42.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.90f),
                            modifier = Modifier.size(38.dp),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = tier,
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.12f))
                            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = spec,
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = desc,
                        color = Color.White.copy(alpha = 0.72f),
                        fontFamily = InterFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(22.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "OK",
                            color = Color(0xFF0C0D12),
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }
}
