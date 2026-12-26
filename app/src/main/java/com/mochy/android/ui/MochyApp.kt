package com.mochy.android.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.ui.components.AudioQualityBadge
import com.mochy.android.ui.components.AudioQualityDialog
import com.mochy.android.ui.components.WordSweepLyricsPanel
import com.mochy.android.ui.glass.AppleScrubber
import com.mochy.android.ui.glass.GlassPillBar
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.glass.MeshBackdrop
import com.mochy.android.ui.glass.NavTabItem
import com.mochy.android.ui.theme.InterFontFamily
import com.mochy.android.ui.theme.MochyTypography

@Composable
fun MochyApp(
    state: MochyUiState,
    hasAudioPermission: Boolean,
    onRequestPermission: () -> Unit,
    onRescan: () -> Unit,
    onPickFile: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSearchYouTube: (String) -> Unit,
    onRefreshYouTube: () -> Unit,
    onWebViewCookies: (String) -> Boolean,
    onSignOutYouTube: () -> Unit,
    onOpenPlaylist: (OnlinePlaylist) -> Unit,
    onClosePlaylist: () -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    onRefetchLyrics: () -> Unit,
) {
    var nowPlayingOpen by remember { mutableStateOf(false) }
    var activeTab by remember { mutableIntStateOf(0) } // 0=Discover, 1=Library, 2=Search, 3=Queue
    var showAccountDialog by remember { mutableStateOf(false) }
    var showWebLogin by remember { mutableStateOf(false) }
    var qualityDialogOpen by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(nowPlayingOpen) {
        if (nowPlayingOpen) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val navItems = remember {
        listOf(
            NavTabItem("Discover", Icons.Rounded.Home),
            NavTabItem("Library", Icons.Rounded.LibraryMusic),
            NavTabItem("Search", Icons.Rounded.Search),
            NavTabItem("Queue", Icons.AutoMirrored.Rounded.QueueMusic),
        )
    }

    val filteredLocal = remember(state.tracks, state.searchQuery) {
        val q = state.searchQuery.trim().lowercase()
        if (q.isEmpty()) state.tracks
        else state.tracks.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(primary = Color.White, background = Color(0xFF0A0B10)),
        typography = MochyTypography,
    ) {
        // One shared, continuous GPU OKLab Voronoi mosaic backdrop behind EVERY screen!
        Box(modifier = Modifier.fillMaxSize()) {
            MeshBackdrop(
                palette = state.palette,
                isPlaying = state.isPlaying,
                scrim = 0.20f,
                sharpness = 3.0f,
            )

            // Content shell
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                // Top bar: clean Apple Music–style title + subtle icons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            state.openPlaylist != null -> ""
                            activeTab == 0 -> "Discover"
                            activeTab == 1 -> "Library"
                            activeTab == 2 -> "Search"
                            else -> "Queue"
                        },
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.6).sp,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onPickFile) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = "Open audio file", tint = Color.White.copy(alpha = 0.90f))
                    }
                    IconButton(onClick = { showAccountDialog = true }) {
                        Icon(
                            Icons.Rounded.AccountCircle,
                            contentDescription = "YouTube Account",
                            tint = if (state.ytSignedIn) Color(0xFF76F7B4) else Color.White.copy(alpha = 0.90f),
                        )
                    }
                    IconButton(
                        onClick = {
                            onRescan()
                            onRefreshYouTube()
                        },
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color.White.copy(alpha = 0.90f))
                    }
                }

                if (state.statusError.isNotEmpty()) {
                    Text(
                        text = state.statusError,
                        color = Color(0xFFFF9A9A),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }

                val bottomContentPad = if (state.currentTrack != null) 186.dp else 108.dp
                Box(modifier = Modifier.weight(1f)) {
                    when {
                        state.openPlaylist != null -> {
                            PlaylistDetailView(
                                playlist = state.openPlaylist,
                                tracks = state.openPlaylistTracks,
                                loading = state.openPlaylistLoading,
                                currentTrackId = state.currentTrack?.id,
                                bottomPad = bottomContentPad,
                                onBack = onClosePlaylist,
                                onPlay = { idx ->
                                    onPlayTracks(state.openPlaylistTracks, idx)
                                    nowPlayingOpen = true
                                },
                            )
                        }
                        activeTab == 0 -> {
                            DiscoverView(
                                state = state,
                                bottomPad = bottomContentPad,
                                onSignIn = { showWebLogin = true },
                                onOpenPlaylist = onOpenPlaylist,
                                onPlayTrack = { list, idx ->
                                    onPlayTracks(list, idx)
                                    nowPlayingOpen = true
                                },
                            )
                        }
                        activeTab == 1 -> {
                            if (!hasAudioPermission) {
                                PermissionCard(onRequestPermission = onRequestPermission, onPickFile = onPickFile)
                            } else if (state.isScanning && state.tracks.isEmpty()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = Color.White)
                                }
                            } else if (filteredLocal.isEmpty()) {
                                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        "No local audio files found.\nCopy music to /Music or tap the folder icon.",
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontFamily = InterFontFamily,
                                        fontSize = 15.sp,
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomContentPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    itemsIndexed(filteredLocal, key = { idx, t -> "loc_${t.id}_$idx" }) { idx, track ->
                                        TrackRow(track, isCurrent = state.currentTrack?.id == track.id) {
                                            onPlayTracks(filteredLocal, idx)
                                            nowPlayingOpen = true
                                        }
                                    }
                                }
                            }
                        }
                        activeTab == 2 -> {
                            Column(modifier = Modifier.fillMaxSize()) {
                                OutlinedTextField(
                                    value = state.searchQuery,
                                    onValueChange = {
                                        onSearchChange(it)
                                        onSearchYouTube(it)
                                    },
                                    placeholder = {
                                        Text(
                                            "Search YouTube Music & local",
                                            color = Color.White.copy(alpha = 0.62f),
                                            fontFamily = InterFontFamily,
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.80f)) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(18.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = Color.White.copy(alpha = 0.36f),
                                        unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
                                        focusedContainerColor = Color(0xCC161824),
                                        unfocusedContainerColor = Color(0xAA161824),
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp),
                                )
                                Spacer(Modifier.height(10.dp))
                                if (state.ytSearchLoading) {
                                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(26.dp), strokeWidth = 2.dp)
                                    }
                                }
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomContentPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (state.ytSearchResults.isNotEmpty()) {
                                        item {
                                            Text(
                                                "YouTube Music",
                                                color = Color.White.copy(alpha = 0.78f),
                                                fontFamily = InterFontFamily,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
                                            )
                                        }
                                        itemsIndexed(state.ytSearchResults, key = { idx, t -> "yt_${t.ytVideoId}_$idx" }) { idx, track ->
                                            TrackRow(track, isCurrent = state.currentTrack?.id == track.id) {
                                                onPlayTracks(state.ytSearchResults, idx)
                                                nowPlayingOpen = true
                                            }
                                        }
                                    }
                                    if (filteredLocal.isNotEmpty()) {
                                        item {
                                            Text(
                                                "Local Files",
                                                color = Color.White.copy(alpha = 0.78f),
                                                fontFamily = InterFontFamily,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 2.dp),
                                            )
                                        }
                                        itemsIndexed(filteredLocal, key = { idx, t -> "sloc_${t.id}_$idx" }) { idx, track ->
                                            TrackRow(track, isCurrent = state.currentTrack?.id == track.id) {
                                                onPlayTracks(filteredLocal, idx)
                                                nowPlayingOpen = true
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            if (state.queue.isEmpty()) {
                                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        "Queue is empty. Tap any song to start playing.",
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontFamily = InterFontFamily,
                                        fontSize = 15.sp,
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomContentPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    itemsIndexed(state.queue, key = { idx, t -> "q_${t.id}_$idx" }) { idx, track ->
                                        TrackRow(track, isCurrent = state.currentTrack?.id == track.id) {
                                            onPlayTracks(state.queue, idx)
                                            nowPlayingOpen = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Floating frosted Liquid Glass bottom dock: Mini-Player + GlassPillBar (ZERO text bleed!)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.currentTrack != null) {
                    MiniPlayerBar(
                        state = state,
                        onOpen = { nowPlayingOpen = true },
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onQualityClick = { qualityDialogOpen = true },
                    )
                }
                GlassPillBar(
                    items = navItems,
                    selectedIndex = activeTab,
                    onSelect = {
                        activeTab = it
                        onClosePlaylist()
                    },
                )
            }

            // Account dialog
            if (showAccountDialog) {
                AlertDialog(
                    onDismissRequest = { showAccountDialog = false },
                    containerColor = Color(0xFF171923),
                    titleContentColor = Color.White,
                    textContentColor = Color.White.copy(alpha = 0.85f),
                    title = { Text("YouTube Music Account", fontFamily = InterFontFamily, fontWeight = FontWeight.Bold) },
                    text = {
                        Text(
                            if (state.ytSignedIn) {
                                "Signed in${if (state.ytAccountName.isNotEmpty()) " as ${state.ytAccountName}" else ""}. Your playlists appear in Discover."
                            } else {
                                "Sign in with your YouTube Music account to see your playlists and personalized Discover feed. Cookies stay only on your device."
                            },
                            fontFamily = InterFontFamily,
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showAccountDialog = false
                                if (state.ytSignedIn) onSignOutYouTube() else showWebLogin = true
                            },
                        ) {
                            Text(if (state.ytSignedIn) "Sign Out" else "Sign In", color = Color.White, fontFamily = InterFontFamily)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showAccountDialog = false }) {
                            Text("Close", color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily)
                        }
                    },
                )
            }

            // Full-screen Now Playing overlay (floats directly over the shared MeshBackdrop!)
            AnimatedVisibility(
                visible = nowPlayingOpen && state.currentTrack != null,
                enter = fadeIn(tween(260)) + slideInVertically(tween(340)) { it / 2 },
                exit = fadeOut(tween(220)) + slideOutVertically(tween(280)) { it / 2 },
            ) {
                state.currentTrack?.let { current ->
                    NowPlayingScreen(
                        track = current,
                        state = state,
                        onClose = { nowPlayingOpen = false },
                        onPlayPause = onPlayPause,
                        onSeek = onSeek,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        onToggleShuffle = onToggleShuffle,
                        onCycleRepeat = onCycleRepeat,
                        onOpenQualityDialog = { qualityDialogOpen = true },
                        onAdjustLyricOffset = onAdjustLyricOffset,
                        onResetLyricOffset = onResetLyricOffset,
                        onRefetchLyrics = onRefetchLyrics,
                    )
                }
            }

            // Two-tone frosted Audio Quality modal dialog
            AudioQualityDialog(
                visible = qualityDialogOpen,
                track = state.currentTrack,
                onDismiss = { qualityDialogOpen = false },
            )

            // In-app WebView YouTube Music Sign-In overlay
            if (showWebLogin) {
                YouTubeLoginOverlay(
                    onCookiesReady = { cookies ->
                        if (onWebViewCookies(cookies)) showWebLogin = false
                    },
                    onClose = { showWebLogin = false },
                )
            }
        }
    }
}

