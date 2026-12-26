package com.mochy.android.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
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
import com.mochy.android.lyrics.LrcParser
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.playback.RepeatModeState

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
    onRefetchLyrics: () -> Unit,
) {
    val topColor by animateColorAsState(state.palette.top, tween(900), label = "top")
    val midColor by animateColorAsState(state.palette.mid, tween(900), label = "mid")
    val bottomColor by animateColorAsState(state.palette.bottom, tween(900), label = "bottom")
    var nowPlayingOpen by remember { mutableStateOf(false) }
    var activeTab by remember { mutableIntStateOf(0) } // 0=Discover, 1=Library, 2=Search, 3=Queue
    var showAccountDialog by remember { mutableStateOf(false) }
    var showWebLogin by remember { mutableStateOf(false) }

    val filteredLocal = remember(state.tracks, state.searchQuery) {
        val q = state.searchQuery.trim().lowercase()
        if (q.isEmpty()) state.tracks
        else state.tracks.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color.White, background = Color(0xFF0A0B10))) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(topColor, midColor, bottomColor))),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Mochy",
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onPickFile) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = "Open audio file", tint = Color.White)
                    }
                    IconButton(onClick = { showAccountDialog = true }) {
                        Icon(
                            Icons.Rounded.AccountCircle,
                            contentDescription = "YouTube Account",
                            tint = if (state.ytSignedIn) Color(0xFF76F7B4) else Color.White,
                        )
                    }
                    IconButton(
                        onClick = {
                            onRescan()
                            onRefreshYouTube()
                        },
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color.White)
                    }
                }

                // Segmented navigation pills
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item { PillChip("Discover", selected = activeTab == 0) { activeTab = 0; onClosePlaylist() } }
                    item { PillChip("Library (${state.tracks.size})", selected = activeTab == 1) { activeTab = 1; onClosePlaylist() } }
                    item { PillChip("Search", selected = activeTab == 2) { activeTab = 2; onClosePlaylist() } }
                    item { PillChip("Queue (${state.queue.size})", selected = activeTab == 3) { activeTab = 3; onClosePlaylist() } }
                }

                Spacer(Modifier.height(10.dp))

                if (state.statusError.isNotEmpty()) {
                    Text(
                        text = state.statusError,
                        color = Color(0xFFFF8E8E),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    val bottomPad = if (state.currentTrack != null) 96.dp else 24.dp
                    when {
                        state.openPlaylist != null -> {
                            PlaylistDetailView(
                                playlist = state.openPlaylist,
                                tracks = state.openPlaylistTracks,
                                loading = state.openPlaylistLoading,
                                currentTrackId = state.currentTrack?.id,
                                bottomPad = bottomPad,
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
                                bottomPad = bottomPad,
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
                                        color = Color(0xBBFFFFFF),
                                        fontSize = 15.sp,
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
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
                                    placeholder = { Text("Search YouTube Music & local", color = Color(0xAAFFFFFF)) },
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color(0xCCFFFFFF)) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = Color(0x55FFFFFF),
                                        unfocusedBorderColor = Color(0x28FFFFFF),
                                        focusedContainerColor = Color(0x20FFFFFF),
                                        unfocusedContainerColor = Color(0x16FFFFFF),
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp),
                                )
                                Spacer(Modifier.height(10.dp))
                                if (state.ytSearchLoading) {
                                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                                    }
                                }
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (state.ytSearchResults.isNotEmpty()) {
                                        item {
                                            Text(
                                                "YouTube Music",
                                                color = Color(0xCCFFFFFF),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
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
                                                color = Color(0xCCFFFFFF),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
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
                                    Text("Queue is empty. Tap any song to play.", color = Color(0xBBFFFFFF), fontSize = 15.sp)
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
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

                    // Persistent floating mini-player
                    if (state.currentTrack != null) {
                        MiniPlayerBar(
                            state = state,
                            onOpen = { nowPlayingOpen = true },
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            // Account dialog
            if (showAccountDialog) {
                AlertDialog(
                    onDismissRequest = { showAccountDialog = false },
                    containerColor = Color(0xFF171923),
                    titleContentColor = Color.White,
                    textContentColor = Color(0xDDFFFFFF),
                    title = { Text("YouTube Music Account") },
                    text = {
                        Text(
                            if (state.ytSignedIn) {
                                "Signed in${if (state.ytAccountName.isNotEmpty()) " as ${state.ytAccountName}" else ""}. Your playlists appear in Discover."
                            } else {
                                "Sign in with your YouTube Music account to see your playlists and personalized Discover feed. Cookies stay only on your device."
                            },
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showAccountDialog = false
                                if (state.ytSignedIn) onSignOutYouTube() else showWebLogin = true
                            },
                        ) {
                            Text(if (state.ytSignedIn) "Sign Out" else "Sign In", color = Color.White)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showAccountDialog = false }) {
                            Text("Close", color = Color(0xBBFFFFFF))
                        }
                    },
                )
            }

            // Full-screen Now Playing overlay
            AnimatedVisibility(
                visible = nowPlayingOpen && state.currentTrack != null,
                enter = fadeIn(tween(240)) + slideInVertically(tween(320)) { it / 3 },
                exit = fadeOut(tween(220)) + slideOutVertically(tween(280)) { it / 3 },
            ) {
                state.currentTrack?.let { current ->
                    NowPlayingScreen(
                        track = current,
                        state = state,
                        topColor = topColor,
                        midColor = midColor,
                        bottomColor = bottomColor,
                        onClose = { nowPlayingOpen = false },
                        onPlayPause = onPlayPause,
                        onSeek = onSeek,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        onToggleShuffle = onToggleShuffle,
                        onCycleRepeat = onCycleRepeat,
                        onRefetchLyrics = onRefetchLyrics,
                    )
                }
            }

            // In-app WebView YouTube Music Sign-In overlay
            if (showWebLogin) {
                YouTubeLoginOverlay(
                    onCookiesReady = { cookies ->
                        if (onWebViewCookies(cookies)) {
                            showWebLogin = false
                        }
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
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Discover", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (state.ytSignedIn) {
                            "YouTube Music • ${state.ytAccountName.ifEmpty { "Signed in" }}"
                        } else {
                            "YouTube Music • Anonymous"
                        },
                        color = Color(0xBBFFFFFF),
                        fontSize = 12.sp,
                    )
                }
                if (!state.ytSignedIn) {
                    PillChip("Sign in", selected = true, onClick = onSignIn)
                }
            }
        }

        if (state.ytSignedIn) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Your Playlists",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                if (shelf.playlists.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(shelf.playlists, key = { "${shelf.title}_${it.playlistId}" }) { pl ->
                            OnlinePlaylistCard(pl) { onOpenPlaylist(pl) }
                        }
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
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
            .width(142.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(142.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x22FFFFFF))
                .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = playlist.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(38.dp))
            }
        }
        Text(playlist.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(playlist.subtitle, color = Color(0xAAFFFFFF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OnlineTrackCard(track: Track, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = null, track.artUrl) {
        value = ArtworkLoader.load(track.artUrl)
    }
    Column(
        modifier = Modifier
            .width(142.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 142.dp, corner = 16.dp)
        Text(track.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(track.artist, color = Color(0xAAFFFFFF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(playlist.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${tracks.size} tracks", color = Color(0xBBFFFFFF), fontSize = 12.sp)
            }
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        } else if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("No tracks found in this playlist.", color = Color(0xBBFFFFFF), fontSize = 14.sp)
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
private fun PillChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) Color.White else Color(0x22FFFFFF)
    val fg = if (selected) Color(0xFF0C0D12) else Color.White
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text = label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PermissionCard(onRequestPermission: () -> Unit, onPickFile: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x22FFFFFF))
            .border(1.dp, Color(0x2AFFFFFF), RoundedCornerShape(20.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Allow Audio Access", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "Grant access to your music files so Mochy can scan FLAC, ALAC, MP3, M4A, Opus, and WAV tracks.",
            color = Color(0xCCFFFFFF),
            fontSize = 14.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0C0D12)),
                shape = RoundedCornerShape(50),
            ) {
                Text("Grant Access", fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = onPickFile,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0x33FFFFFF), contentColor = Color.White),
                shape = RoundedCornerShape(50),
            ) {
                Text("Open File")
            }
        }
    }
}

