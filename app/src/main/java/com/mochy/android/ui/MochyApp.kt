package com.mochy.android.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.MediaScanner
import com.mochy.android.data.MochyDatabase
import com.mochy.android.data.SavedPlaylist
import com.mochy.android.data.Track
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.ui.components.AudioQualityBadge
import com.mochy.android.ui.components.AudioQualityDialog
import com.mochy.android.ui.components.CreatePlaylistDialog
import com.mochy.android.ui.components.TrackContextSheet
import com.mochy.android.ui.components.WordSweepLyricsPanel
import com.mochy.android.ui.glass.AppleScrubber
import com.mochy.android.ui.glass.GlassPillBar
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.glass.MeshBackdrop
import com.mochy.android.ui.glass.NavTabItem
import com.mochy.android.ui.screens.ActionPill
import com.mochy.android.ui.screens.SettingsScreen
import com.mochy.android.ui.theme.InterFontFamily
import com.mochy.android.ui.theme.MochyTypography
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val HeroEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

private val MOOD_CHIPS = listOf(
    "Podcasts", "Relax", "Romance", "Feel good", "Party",
    "Energize", "Commute", "Sad", "Workout", "Focus", "Sleep",
)

@Composable
fun MochyApp(
    state: MochyUiState,
    viewModel: MochyViewModel,
    hasAudioPermission: Boolean,
    onRequestPermission: () -> Unit,
    onPickFile: () -> Unit,
) {
    var nowPlayingOpen by remember { mutableStateOf(false) }
    // Persisted sub-page when minimizing/reopening Now Playing ("artwork" | "lyrics" | "queue").
    var npPage by remember { mutableStateOf("artwork") }
    var activeTab by remember { mutableIntStateOf(0) } // 0=Home, 1=Search, 2=Library, 3=Queue, 4=Settings
    var showWebLogin by remember { mutableStateOf(false) }
    var qualityDialogOpen by remember { mutableStateOf(false) }
    var contextSheetTrack by remember { mutableStateOf<Track?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var libraryFilter by remember { mutableStateOf("All") }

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
            NavTabItem("Home", Icons.Rounded.Home),
            NavTabItem("Search", Icons.Rounded.Search),
            NavTabItem("Library", Icons.Rounded.LibraryMusic),
            NavTabItem("Queue", Icons.AutoMirrored.Rounded.QueueMusic),
            NavTabItem("Settings", Icons.Rounded.Settings),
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
        // One continuous shared OKLab Voronoi mosaic backdrop behind EVERY screen (instant crossfade!).
        Box(modifier = Modifier.fillMaxSize()) {
            MeshBackdrop(
                palette = state.palette,
                isPlaying = state.isPlaying,
                scrim = state.settings.backdropScrim,
                sharpness = when (state.settings.glassQuality) {
                    "High" -> 3.6f
                    "Reduced" -> 1.8f
                    else -> 3.0f
                },
                ambientMotion = state.settings.ambientMotion,
            )

            // Main content shell (fades cleanly to 0 when Now Playing opens — zero ghost bleed!)
            val homeAlpha by animateFloatAsState(
                targetValue = if (nowPlayingOpen && state.currentTrack != null) 0f else 1f,
                animationSpec = tween(durationMillis = 220),
                label = "homeAlpha",
            )
            if (homeAlpha > 0.01f) Column(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = homeAlpha }
                    .statusBarsPadding(),
            ) {
                if (state.openPlaylist == null && state.openLocalPlaylist == null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (activeTab) {
                                0 -> "Home"
                                1 -> "Search"
                                2 -> "Library"
                                3 -> "Queue"
                                else -> "Settings"
                            },
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.6).sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (activeTab == 0) {
                            ActionPill("Open File", onClick = onPickFile)
                        }
                        if (activeTab == 2) {
                            IconButton(onClick = { showCreatePlaylist = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = "New Playlist", tint = Color.White)
                            }
                        }
                    }
                }

                val bottomContentPad = if (state.currentTrack != null) 182.dp else 104.dp
                Box(modifier = Modifier.weight(1f)) {
                    when {
                        state.openPlaylist != null -> {
                            PlaylistDetailView(
                                title = state.openPlaylist.title,
                                subtitle = "${state.openPlaylistTracks.size} tracks",
                                tracks = state.openPlaylistTracks,
                                loading = state.openPlaylistLoading,
                                currentTrackId = state.currentTrack?.id,
                                bottomPad = bottomContentPad,
                                onBack = viewModel::closeOnlinePlaylist,
                                onPlay = { idx ->
                                    viewModel.playTracks(state.openPlaylistTracks, idx)
                                    nowPlayingOpen = true
                                },
                                onMore = { contextSheetTrack = it },
                            )
                        }
                        state.openLocalPlaylist != null -> {
                            PlaylistDetailView(
                                title = state.openLocalPlaylist.name,
                                subtitle = "${state.openLocalPlaylistTracks.size} tracks",
                                tracks = state.openLocalPlaylistTracks,
                                loading = false,
                                currentTrackId = state.currentTrack?.id,
                                bottomPad = bottomContentPad,
                                onBack = viewModel::closeLocalPlaylist,
                                onPlay = { idx ->
                                    viewModel.playTracks(state.openLocalPlaylistTracks, idx)
                                    nowPlayingOpen = true
                                },
                                onMore = { contextSheetTrack = it },
                            )
                        }
                        activeTab == 0 -> {
                            HomeScreen(
                                state = state,
                                bottomPad = bottomContentPad,
                                onRefresh = {
                                    if (hasAudioPermission) viewModel.scanLibrary()
                                    viewModel.refreshYouTube()
                                },
                                onSignIn = { showWebLogin = true },
                                onMoodToggle = viewModel::setMoodFilter,
                                onOpenPlaylist = viewModel::openOnlinePlaylist,
                                onPlayTrack = { list, idx ->
                                    viewModel.playTracks(list, idx)
                                    nowPlayingOpen = true
                                },
                                onMore = { contextSheetTrack = it },
                            )
                        }
                        activeTab == 1 -> {
                            SearchScreen(
                                state = state,
                                filteredLocal = filteredLocal,
                                bottomPad = bottomContentPad,
                                onQueryChange = {
                                    viewModel.setSearchQuery(it)
                                    viewModel.searchYouTube(it)
                                },
                                onClearRecents = viewModel::clearRecentSearches,
                                onRemoveRecent = viewModel::removeRecentSearch,
                                onTapRecent = { q ->
                                    viewModel.setSearchQuery(q)
                                    viewModel.searchYouTube(q)
                                },
                                onPlayTrack = { list, idx ->
                                    viewModel.playTracks(list, idx)
                                    nowPlayingOpen = true
                                },
                                onMore = { contextSheetTrack = it },
                            )
                        }
                        activeTab == 2 -> {
                            LibraryScreen(
                                state = state,
                                hasAudioPermission = hasAudioPermission,
                                selectedFilter = libraryFilter,
                                bottomPad = bottomContentPad,
                                onSelectFilter = { libraryFilter = it },
                                onRequestPermission = onRequestPermission,
                                onPickFile = onPickFile,
                                onCreatePlaylist = { showCreatePlaylist = true },
                                onOpenLocalPlaylist = viewModel::openLocalPlaylist,
                                onOpenOnlinePlaylist = viewModel::openOnlinePlaylist,
                                onPlayTracks = { list, idx ->
                                    viewModel.playTracks(list, idx)
                                    nowPlayingOpen = true
                                },
                                onMore = { contextSheetTrack = it },
                            )
                        }
                        activeTab == 3 -> {
                            QueueScreen(
                                state = state,
                                bottomPad = bottomContentPad,
                                onPlayAt = { idx ->
                                    viewModel.playTracks(state.queue, idx)
                                    nowPlayingOpen = true
                                },
                                onPlayHistory = { list, idx ->
                                    viewModel.playTracks(list, idx)
                                    nowPlayingOpen = true
                                },
                                onRemove = viewModel::removeFromQueue,
                                onClearQueue = viewModel::clearQueue,
                                onClearHistory = viewModel::clearHistory,
                                onToggleShuffle = viewModel::toggleShuffle,
                                onCycleRepeat = viewModel::cycleRepeatMode,
                            )
                        }
                        else -> {
                            SettingsScreen(
                                state = state,
                                bottomPad = bottomContentPad,
                                onUpdateSettings = viewModel::updateSettings,
                                onSignIn = { showWebLogin = true },
                                onSignOut = viewModel::signOutYouTube,
                                onSelectAccountProfile = viewModel::selectAccountProfile,
                                onClearArtworkCache = viewModel::clearOnlineArtworkCache,
                                onClearLyricsCache = viewModel::clearAllLyricsCache,
                                onRescan = { if (hasAudioPermission) viewModel.scanLibrary() },
                                onPickFile = onPickFile,
                            )
                        }
                    }
                }
            }

            // Dismissible transient error toast (NEVER stuck raw red text across every screen!)
            AnimatedVisibility(
                visible = state.statusError.isNotEmpty(),
                enter = fadeIn(tween(180)) + slideInVertically(tween(240)) { -it },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(220)) { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xEB2A1115))
                        .border(1.dp, Color(0x66FF7777), RoundedCornerShape(16.dp))
                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.statusError,
                        color = Color(0xFFFFD6D6),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = viewModel::dismissError, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Floating Liquid Glass bottom dock: Mini-Player Pill + 5-tab Capsule (< 1000 px desktop layout)
            if (homeAlpha > 0.01f) Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .graphicsLayer { alpha = homeAlpha }
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.currentTrack != null) {
                    MiniPlayerBar(
                        state = state,
                        onOpen = { nowPlayingOpen = true },
                        onPlayPause = viewModel::playPause,
                        onNext = viewModel::next,
                        onPrevious = viewModel::previous,
                        onToggleShuffle = viewModel::toggleShuffle,
                        onCycleRepeat = viewModel::cycleRepeatMode,
                        onQualityClick = { qualityDialogOpen = true },
                    )
                }
                GlassPillBar(
                    items = navItems,
                    selectedIndex = activeTab,
                    onSelect = {
                        activeTab = it
                        viewModel.closeOnlinePlaylist()
                        viewModel.closeLocalPlaylist()
                    },
                )
            }

            // Full-screen Now Playing overlay (exact half-window featheredCoverWrap + morphedCompact!)
            AnimatedVisibility(
                visible = nowPlayingOpen && state.currentTrack != null,
                enter = fadeIn(tween(260)) + slideInVertically(tween(340, easing = HeroEase)) { it / 2 },
                exit = fadeOut(tween(220)) + slideOutVertically(tween(280, easing = HeroEase)) { it / 2 },
            ) {
                state.currentTrack?.let { current ->
                    val isLiked = state.likedKeys.contains(MochyDatabase.trackKey(current))
                    NowPlayingScreen(
                        track = current,
                        state = state,
                        activePage = npPage,
                        isLiked = isLiked,
                        onPageChange = { npPage = it },
                        onClose = { nowPlayingOpen = false },
                        onPlayPause = viewModel::playPause,
                        onSeek = viewModel::seekTo,
                        onNext = viewModel::next,
                        onPrevious = viewModel::previous,
                        onToggleShuffle = viewModel::toggleShuffle,
                        onCycleRepeat = viewModel::cycleRepeatMode,
                        onToggleLike = { viewModel.toggleLike(current) },
                        onOpenMenu = { contextSheetTrack = current },
                        onOpenQualityDialog = { qualityDialogOpen = true },
                        onAdjustLyricOffset = viewModel::adjustLyricOffset,
                        onResetLyricOffset = viewModel::resetLyricOffset,
                        onRefetchLyrics = viewModel::refetchLyrics,
                        onPlayQueueIndex = { idx -> viewModel.playTracks(state.queue, idx) },
                        onRemoveQueueIndex = viewModel::removeFromQueue,
                    )
                }
            }

            // Two-tone Apple Music–style Audio Quality modal
            AudioQualityDialog(
                visible = qualityDialogOpen,
                track = state.currentTrack,
                onOpenSettings = {
                    nowPlayingOpen = false
                    activeTab = 4
                },
                onDismiss = { qualityDialogOpen = false },
            )

            // Track context sheet (•••)
            contextSheetTrack?.let { target ->
                TrackContextSheet(
                    track = target,
                    isLiked = state.likedKeys.contains(MochyDatabase.trackKey(target)),
                    playlists = state.savedPlaylists,
                    onDismiss = { contextSheetTrack = null },
                    onToggleLike = { viewModel.toggleLike(target) },
                    onPlayNext = { viewModel.addNextInQueue(target) },
                    onAddToQueue = { viewModel.addToEndOfQueue(target) },
                    onAddToPlaylist = { pid -> viewModel.addTrackToLocalPlaylist(pid, target) },
                    onCreatePlaylist = { showCreatePlaylist = true },
                    onRefetchLyrics = viewModel::refetchLyrics,
                    onQualityInfo = { qualityDialogOpen = true },
                )
            }

            if (showCreatePlaylist) {
                CreatePlaylistDialog(
                    onDismiss = { showCreatePlaylist = false },
                    onCreate = viewModel::createLocalPlaylist,
                )
            }

            if (showWebLogin) {
                YouTubeLoginOverlay(
                    onCookiesReady = { cookies ->
                        if (viewModel.onWebViewCookiesCaptured(cookies)) showWebLogin = false
                    },
                    onClose = { showWebLogin = false },
                )
            }
        }
    }
}