@Composable
private fun DiscoverView(
    state: MochyUiState,
    bottomPad: Dp,
    onSignIn: () -> Unit,
    onOpenPlaylist: (OnlinePlaylist) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
) {
    val dedupedPlaylists = remember(state.ytSignedIn, state.ytPlaylists) {
        if (!state.ytSignedIn) return@remember emptyList()
        var liked = OnlinePlaylist("LM", "Liked Music", "Songs you liked on YouTube Music", "")
        val rest = mutableListOf<OnlinePlaylist>()
        for (p in state.ytPlaylists) {
            if (p.playlistId == "LM") liked = p else rest += p
        }
        listOf(liked) + rest
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPad),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (state.ytSignedIn) {
                        "YouTube Music • ${state.ytAccountName.ifEmpty { "Signed in" }}"
                    } else {
                        "YouTube Music • Anonymous"
                    },
                    color = Color.White.copy(alpha = 0.78f),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                if (!state.ytSignedIn) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                            .clickable(onClick = onSignIn)
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                    ) {
                        Text(
                            "Sign in",
                            color = Color(0xFF0C0D12),
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        if (state.ytSignedIn) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Your Playlists",
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(dedupedPlaylists, key = { it.playlistId }) { pl ->
                            OnlinePlaylistCard(pl) { onOpenPlaylist(pl) }
                        }
                    }
                }
            }
        }

        if (state.ytHomeLoading && state.ytHomeShelves.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            }
        }

        items(state.ytHomeShelves) { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    shelf.title,
                    color = Color.White,
                    fontFamily = InterFontFamily,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                if (shelf.playlists.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(shelf.playlists, key = { "${shelf.title}_${it.playlistId}" }) { pl ->
                            OnlinePlaylistCard(pl) { onOpenPlaylist(pl) }
                        }
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        itemsIndexed(shelf.tracks, key = { idx, t -> "${shelf.title}_${t.ytVideoId}_$idx" }) { idx, track ->
                            OnlineTrackCard(track) { onPlayTrack(shelf.tracks, idx) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlinePlaylistCard(playlist: OnlinePlaylist, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = null, playlist.artUrl) {
        value = ArtworkLoader.load(playlist.artUrl)
    }
    Column(
        modifier = Modifier
            .width(148.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(148.dp)
                .shadow(10.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.12f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = playlist.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
            }
        }
        Text(playlist.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(playlist.subtitle, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OnlineTrackCard(track: Track, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = null, track.artUrl) {
        value = ArtworkLoader.load(track.artUrl)
    }
    Column(
        modifier = Modifier
            .width(148.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 148.dp, corner = 16.dp)
        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(track.artist, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlaylistDetailView(
    playlist: OnlinePlaylist,
    tracks: List<Track>,
    loading: Boolean,
    currentTrackId: Long?,
    bottomPad: Dp,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(playlist.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${tracks.size} tracks", color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp)
            }
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        } else if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("No tracks found in this playlist.", color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(tracks, key = { idx, t -> "pl_${t.ytVideoId}_$idx" }) { idx, track ->
                    TrackRow(track, isCurrent = currentTrackId == track.id) { onPlay(idx) }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeLoginOverlay(
    onCookiesReady: (String) -> Unit,
    onClose: () -> Unit,
) {
    var captured by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0C0D12))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Sign in to YouTube Music",
                color = Color.White,
                fontFamily = InterFontFamily,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        private fun checkCookies() {
                            if (captured) return
                            val c = CookieManager.getInstance().getCookie(YouTubeAuthManager.ORIGIN).orEmpty()
                            val parsed = YouTubeAuthManager.parseCookieHeader(c)
                            val hasSap = parsed.containsKey("SAPISID") || parsed.containsKey("__Secure-3PAPISID")
                            val hasSid = parsed.containsKey("SID") || parsed.containsKey("__Secure-3PSID")
                            if (hasSap && hasSid) {
                                captured = true
                                onCookiesReady(c)
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            checkCookies()
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            checkCookies()
                            return false
                        }
                    }
                    loadUrl(YouTubeAuthManager.ORIGIN)
                }
            },
        )
    }
}

@Composable
private fun PermissionCard(onRequestPermission: () -> Unit, onPickFile: () -> Unit) {
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        cornerRadius = 22.dp,
        tintAlpha = 0.80f,
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Allow Audio Access", color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                "Grant access to your music files so Mochy can scan FLAC, ALAC, MP3, M4A, Opus, and WAV tracks.",
                color = Color.White.copy(alpha = 0.78f),
                fontFamily = InterFontFamily,
                fontSize = 14.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0C0D12)),
                    shape = RoundedCornerShape(50),
                ) {
                    Text("Grant Access", fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onPickFile,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.16f), contentColor = Color.White),
                    shape = RoundedCornerShape(50),
                ) {
                    Text("Open File", fontFamily = InterFontFamily)
                }
            }
        }
    }
}

