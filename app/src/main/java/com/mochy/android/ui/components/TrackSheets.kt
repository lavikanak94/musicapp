package com.mochy.android.ui.components

import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.SavedPlaylist
import com.mochy.android.data.Track
import com.mochy.android.ui.theme.InterFontFamily

/**
 * Track context bottom sheet with cover header, quick actions, and playlist options.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackContextSheet(
    track: Track,
    artwork: Bitmap?,
    isLiked: Boolean,
    playlists: List<SavedPlaylist>,
    onDismiss: () -> Unit,
    onToggleLike: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onStartAutomix: () -> Unit,
    onAddToPlaylist: (Long) -> Unit,
    onCreatePlaylist: () -> Unit,
    onRefetchLyrics: () -> Unit,
    onQualityInfo: () -> Unit,
    onGoToArtist: (() -> Unit)? = null,
    onGoToAlbum: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xE60B0B0B),
        scrimColor = Color.Black.copy(alpha = 0.58f),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Unboxed editorial header (no outer rectangle, no duplicate AudioQuality pill)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artwork != null) {
                        Image(artwork.asImageBitmap(), contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(painterResource(R.drawable.ic_small_brand_logo), contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = FormatBadge.formatTrackSubtitle(track.artist, track.album)
                    if (sub.isNotEmpty()) {
                        Text(sub, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // Borderless translucent 4-action quick tiles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickVectorTile(
                    icon = if (isLiked) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    tint = if (isLiked) Color(0xFFFFD60A) else Color.White,
                    label = if (isLiked) "Liked" else "Like",
                    modifier = Modifier.weight(1f),
                ) { onToggleLike(); onDismiss() }
                QuickVectorTile(
                    icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    tint = Color.White,
                    label = "Play Next",
                    modifier = Modifier.weight(1f),
                ) { onPlayNext(); onDismiss() }
                QuickTile(R.drawable.ic_queue, "Add Queue", Modifier.weight(1f)) { onAddToQueue(); onDismiss() }
                QuickTile(R.drawable.ic_automix_infinity, "Automix", Modifier.weight(1f)) { onStartAutomix(); onDismiss() }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.5.dp)

            // Flat, boxless action list directly on the neutral dark transparent sheet
            Column(modifier = Modifier.fillMaxWidth()) {
                SheetRowTrailing(
                    iconRes = R.drawable.ic_lossless_wave,
                    label = "Audio Quality",
                    trailing = "${FormatBadge.formatAudioBadge(track)}  ›",
                ) {
                    onDismiss(); onQualityInfo()
                }
                if (onGoToArtist != null && track.artist.isNotBlank() && track.artist != "Unknown Artist") {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.07f), thickness = 0.5.dp)
                    SheetVectorRow(Icons.Rounded.PersonOutline, "Go to Artist") {
                        onDismiss(); onGoToArtist()
                    }
                }
                if (onGoToAlbum != null && (track.albumBrowseId.isNotBlank() || (track.album.isNotBlank() && track.album != "Unknown Album"))) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.07f), thickness = 0.5.dp)
                    SheetRow(R.drawable.ic_home, "Go to Album") {
                        onDismiss(); onGoToAlbum()
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.07f), thickness = 0.5.dp)
                SheetRow(R.drawable.ic_refresh, "Refetch Synced Lyrics") {
                    onRefetchLyrics(); onDismiss()
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.07f), thickness = 0.5.dp)
                SheetRow(R.drawable.ic_plus, "New Playlist…") {
                    onDismiss(); onCreatePlaylist()
                }
            }

            if (playlists.isNotEmpty()) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.5.dp)
                Text("Add to Playlist", color = Color.White.copy(alpha = 0.56f), fontFamily = InterFontFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp))
                Column(modifier = Modifier.fillMaxWidth()) {
                    playlists.forEachIndexed { i, pl ->
                        if (i > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.07f), thickness = 0.5.dp)
                        SheetRow(R.drawable.ic_library, "${pl.name} (${pl.trackCount})") {
                            onAddToPlaylist(pl.id); onDismiss()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickVectorTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, color = Color.White.copy(alpha = 0.90f), fontFamily = InterFontFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun QuickTile(
    @DrawableRes iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(painterResource(iconRes), contentDescription = label, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, color = Color.White.copy(alpha = 0.90f), fontFamily = InterFontFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SheetRowTrailing(
    @DrawableRes iconRes: Int,
    label: String,
    trailing: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = Color.White.copy(alpha = 0.90f), modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(trailing, color = Color.White.copy(alpha = 0.50f), fontFamily = InterFontFamily, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun SheetVectorRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = Color.White.copy(alpha = 0.90f), modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SheetRow(@DrawableRes iconRes: Int, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = Color.White.copy(alpha = 0.90f), modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF0121214),
        titleContentColor = Color.White,
        title = { Text("New Playlist", fontFamily = InterFontFamily, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("Playlist name", fontFamily = InterFontFamily) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Color.White,
                    focusedPlaceholderColor = Color.White.copy(alpha = 0.50f),
                    unfocusedPlaceholderColor = Color.White.copy(alpha = 0.45f),
                    focusedBorderColor = Color.White.copy(alpha = 0.72f),
                    unfocusedBorderColor = Color.White.copy(alpha = 0.30f),
                ),
            )
        },
        confirmButton = {
            val canCreate = name.isNotBlank()
            TextButton(
                enabled = canCreate,
                onClick = {
                    onCreate(name.trim())
                    onDismiss()
                },
            ) {
                Text(
                    "Create",
                    color = Color.White.copy(alpha = if (canCreate) 1f else 0.38f),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color.White.copy(alpha = 0.70f), fontFamily = InterFontFamily)
            }
        },
    )
}