@Composable
private fun HomeScreen(
    state: MochyUiState,
    bottomPad: Dp,
    onRefresh: () -> Unit,
    onSignIn: () -> Unit,
    onMoodToggle: (String) -> Unit,
    onOpenPlaylist: (OnlinePlaylist) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onMore: (Track) -> Unit,
) {
    val dedupedPlaylists = remember(state.ytSignedIn, state.ytPlaylists) {
        if (!state.ytSignedIn) return@remember emptyList()
        var liked = OnlinePlaylist("LM", "Liked Music", "Auto playlist", "")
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
        // Recently Added (local lossless files)
        if (state.tracks.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Recently Added",
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        itemsIndexed(state.tracks.take(12), key = { i, t -> "ra_${t.id}_$i" }) { idx, track ->
                            LocalTrackCard(track) { onPlayTrack(state.tracks, idx) }
                        }
                    }
                }
            }
        }

        // Discover header matching desktop HomeView.qml
        if (state.settings.onlineDiscoveryEnabled) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Discover", color = Color.White, fontFamily = InterFontFamily, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (state.ytSignedIn) "YouTube Music • ${state.ytAccountName.ifEmpty { "Signed in" }}" else "YouTube Music • Anonymous",
                            color = Color.White.copy(alpha = 0.68f),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                        )
                    }
                    if (!state.ytSignedIn) {
                        ActionPill("Sign in", primary = true, onClick = onSignIn)
                    } else {
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color.White)
                        }
                    }
                }
            }

            // Mood filter chips (exact desktop HomeView strip — NO separate Radio tab)
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(MOOD_CHIPS) { mood ->
                        val active = state.selectedMoodFilter == mood
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.11f))
                                .clickable { onMoodToggle(mood) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                mood,
                                color = if (active) Color(0xFF0C0D12) else Color.White,
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // Your Playlists (signed-in)
            if (state.ytSignedIn && dedupedPlaylists.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Your Playlists",
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 18.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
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
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
            }

            // Skip Radio-titled shelves per user instruction ("put aside radio for now")
            val visibleShelves = state.ytHomeShelves.filterNot {
                it.title.contains("radio", ignoreCase = true)
            }
            items(visibleShelves) { shelf ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        shelf.title,
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                    if (shelf.playlists.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(shelf.playlists, key = { "${shelf.title}_${it.playlistId}" }) { pl ->
                                OnlinePlaylistCard(pl) { onOpenPlaylist(pl) }
                            }
                        }
                    } else {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(shelf.tracks, key = { i, t -> "${shelf.title}_${t.ytVideoId}_$i" }) { idx, track ->
                                OnlineTrackCard(track) { onPlayTrack(shelf.tracks, idx) }
                            }
                        }
                    }
                }
            }
        }

        if (state.history.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Recently Played",
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                    state.history.take(8).forEachIndexed { idx, track ->
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            TrackRow(track, isCurrent = state.currentTrack?.id == track.id, onMore = { onMore(track) }) {
                                onPlayTrack(state.history, idx)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchScreen(
    state: MochyUiState,
    filteredLocal: List<Track>,
    bottomPad: Dp,
    onQueryChange: (String) -> Unit,
    onClearRecents: () -> Unit,
    onRemoveRecent: (String) -> Unit,
    onTapRecent: (String) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onMore: (Track) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onQueryChange,
            placeholder = {
                Text("Search for tracks, albums, artists...", color = Color.White.copy(alpha = 0.58f), fontFamily = InterFontFamily)
            },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.78f)) },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = Color.White.copy(alpha = 0.78f))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.White.copy(alpha = 0.36f),
                unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                focusedContainerColor = Color(0xCC141620),
                unfocusedContainerColor = Color(0xAA141620),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(10.dp))

        if (state.searchQuery.trim().isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.recentSearches.isNotEmpty()) {
                    item {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Recent Searches", color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(
                                "Clear",
                                color = Color.White.copy(alpha = 0.65f),
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable(onClick = onClearRecents).padding(6.dp),
                            )
                        }
                    }
                    items(state.recentSearches, key = { it.query }) { entry ->
                        val bmp by produceState<Bitmap?>(initialValue = null, entry.artUrl) {
                            value = if (entry.artUrl.isNotEmpty()) ArtworkLoader.load(entry.artUrl) else null
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x88141620))
                                .clickable { onTapRecent(entry.query) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (bmp != null) {
                                Image(bmp!!.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)))
                            } else {
                                Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(entry.query, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { onRemoveRecent(entry.query) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = Color.White.copy(alpha = 0.56f), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                } else {
                    item {
                        Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                            Text("Type a song, artist, or album to search.", color = Color.White.copy(alpha = 0.62f), fontFamily = InterFontFamily, fontSize = 14.sp)
                        }
                    }
                }
            }
        } else {
            if (state.ytSearchLoading) {
                Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.ytSearchResults.isNotEmpty()) {
                    item {
                        Text("YouTube Music", color = Color.White.copy(alpha = 0.75f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    itemsIndexed(state.ytSearchResults, key = { i, t -> "yt_${t.ytVideoId}_$i" }) { idx, track ->
                        TrackRow(track, isCurrent = state.currentTrack?.id == track.id, onMore = { onMore(track) }) {
                            onPlayTrack(state.ytSearchResults, idx)
                        }
                    }
                }
                if (filteredLocal.isNotEmpty()) {
                    item {
                        Text("Local Library", color = Color.White.copy(alpha = 0.75f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                    }
                    itemsIndexed(filteredLocal, key = { i, t -> "sl_${t.id}_$i" }) { idx, track ->
                        TrackRow(track, isCurrent = state.currentTrack?.id == track.id, onMore = { onMore(track) }) {
                            onPlayTrack(filteredLocal, idx)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    state: MochyUiState,
    hasAudioPermission: Boolean,
    selectedFilter: String,
    bottomPad: Dp,
    onSelectFilter: (String) -> Unit,
    onRequestPermission: () -> Unit,
    onPickFile: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onOpenLocalPlaylist: (SavedPlaylist) -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onMore: (Track) -> Unit,
) {
    val chips = listOf("All", "Songs", "Albums", "Artists", "Playlists", "Liked")
    val albumGroups = remember(state.tracks) { state.tracks.groupBy { it.album } }
    val artistGroups = remember(state.tracks) { state.tracks.groupBy { it.artist } }
    val totalPlaylists = state.savedPlaylists.size + state.ytPlaylists.size

    if (!hasAudioPermission && selectedFilter != "Liked" && selectedFilter != "Playlists") {
        PermissionCard(onRequestPermission = onRequestPermission, onPickFile = onPickFile)
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Desktop Library filter chips
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips) { chip ->
                    val active = chip == selectedFilter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Color.White else Color.White.copy(alpha = 0.12f))
                            .clickable { onSelectFilter(chip) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(chip, color = if (active) Color(0xFF0C0D12) else Color.White, fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Desktop 5 stat cards!
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val stats = listOf(
                    "Songs" to state.tracks.size,
                    "Albums" to albumGroups.size,
                    "Artists" to artistGroups.size,
                    "Playlists" to totalPlaylists,
                    "Liked" to state.likedTracks.size,
                )
                items(stats) { (label, count) ->
                    Column(
                        modifier = Modifier
                            .width(92.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xB8141622))
                            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                            .padding(10.dp),
                    ) {
                        Text("$count", color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                        Text(label, color = Color.White.copy(alpha = 0.65f), fontFamily = InterFontFamily, fontSize = 11.sp)
                    }
                }
            }
        }

        when (selectedFilter) {
            "Liked" -> {
                if (state.likedTracks.isEmpty()) {
                    item { EmptyNote("No liked songs yet. Tap ♡ in Now Playing to save favorites.") }
                } else {
                    itemsIndexed(state.likedTracks, key = { i, t -> "lk_${t.id}_$i" }) { idx, track ->
                        TrackRow(track, isCurrent = state.currentTrack?.id == track.id, onMore = { onMore(track) }) {
                            onPlayTracks(state.likedTracks, idx)
                        }
                    }
                }
            }
            "Playlists" -> {
                item {
                    ActionPill("+ New Playlist", primary = true, onClick = onCreatePlaylist)
                }
                items(state.savedPlaylists, key = { "lpl_${it.id}" }) { pl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xAA141620))
                            .clickable { onOpenLocalPlaylist(pl) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(pl.name, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("${pl.trackCount} tracks • Local", color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 11.sp)
                        }
                    }
                }
                items(state.ytPlaylists, key = { "ypl_${it.playlistId}" }) { pl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xAA141620))
                            .clickable { onOpenOnlinePlaylist(pl) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(pl.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("${pl.subtitle.ifEmpty { "YouTube Music" }} • Online", color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 11.sp)
                        }
                    }
                }
            }
            "Albums" -> {
                items(albumGroups.entries.toList(), key = { it.key }) { (album, list) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xAA141620))
                            .clickable { onPlayTracks(list, 0) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(album, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("${list.firstOrNull()?.artist.orEmpty()} • ${list.size} tracks", color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 11.sp)
                        }
                    }
                }
            }
            "Artists" -> {
                items(artistGroups.entries.toList(), key = { it.key }) { (artist, list) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xAA141620))
                            .clickable { onPlayTracks(list, 0) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(artist, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${list.size} tracks", color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 11.sp)
                    }
                }
            }
            else -> {
                if (state.tracks.isEmpty()) {
                    item { EmptyNote("No local music found. Voice notes & short WAVs are filtered by default (toggle in Settings).") }
                } else {
                    itemsIndexed(state.tracks, key = { i, t -> "lib_${t.id}_$i" }) { idx, track ->
                        TrackRow(track, isCurrent = state.currentTrack?.id == track.id, onMore = { onMore(track) }) {
                            onPlayTracks(state.tracks, idx)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueScreen(
    state: MochyUiState,
    bottomPad: Dp,
    onPlayAt: (Int) -> Unit,
    onPlayHistory: (List<Track>, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onClearHistory: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionPill(if (state.shuffleEnabled) "Shuffle: On" else "Shuffle", primary = state.shuffleEnabled, onClick = onToggleShuffle)
                ActionPill(
                    when (state.repeatMode) {
                        RepeatModeState.OFF -> "Repeat"
                        RepeatModeState.ALL -> "Repeat All"
                        RepeatModeState.ONE -> "Repeat 1"
                    },
                    primary = state.repeatMode != RepeatModeState.OFF,
                    onClick = onCycleRepeat,
                )
                Spacer(Modifier.weight(1f))
                if (state.queue.isNotEmpty()) ActionPill("Clear", onClick = onClearQueue)
            }
        }
        if (state.queue.isEmpty()) {
            item { EmptyNote("Queue is empty. Tap any song to start playing.") }
        } else {
            item { Text("Up Next", color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            itemsIndexed(state.queue, key = { idx, t -> "q_${t.id}_$idx" }) { idx, track ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TrackRow(track, isCurrent = idx == state.queueIndex || state.currentTrack?.id == track.id, onMore = {}) {
                            onPlayAt(idx)
                        }
                    }
                    IconButton(onClick = { onRemove(idx) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = Color.White.copy(alpha = 0.54f), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        if (state.history.isNotEmpty()) {
            item {
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("History", color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("Clear", color = Color.White.copy(alpha = 0.60f), fontFamily = InterFontFamily, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onClearHistory).padding(6.dp))
                }
            }
            itemsIndexed(state.history.take(15), key = { idx, t -> "h_${t.id}_$idx" }) { idx, track ->
                TrackRow(track, isCurrent = false, onMore = {}) { onPlayHistory(state.history, idx) }
            }
        }
    }
}

@Composable
private fun EmptyNote(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 18.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 14.sp)
    }
}

@Composable
private fun LocalTrackCard(track: Track, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(initialValue = MediaScanner.getCachedArtwork(track), track.uriString) {
        if (value == null) value = MediaScanner.loadArtwork(ctx, track, maxDimPx = 320)
    }
    Column(
        modifier = Modifier.width(136.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 136.dp, corner = 14.dp)
        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(track.artist, color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OnlinePlaylistCard(playlist: OnlinePlaylist, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(playlist.artUrl), playlist.artUrl) {
        if (value == null) value = ArtworkLoader.load(playlist.artUrl)
    }
    Column(
        modifier = Modifier.width(142.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(142.dp)
                .shadow(10.dp, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1F2230))
                .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = playlist.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(38.dp))
            }
        }
        Text(playlist.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(playlist.subtitle, color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OnlineTrackCard(track: Track, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(track.artUrl), track.artUrl) {
        if (value == null) value = ArtworkLoader.load(track.artUrl)
    }
    Column(
        modifier = Modifier.width(142.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 142.dp, corner = 14.dp)
        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(track.artist, color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlaylistDetailView(
    title: String,
    subtitle: String,
    tracks: List<Track>,
    loading: Boolean,
    currentTrackId: Long?,
    bottomPad: Dp,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
    onMore: (Track) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Color.White.copy(alpha = 0.70f), fontFamily = InterFontFamily, fontSize = 12.sp)
            }
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) }
        } else if (tracks.isEmpty()) {
            EmptyNote("No tracks found in this playlist.")
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(tracks, key = { idx, t -> "pl_${t.id}_$idx" }) { idx, track ->
                    TrackRow(track, isCurrent = currentTrackId == track.id, onMore = { onMore(track) }) { onPlay(idx) }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(track: Track, isCurrent: Boolean, onMore: () -> Unit, onClick: () -> Unit) {
    val bg = if (isCurrent) Color.White.copy(alpha = 0.17f) else Color(0x9E12141E)
    val ctx = LocalContext.current
    val art by produceState<Bitmap?>(
        initialValue = if (track.isOnline) ArtworkLoader.getMemoryCached(track.artUrl) else MediaScanner.getCachedArtwork(track),
        track.uriString,
        track.artUrl,
    ) {
        if (value == null) {
            value = if (track.isOnline && track.artUrl.isNotEmpty()) ArtworkLoader.load(track.artUrl)
            else if (!track.isOnline) MediaScanner.loadArtwork(ctx, track, maxDimPx = 192)
            else null
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, if (isCurrent) Color.White.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkBox(bitmap = art, size = 46.dp, corner = 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${track.artist} • ${if (track.isOnline) "YT Music" else FormatBadge.codecLabel(track.mimeType, track.filePath)}",
                color = Color.White.copy(alpha = 0.68f),
                fontFamily = InterFontFamily,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (track.durationMs > 0L) {
            Text(FormatBadge.formatDuration(track.durationMs), color = Color.White.copy(alpha = 0.56f), fontFamily = InterFontFamily, fontSize = 11.sp)
        }
        IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Rounded.MoreHoriz, contentDescription = "Options", tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MiniPlayerBar(
    state: MochyUiState,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onQualityClick: () -> Unit,
) {
    val track = state.currentTrack ?: return
    val progress = if (state.durationMs > 0L) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clickable(onClick = onOpen),
        cornerRadius = 32.dp,
        tintAlpha = 0.99f,
        tintColor = Color(0xFF0E1017),
        borderAlpha = 0.26f,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Ultra-slim 2 px bottom playback progress bar matching desktop Main.qml:343
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 2.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Color.White.copy(alpha = 0.14f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(Color.White.copy(alpha = 0.80f)),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtworkBox(bitmap = state.artwork, size = 44.dp, corner = 12.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(track.artist, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        AudioQualityBadge(track = track, compact = true, onClick = onQualityClick)
                    }
                }
                IconButton(onClick = onPrevious, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(22.dp))
                }
                IconButton(onClick = onPlayPause, modifier = Modifier.size(38.dp)) {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(26.dp))
                }
                IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/**
 * Exact Desktop Half-Window (`width < 1000 px`) Now Playing view:
 * - Zero top grabber bar! Swipe-down anywhere dismisses smoothly back to mini-player.
 * - Full-bleed top-feathered cover art melting seamlessly into the shared OKLab Voronoi mosaic backdrop.
 * - Smooth `morphProgress` transition into compact top header when viewing Lyrics or Queue.
 * - Borderless `♡` and `•••` at rest.
 * - Auto-hiding transport controls in Lyrics view (tap anywhere to reveal/hide).
 * - Locked 100% gain (no volume slider).
 */
@Composable
private fun NowPlayingScreen(
    track: Track,
    state: MochyUiState,
    activePage: String,
    isLiked: Boolean,
    onPageChange: (String) -> Unit,
    onClose: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenQualityDialog: () -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    onRefetchLyrics: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveQueueIndex: (Int) -> Unit,
) {
    val morphedCompact = activePage == "lyrics" || activePage == "queue"
    val morphProgress by animateFloatAsState(
        targetValue = if (morphedCompact) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = HeroEase),
        label = "npMorph",
    )
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.95f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.78f),
        label = "artScale",
    )

    // Auto-hide transport controls while reading Lyrics (Apple Music Android ergonomics).
    var controlsVisible by remember(activePage, state.settings.autoHideLyricsControls) { mutableStateOf(true) }
    LaunchedEffect(activePage, state.isPlaying, controlsVisible, state.settings.autoHideLyricsControls) {
        if (activePage == "lyrics" && state.isPlaying && controlsVisible && state.settings.autoHideLyricsControls) {
            delay(3_200L)
            controlsVisible = false
        }
    }

    // Swipe-down to minimize gesture.
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val animatedDragY by animateFloatAsState(dragOffsetY, spring(stiffness = Spring.StiffnessMedium), label = "dragY")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, animatedDragY.roundToInt().coerceAtLeast(0)) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragOffsetY > 180f) onClose()
                        dragOffsetY = 0f
                    },
                    onDragCancel = { dragOffsetY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        if (dragAmount > 0f || dragOffsetY > 0f) {
                            dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                        }
                    },
                )
            },
    ) {
        // Full-bleed top-feathered cover art (NowPlayingView.qml:566-635) melting smoothly into mosaic backdrop!
        if (morphProgress < 0.995f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.56f)
                    .alpha(1f - morphProgress)
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.White,
                                0.48f to Color.White,
                                0.80f to Color.White.copy(alpha = 0.48f),
                                1.0f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (state.artwork != null) {
                    Image(
                        bitmap = state.artwork.asImageBitmap(),
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().scale(artScale),
                    )
                } else {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.25f), modifier = Modifier.size(92.dp))
                }
            }
        }

        // Foreground content over the shared live MeshBackdrop
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Compact morphed header (visible on Lyrics / Queue — zero top grabber bar!)
            AnimatedVisibility(
                visible = morphedCompact,
                enter = fadeIn(tween(240)) + expandVertically(tween(300, easing = HeroEase)),
                exit = fadeOut(tween(180)) + shrinkVertically(tween(240, easing = HeroEase)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.clickable { onPageChange("artwork") }) {
                        ArtworkBox(bitmap = state.artwork, size = 48.dp, corner = 10.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f).clickable { onPageChange("artwork") }) {
                        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            track.artist,
                            color = Color.White.copy(alpha = 0.72f),
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onToggleLike) {
                        Icon(if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "Like", tint = Color.White)
                    }
                    IconButton(onClick = onOpenMenu) {
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = "Options", tint = Color.White)
                    }
                }
            }

            // Middle dynamic slot: Artwork spacer OR full-height Lyrics OR Queue
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when (activePage) {
                    "lyrics" -> {
                        WordSweepLyricsPanel(
                            lyrics = state.lyrics,
                            loading = state.lyricsLoading,
                            message = state.lyricsMessage,
                            positionMs = state.positionMs,
                            offsetMs = state.lyricOffsetMs,
                            isPlaying = state.isPlaying,
                            highQuality = state.settings.glassQuality != "Reduced",
                            onTapSurface = { controlsVisible = !controlsVisible },
                            onSeek = onSeek,
                            onAdjustOffset = onAdjustLyricOffset,
                            onResetOffset = onResetLyricOffset,
                            onRefetch = onRefetchLyrics,
                            modifier = Modifier.padding(horizontal = 22.dp),
                        )
                    }
                    "queue" -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item {
                                Text("Playing Next", color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            itemsIndexed(state.queue, key = { i, t -> "npq_${t.id}_$i" }) { idx, item ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f)) {
                                        TrackRow(item, isCurrent = idx == state.queueIndex || item.id == track.id, onMore = onOpenMenu) {
                                            onPlayQueueIndex(idx)
                                        }
                                    }
                                    IconButton(onClick = { onRemoveQueueIndex(idx) }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = Color.White.copy(alpha = 0.50f), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        Spacer(Modifier.fillMaxSize())
                    }
                }
            }

            // Bottom transport chrome (auto-hides smoothly in Lyrics view when playing!)
            AnimatedVisibility(
                visible = activePage != "lyrics" || controlsVisible || !state.settings.autoHideLyricsControls,
                enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = HeroEase)),
                exit = fadeOut(tween(200)) + shrinkVertically(tween(240, easing = HeroEase)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (activePage == "artwork") {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = listOf(track.artist, track.album.takeIf { it.isNotEmpty() && it != "Unknown Album" }.orEmpty())
                                    .filter { it.isNotEmpty() }
                                    .joinToString(" • ")
                                Text(sub, color = Color.White.copy(alpha = 0.76f), fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            // Borderless ♡ and ••• at rest (matches desktop NowPlayingView!)
                            IconButton(onClick = onToggleLike) {
                                Icon(if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "Like", tint = Color.White, modifier = Modifier.size(24.dp))
                            }
                            IconButton(onClick = onOpenMenu) {
                                Icon(Icons.Rounded.MoreHoriz, contentDescription = "Options", tint = Color.White, modifier = Modifier.size(24.dp))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    // Slim Apple Music tracking bar + timestamps + centered clickable Lossless badge
                    AppleScrubber(positionMs = state.positionMs, durationMs = state.durationMs, onSeek = onSeek)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(FormatBadge.formatDuration(state.positionMs), color = Color.White.copy(alpha = 0.70f), fontFamily = InterFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            if (state.isResolvingStream) {
                                Text("Resolving…", color = Color.White.copy(alpha = 0.74f), fontFamily = InterFontFamily, fontSize = 11.sp)
                            } else {
                                AudioQualityBadge(track = track, onClick = onOpenQualityDialog)
                            }
                        }
                        Text(FormatBadge.formatRemaining(state.positionMs, state.durationMs), color = Color.White.copy(alpha = 0.70f), fontFamily = InterFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }

                    Spacer(Modifier.height(14.dp))

                    // Borderless transport controls (locked 100% gain, NO volume bar!)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onToggleShuffle) {
                            Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = if (state.shuffleEnabled) Color.White else Color.White.copy(alpha = 0.45f), modifier = Modifier.size(22.dp))
                        }
                        IconButton(onClick = onPrevious, modifier = Modifier.size(52.dp)) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(38.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable(onClick = onPlayPause),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.isResolvingStream) {
                                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                            } else {
                                Icon(
                                    if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(40.dp),
                                )
                            }
                        }
                        IconButton(onClick = onNext, modifier = Modifier.size(52.dp)) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(38.dp))
                        }
                        IconButton(onClick = onCycleRepeat) {
                            Icon(
                                if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                contentDescription = "Repeat",
                                tint = if (state.repeatMode != RepeatModeState.OFF) Color.White else Color.White.copy(alpha = 0.45f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Bottom sub-page switchers: Lyrics & Queue (remembers active state on reopen!)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { onPageChange(if (activePage == "lyrics") "artwork" else "lyrics") }) {
                            Icon(
                                Icons.Rounded.Lyrics,
                                contentDescription = "Lyrics",
                                tint = if (activePage == "lyrics") Color.White else Color.White.copy(alpha = 0.56f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        IconButton(onClick = { onPageChange(if (activePage == "queue") "artwork" else "queue") }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.QueueMusic,
                                contentDescription = "Queue",
                                tint = if (activePage == "queue") Color.White else Color.White.copy(alpha = 0.56f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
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
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Sign in to YouTube Music", color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(start = 8.dp))
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White) }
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
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        cornerRadius = 22.dp,
        tintAlpha = 0.85f,
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Allow Audio Access", color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Grant access to your music files so Mochy can scan FLAC, ALAC, MP3, M4A, Opus, and WAV tracks.", color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onRequestPermission, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0C0D12)), shape = RoundedCornerShape(50)) {
                    Text("Grant Access", fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold)
                }
                Button(onClick = onPickFile, colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.16f), contentColor = Color.White), shape = RoundedCornerShape(50)) {
                    Text("Open File", fontFamily = InterFontFamily)
                }
            }
        }
    }
}

@Composable
private fun ArtworkBox(bitmap: Bitmap?, size: Dp, corner: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Color.White.copy(alpha = 0.10f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap = bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(size * 0.42f))
        }
    }
}