@Composable
private fun TrackRow(track: Track, isCurrent: Boolean, onClick: () -> Unit) {
    val bg = if (isCurrent) Color.White.copy(alpha = 0.18f) else Color(0x9912141E)
    val onlineArt by produceState<Bitmap?>(initialValue = null, track.artUrl) {
        value = if (track.isOnline && track.artUrl.isNotEmpty()) ArtworkLoader.load(track.artUrl) else null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(
                1.dp,
                if (isCurrent) Color.White.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.10f),
                RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkBox(bitmap = onlineArt, size = 48.dp, corner = 11.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = Color.White,
                fontFamily = InterFontFamily,
                fontSize = 15.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${track.artist} • ${if (track.isOnline) "YouTube Music" else FormatBadge.codecLabel(track.mimeType, track.filePath)}",
                color = Color.White.copy(alpha = 0.70f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (track.durationMs > 0L) FormatBadge.formatDuration(track.durationMs) else "",
            color = Color.White.copy(alpha = 0.62f),
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun MiniPlayerBar(
    state: MochyUiState,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onQualityClick: () -> Unit,
) {
    val track = state.currentTrack ?: return
    val progress = if (state.durationMs > 0L) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        cornerRadius = 22.dp,
        tintColor = Color(0xFF10121A),
        tintAlpha = 0.95f,
        borderAlpha = 0.26f,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtworkBox(bitmap = state.artwork, size = 44.dp, corner = 10.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (state.isResolvingStream) "Resolving stream…" else track.artist,
                            color = Color.White.copy(alpha = 0.72f),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!state.isResolvingStream) {
                            AudioQualityBadge(track = track, compact = true, onClick = onQualityClick)
                        }
                    }
                }
                if (state.isResolvingStream) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(22.dp).padding(end = 6.dp))
                } else {
                    IconButton(onClick = onPlayPause) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White)
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(2.5.dp).background(Color.White.copy(alpha = 0.16f))) {
                Box(modifier = Modifier.fillMaxWidth(progress).height(2.5.dp).background(Color.White))
            }
        }
    }
}

