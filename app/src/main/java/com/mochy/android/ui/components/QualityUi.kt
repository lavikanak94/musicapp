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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.ui.theme.InterFontFamily

/**
 * Borderless translucent Apple Music–style Lossless / Audio Quality pill badge
 * using the 3-strand open sine wave icon.
 */
@Composable
fun AudioQualityBadge(
    track: Track,
    compact: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLossless = FormatBadge.isLossless(track.mimeType, track.filePath)
    val label = when {
        FormatBadge.isHiResFlac(track) -> "Hi-Res Lossless"
        isLossless -> "Lossless"
        else -> FormatBadge.formatAudioBadge(track)
    }

    Row(
        modifier = modifier
            .heightIn(min = if (compact) 24.dp else 26.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = if (compact) 0.12f else 0.14f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 7.dp else 10.dp, vertical = if (compact) 3.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        if (isLossless) {
            Icon(
                painter = painterResource(R.drawable.ic_lossless_wave),
                contentDescription = "Lossless",
                tint = Color.White.copy(alpha = 0.94f),
                modifier = Modifier
                    .width(if (compact) 13.dp else 17.dp)
                    .height(if (compact) 8.dp else 10.dp),
            )
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.95f),
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = if (compact) 10.sp else 10.5.sp,
            maxLines = 1,
        )
    }
}

/**
 * Audio quality dialog showing source format tier and specs.
 */
@Composable
fun AudioQualityDialog(
    visible: Boolean,
    track: Track?,
    onOpenSettings: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible && track != null,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        val t = track ?: return@AnimatedVisibility
        val isLossless = FormatBadge.isLossless(t.mimeType, t.filePath)
        val tier = when {
            FormatBadge.isHiResFlac(t) -> "Hi-Res Lossless"
            isLossless -> "Lossless"
            t.isOnline -> "Online Stream"
            else -> "Compressed Audio"
        }
        val spec = FormatBadge.formatAudioBadge(t)
        val desc = when {
            isLossless && t.isOnline -> "Bit-accurate remote lossless audio stream with no lossy transcoding."
            isLossless -> "Bit-accurate local audio preserving every detail of the original studio master with no lossy compression."
            t.isOnline -> "Adaptive audio stream played directly over the internet. When a matching lossless file is on your device or configured server, Shruti automatically plays it instead."
            else -> "Standard local compressed audio file played directly from your device storage."
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.58f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 28.dp)
                    .fillMaxWidth()
                    .animateEnterExit(enter = scaleIn(initialScale = 0.92f), exit = scaleOut(targetScale = 0.94f))
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xF520222A))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (isLossless) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lossless_wave),
                            contentDescription = "Lossless wave",
                            tint = Color.White,
                            modifier = Modifier
                                .width(84.dp)
                                .height(46.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.90f),
                            modifier = Modifier.size(40.dp),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = tier,
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .padding(horizontal = 13.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = spec,
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = desc,
                        color = Color.White.copy(alpha = 0.72f),
                        fontFamily = InterFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF14151B))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Settings",
                        color = Color(0xFF4DA3FF),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onDismiss()
                                onOpenSettings()
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "OK",
                        color = Color(0xFF4DA3FF),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}