@Composable
private fun TrackRow(track: Track, isCurrent: Boolean, onClick: () -> Unit) {
    val bg = if (isCurrent) Color(0x2AFFFFFF) else Color(0x14FFFFFF)
    val onlineArt by produceState<Bitmap?>(initialValue = null, track.artUrl) {
        value = if (track.isOnline && track.artUrl.isNotEmpty()) ArtworkLoader.load(track.artUrl) else null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, if (isCurrent) Color(0x55FFFFFF) else Color(0x1AFFFFFF), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkBox(bitmap = onlineArt, size = 46.dp, corner = 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${track.artist} • ${if (track.isOnline) "YouTube Music" else FormatBadge.codecLabel(track.mimeType, track.filePath)}",
                color = Color(0xBBFFFFFF),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (track.durationMs > 0L) FormatBadge.formatDuration(track.durationMs) else "",
            color = Color(0xAAFFFFFF),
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
    modifier: Modifier = Modifier,
) {
    val track = state.currentTrack ?: return
    val progress = if (state.durationMs > 0L) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xCC161824))
            .border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(22.dp))
            .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtworkBox(bitmap = state.artwork, size = 44.dp, corner = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (state.isResolvingStream) "Loading stream…" else track.artist,
                    color = Color(0xBBFFFFFF),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
        Box(modifier = Modifier.fillMaxWidth().height(3.dp).background(Color(0x28FFFFFF))) {
            Box(modifier = Modifier.fillMaxWidth(progress).height(3.dp).background(Color.White))
        }
    }
}