@Composable
private fun ArtworkBox(bitmap: Bitmap?, size: Dp, corner: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = "Album artwork", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.80f))
        }
    }
}

@Composable
private fun NowPlayingScreen(
    track: Track,
    state: MochyUiState,
    onClose: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenQualityDialog: () -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    onRefetchLyrics: () -> Unit,
) {
    var showLyrics by remember { mutableStateOf(false) }
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.89f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.78f),
        label = "artScale",
    )

    // Transparent over the shared continuous root MeshBackdrop!
    Box(modifier = Modifier.fillMaxSize()) {
        MeshBackdrop(
            palette = state.palette,
            isPlaying = state.isPlaying,
            scrim = 0.12f,
            sharpness = 3.2f,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 26.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Ultra-subtle Apple Music grabber handle (tap to dismiss)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClose)
                    .padding(top = 4.dp, bottom = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.36f)),
                )
            }

            if (showLyrics) {
                // Compact Apple Music–style header row while lyrics take over the canvas
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtworkBox(bitmap = state.artwork, size = 54.dp, corner = 12.dp, modifier = Modifier.shadow(10.dp, RoundedCornerShape(12.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" — "),
                            color = Color.White.copy(alpha = 0.72f),
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { showLyrics = false }) {
                        Icon(Icons.Rounded.Lyrics, contentDescription = "Hide lyrics", tint = Color.White)
                    }
                }

                WordSweepLyricsPanel(
                    lyrics = state.lyrics,
                    loading = state.lyricsLoading,
                    message = state.lyricsMessage,
                    positionMs = state.positionMs,
                    offsetMs = state.lyricOffsetMs,
                    onSeek = onSeek,
                    onAdjustOffset = onAdjustLyricOffset,
                    onResetOffset = onResetLyricOffset,
                    onRefetch = onRefetchLyrics,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                Spacer(Modifier.weight(0.55f))
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .aspectRatio(1f)
                        .scale(artScale)
                        .shadow(28.dp, RoundedCornerShape(22.dp), ambientColor = Color.Black, spotColor = Color.Black)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.artwork != null) {
                        Image(state.artwork.asImageBitmap(), contentDescription = "Album artwork", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.80f), modifier = Modifier.size(72.dp))
                    }
                }
                Spacer(Modifier.weight(0.65f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" • "),
                            color = Color.White.copy(alpha = 0.76f),
                            fontFamily = InterFontFamily,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { showLyrics = true }) {
                        Icon(
                            Icons.Rounded.Lyrics,
                            contentDescription = "Show lyrics",
                            tint = Color.White.copy(alpha = if (state.lyrics != null) 0.96f else 0.65f),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Exact Apple Music slim rounded tracking bar (expands cleanly on drag!)
            AppleScrubber(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                onSeek = onSeek,
            )

            // Timestamps + clickable Lossless/quality pill centered between them
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    FormatBadge.formatDuration(state.positionMs),
                    color = Color.White.copy(alpha = 0.72f),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
                if (state.isResolvingStream) {
                    Text("Resolving…", color = Color.White.copy(alpha = 0.85f), fontFamily = InterFontFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    AudioQualityBadge(track = track, onClick = onOpenQualityDialog)
                }
                Text(
                    FormatBadge.formatRemaining(state.positionMs, state.durationMs),
                    color = Color.White.copy(alpha = 0.72f),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
            }

            Spacer(Modifier.height(18.dp))

            // Borderless crisp transport controls at rest (matches desktop NowPlayingView.qml)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (state.shuffleEnabled) Color.White else Color.White.copy(alpha = 0.48f),
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(onClick = onPrevious, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onPlayPause),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.isResolvingStream) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
                    } else {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(46.dp),
                        )
                    }
                }
                IconButton(onClick = onNext, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                IconButton(onClick = onCycleRepeat) {
                    Icon(
                        imageVector = if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (state.repeatMode != RepeatModeState.OFF) Color.White else Color.White.copy(alpha = 0.48f),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}