@Composable
private fun ArtworkBox(bitmap: Bitmap?, size: Dp, corner: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Color(0x22FFFFFF)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = "Album artwork", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color(0xCCFFFFFF))
        }
    }
}

@Composable
private fun NowPlayingScreen(
    track: Track,
    state: MochyUiState,
    topColor: Color,
    midColor: Color,
    bottomColor: Color,
    onClose: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onRefetchLyrics: () -> Unit,
) {
    var showLyrics by remember { mutableStateOf(false) }
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.88f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.8f),
        label = "artScale",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(topColor, midColor, bottomColor)))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Text(
                text = if (showLyrics) "Lyrics" else "Now Playing",
                color = Color(0xCCFFFFFF),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            IconButton(onClick = { showLyrics = !showLyrics }) {
                Icon(
                    Icons.Rounded.Lyrics,
                    contentDescription = "Toggle lyrics",
                    tint = if (showLyrics) Color.White else Color(0x99FFFFFF),
                )
            }
        }

        if (showLyrics) {
            LyricsPanel(state = state, onSeek = onSeek, onRefetch = onRefetchLyrics, modifier = Modifier.weight(1f).fillMaxWidth())
        } else {
            Spacer(Modifier.weight(0.5f))
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .aspectRatio(1f)
                    .scale(artScale)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0x22FFFFFF))
                    .border(1.dp, Color(0x2AFFFFFF), RoundedCornerShape(22.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (state.artwork != null) {
                    Image(state.artwork.asImageBitmap(), contentDescription = "Album artwork", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color(0xCCFFFFFF), modifier = Modifier.size(72.dp))
                }
            }
            Spacer(Modifier.weight(0.6f))
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(track.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" • "),
                color = Color(0xCCFFFFFF),
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(14.dp))

        val duration = state.durationMs.coerceAtLeast(1L)
        Slider(
            value = (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { frac -> onSeek((frac * duration).toLong()) },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color(0x40FFFFFF),
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(FormatBadge.formatDuration(state.positionMs), color = Color(0xBBFFFFFF), fontSize = 12.sp)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x22FFFFFF))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    text = if (state.isResolvingStream) "Resolving…" else FormatBadge.formatAudioBadge(track),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(FormatBadge.formatRemaining(state.positionMs, state.durationMs), color = Color(0xBBFFFFFF), fontSize = 12.sp)
        }

        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onToggleShuffle) {
                Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = if (state.shuffleEnabled) Color.White else Color(0x77FFFFFF))
            }
            IconButton(onClick = onPrevious, modifier = Modifier.size(52.dp)) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(36.dp))
            }
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(onClick = onPlayPause),
                contentAlignment = Alignment.Center,
            ) {
                if (state.isResolvingStream) {
                    CircularProgressIndicator(color = Color(0xFF0C0D12), strokeWidth = 3.dp, modifier = Modifier.size(30.dp))
                } else {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        tint = Color(0xFF0C0D12),
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
            IconButton(onClick = onNext, modifier = Modifier.size(52.dp)) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = onCycleRepeat) {
                Icon(
                    imageVector = if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repeat",
                    tint = if (state.repeatMode != RepeatModeState.OFF) Color.White else Color(0x77FFFFFF),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun LyricsPanel(
    state: MochyUiState,
    onSeek: (Long) -> Unit,
    onRefetch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lyrics = state.lyrics
    val activeIdx = remember(lyrics, state.positionMs) { LrcParser.activeLineIndex(lyrics, state.positionMs) }
    val listState = rememberLazyListState()

    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) {
            listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            state.lyricsLoading -> CircularProgressIndicator(color = Color.White)
            lyrics == null || lyrics.lines.isEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(state.lyricsMessage.ifEmpty { "No lyrics loaded." }, color = Color(0xCCFFFFFF), fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                PillChip("Retry LRCLIB", selected = true, onClick = onRefetch)
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 48.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                itemsIndexed(lyrics.lines) { idx, line ->
                    val isActive = idx == activeIdx
                    val dist = if (activeIdx >= 0) kotlin.math.abs(idx - activeIdx) else 1
                    val alpha = when {
                        !lyrics.isSynced -> 0.9f
                        isActive -> 1.0f
                        dist == 1 -> 0.42f
                        dist == 2 -> 0.26f
                        else -> 0.16f
                    }
                    Text(
                        text = line.text.ifEmpty { "•••" },
                        color = Color.White.copy(alpha = alpha),
                        fontSize = if (isActive) 28.sp else 23.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 34.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = lyrics.isSynced) { onSeek(line.startMs) },
                    )
                }
            }
        }
    }
}
