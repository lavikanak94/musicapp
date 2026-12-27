package com.mochy.android.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mochy.android.R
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
import com.mochy.android.ui.components.QueueContentPanel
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
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

private val HeroEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
private val ControlsFadeOutEase = CubicBezierEasing(0.42f, 0.0f, 0.58f, 1.0f)
private val NowPlayingPagePadX = 24.dp

private val MOOD_CHIPS = listOf(
    "Podcasts", "Relax", "Romance", "Feel good", "Party",
    "Energize", "Commute", "Sad", "Workout", "Focus", "Sleep",
)

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun MochyApp(
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    viewModel: MochyViewModel,
    hasAudioPermission: Boolean,
    onRequestPermission: () -> Unit,
    onPickFile: () -> Unit,
) {
    var nowPlayingOpen by remember { mutableStateOf(false) }
    var npPage by remember { mutableStateOf("artwork") } // "artwork" | "lyrics" | "queue"
    var activeTab by remember { mutableIntStateOf(0) } // 0=Home, 1=Search, 2=Library, 3=Queue, 4=Settings
    var showWebLogin by remember { mutableStateOf(false) }
    var qualityDialogOpen by remember { mutableStateOf(false) }
    var contextSheetTrack by remember { mutableStateOf<Track?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var libraryFilter by remember { mutableStateOf("All") }

    // Shared-element hero transition rects (MiniPlayer thumb <-> NowPlaying cover!)
    var miniArtRect by remember { mutableStateOf<Rect?>(null) }
    var npArtRect by remember { mutableStateOf<Rect?>(null) }
    var rootSizePx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val heroProgress by animateFloatAsState(
        targetValue = if (nowPlayingOpen && state.currentTrack != null) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = HeroEase),
        label = "heroProgress",
    )
    // Strictly disjoint ranges: Home fades out cleanly by 0.56; Now Playing stage fades in after 0.62 -> zero ghost overlap.
    val homeReveal = ((0.56f - heroProgress) / 0.56f).coerceIn(0f, 1f)
    val useHeroCoverFlight = npPage == "artwork" && state.artwork != null && miniArtRect != null &&
        (npArtRect != null || (rootSizePx.width > 0 && rootSizePx.height > 0))
    val heroFlyActive = useHeroCoverFlight && heroProgress in 0.005f..0.995f

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hostActivity = LocalContext.current.findActivity()
    LaunchedEffect(nowPlayingOpen) {
        if (nowPlayingOpen) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    BackHandler(enabled = true) {
        val action = resolveBackAction(
            BackNavSnapshot(
                showCreatePlaylist = showCreatePlaylist,
                showWebLogin = showWebLogin,
                qualityDialogOpen = qualityDialogOpen,
                contextMenuOpen = contextSheetTrack != null,
                nowPlayingOpen = nowPlayingOpen && state.currentTrack != null,
                nowPlayingPage = npPage,
                hasOpenOnlinePlaylist = state.openPlaylist != null,
                hasOpenLocalPlaylist = state.openLocalPlaylist != null,
                activeTab = activeTab,
                searchQuery = state.searchQuery,
            ),
        )
        Log.i(
            "MochyBack",
            "action=$action tab=$activeTab npOpen=$nowPlayingOpen npPage=$npPage",
        )
        when (action) {
            BackAction.CLOSE_CREATE_PLAYLIST -> showCreatePlaylist = false
            BackAction.CLOSE_WEB_LOGIN -> showWebLogin = false
            BackAction.CLOSE_QUALITY_DIALOG -> qualityDialogOpen = false
            BackAction.CLOSE_CONTEXT_MENU -> contextSheetTrack = null
            BackAction.CLOSE_NP_SUBPAGE -> npPage = "artwork"
            BackAction.CLOSE_NOW_PLAYING -> nowPlayingOpen = false
            BackAction.CLOSE_ONLINE_PLAYLIST -> viewModel.closeOnlinePlaylist()
            BackAction.CLOSE_LOCAL_PLAYLIST -> viewModel.closeLocalPlaylist()
            BackAction.CLEAR_SEARCH_QUERY -> {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                viewModel.setSearchQuery("")
            }
            BackAction.SWITCH_TO_HOME -> {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                activeTab = 0
            }
            BackAction.MOVE_TO_BACKGROUND -> {
                hostActivity?.moveTaskToBack(true)
            }
        }
    }

    // 5 clean bottom tabs matching desktop sidebar/dock parity (Home, Search, Library, Queue, Settings)
    val navItems = remember {
        listOf(
            NavTabItem("Home", R.drawable.ic_home),
            NavTabItem("Search", R.drawable.ic_search),
            NavTabItem("Library", R.drawable.ic_library),
            NavTabItem("Queue", R.drawable.ic_queue),
            NavTabItem("Settings", R.drawable.ic_settings),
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { rootSizePx = it },
        ) {
            // Single shared draw-phase GPU OKLab Voronoi mosaic backdrop (zero sibling recompositions!)
            MeshBackdrop(
                palette = state.palette,
                isPlaying = state.isPlaying,
                scrim = state.settings.backdropScrim,
                sharpness = when (state.settings.glassQuality) {
                    "High" -> 3.6f
                    "Reduced" -> 1.8f
                    else -> 3.2f
                },
                ambientMotion = state.settings.ambientMotion,
            )

            // Main content shell fades smoothly during hero open/close with a clean bottom edge fade under dock.
            if (homeReveal > 0.01f) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = homeReveal }
                        .statusBarsPadding(),
                ) {
                    if (state.openPlaylist == null && state.openLocalPlaylist == null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_mochy_mark),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                            Spacer(Modifier.width(8.dp))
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
                                fontSize = 27.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-0.6).sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (activeTab == 0) {
                                ActionPill("Open File", iconRes = R.drawable.ic_folder, onClick = onPickFile)
                            }
                            if (activeTab == 2) {
                                IconButton(onClick = { showCreatePlaylist = true }) {
                                    Icon(painterResource(R.drawable.ic_plus), contentDescription = "New Playlist", tint = Color.White, modifier = Modifier.size(22.dp))
                                }
                            }
                            if (activeTab == 3) {
                                val upNextCount = (state.queue.size - (state.queueIndex + 1).coerceAtLeast(0)).coerceAtLeast(0)
                                if (upNextCount > 0) {
                                    Text(
                                        text = "$upNextCount up next",
                                        color = Color.White.copy(alpha = 0.68f),
                                        fontFamily = InterFontFamily,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    val hasMini = state.currentTrack != null
                    val bottomContentPad = if (hasMini) 196.dp else 112.dp
                    val screenKey = when {
                        state.openPlaylist != null -> "pl_online_${state.openPlaylist.playlistId}"
                        state.openLocalPlaylist != null -> "pl_local_${state.openLocalPlaylist.id}"
                        else -> "tab_$activeTab"
                    }
                    // Direct hardware layer scroll viewport with smooth tab/detail AnimatedContent transition.
                    Box(modifier = Modifier.weight(1f)) {
                        AnimatedContent(
                            targetState = screenKey,
                            transitionSpec = {
                                (fadeIn(tween(220, easing = HeroEase)) +
                                    scaleIn(initialScale = 0.985f, animationSpec = tween(220, easing = HeroEase)))
                                    .togetherWith(fadeOut(tween(150)))
                            },
                            label = "mainTabTransition",
                        ) { targetKey ->
                            when {
                                targetKey.startsWith("pl_online_") && state.openPlaylist != null -> {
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
                                targetKey.startsWith("pl_local_") && state.openLocalPlaylist != null -> {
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
                                targetKey == "tab_0" -> {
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
                                targetKey == "tab_1" -> {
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
                                targetKey == "tab_2" -> {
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
                                targetKey == "tab_3" -> {
                                    QueueContentPanel(
                                        state = state,
                                        bottomPad = bottomContentPad,
                                        showNowPlayingCard = true,
                                        onOpenNowPlaying = {
                                            npPage = "artwork"
                                            nowPlayingOpen = true
                                        },
                                        onToggleShuffle = viewModel::toggleShuffle,
                                        onCycleRepeat = viewModel::cycleRepeatMode,
                                        onToggleAutomix = { viewModel.updateSettings { it.copy(upNextAutoplay = !it.upNextAutoplay) } },
                                        onClearQueue = viewModel::clearQueue,
                                        onClearHistory = viewModel::clearHistory,
                                        onPlayQueueIndex = { idx -> viewModel.playTracks(state.queue, idx) },
                                        onRemoveQueueIndex = viewModel::removeFromQueue,
                                        onMoveQueueItem = viewModel::moveQueueItem,
                                        onPlayAutomixIndex = viewModel::playAutomixIndex,
                                        onPlayHistory = { list, idx -> viewModel.playTracks(list, idx) },
                                        onMoreTrack = { contextSheetTrack = it },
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
                }
            }

            // Dismissible Liquid Glass error toast (clears NowPlaying header cleanly when open).
            AnimatedVisibility(
                visible = state.statusError.isNotEmpty(),
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(180)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = if (nowPlayingOpen) 68.dp else 10.dp, bottom = 10.dp),
            ) {
                LiquidGlassSurface(
                    cornerRadius = 16.dp,
                    tintColor = Color(0xFF3A1218),
                    tintAlpha = 0.92f,
                    borderAlpha = 0.48f,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.statusError,
                            color = Color(0xFFFFD8D8),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = viewModel::dismissError, modifier = Modifier.size(32.dp)) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = "Dismiss", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Floating Liquid Glass bottom dock: Mini-Player Pill + 4-tab Capsule
            if (homeReveal > 0.01f) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .graphicsLayer { alpha = homeReveal }
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.currentTrack != null) {
                        MiniPlayerBar(
                            state = state,
                            positionMsFlow = positionMsFlow,
                            hideThumbForHero = useHeroCoverFlight && heroProgress > 0.005f,
                            onArtPositioned = { miniArtRect = it },
                            onOpen = { nowPlayingOpen = true },
                            onPlayPause = viewModel::playPause,
                            onNext = viewModel::next,
                            onPrevious = viewModel::previous,
                            onOpenQueue = {
                                npPage = "queue"
                                nowPlayingOpen = true
                            },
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
            }

            // Full-screen Now Playing overlay synced to desktop heroProgress!
            if (heroProgress > 0.005f && state.currentTrack != null) {
                val current = state.currentTrack!!
                val isLiked = state.likedKeys.contains(MochyDatabase.trackKey(current))
                NowPlayingScreen(
                    track = current,
                    state = state,
                    positionMsFlow = positionMsFlow,
                    activePage = npPage,
                    heroProgress = heroProgress,
                    heroFlyActive = heroFlyActive,
                    isLiked = isLiked,
                    onArtPositioned = { npArtRect = it },
                    onPageChange = { npPage = it },
                    onClose = { nowPlayingOpen = false },
                    onPlayPause = viewModel::playPause,
                    onSeek = viewModel::seekTo,
                    onNext = viewModel::next,
                    onPrevious = viewModel::previous,
                    onToggleShuffle = viewModel::toggleShuffle,
                    onCycleRepeat = viewModel::cycleRepeatMode,
                    onToggleAutomix = { viewModel.updateSettings { it.copy(upNextAutoplay = !it.upNextAutoplay) } },
                    onClearQueue = viewModel::clearQueue,
                    onClearHistory = viewModel::clearHistory,
                    onPlayHistory = { list, idx -> viewModel.playTracks(list, idx) },
                    onToggleLike = { viewModel.toggleLike(current) },
                    onOpenMenu = { contextSheetTrack = current },
                    onOpenQualityDialog = { qualityDialogOpen = true },
                    onAdjustLyricOffset = viewModel::adjustLyricOffset,
                    onResetLyricOffset = viewModel::resetLyricOffset,
                    onRefetchLyrics = viewModel::refetchLyrics,
                    onPlayQueueIndex = { idx -> viewModel.playTracks(state.queue, idx) },
                    onRemoveQueueIndex = viewModel::removeFromQueue,
                    onMoveQueueItem = viewModel::moveQueueItem,
                    onPlayAutomixIndex = viewModel::playAutomixIndex,
                    onMoreTrack = { contextSheetTrack = it },
                )
            }

            // Shared-element Flying Hero Cover Overlay (only in Artwork mode, with deterministic fallback rect on frame 1 -> zero snap/double art).
            val density = LocalDensity.current
            val padXPx = with(density) { NowPlayingPagePadX.toPx() }
            val fallbackDstRect = if (rootSizePx.width > 0 && rootSizePx.height > 0) {
                val cardW = (rootSizePx.width - 2f * padXPx).coerceAtLeast(120f)
                val stageCenterY = rootSizePx.height * 0.36f
                Rect(padXPx, stageCenterY - cardW * 0.5f, padXPx + cardW, stageCenterY + cardW * 0.5f)
            } else {
                null
            }
            val src = miniArtRect
            val dst = npArtRect ?: fallbackDstRect
            if (heroFlyActive && src != null && dst != null && state.artwork != null) {
                val x = lerpFloat(src.left, dst.left, heroProgress)
                val y = lerpFloat(src.top, dst.top, heroProgress)
                val w = lerpFloat(src.width, dst.width, heroProgress).coerceAtLeast(1f)
                val h = lerpFloat(src.height, dst.height, heroProgress).coerceAtLeast(1f)
                val radDp = lerpFloat(12f, 14f, heroProgress)
                Image(
                    bitmap = state.artwork.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                        .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                        .clip(RoundedCornerShape(radDp.dp)),
                )
            }

            AudioQualityDialog(
                visible = qualityDialogOpen,
                track = state.currentTrack,
                onOpenSettings = {
                    nowPlayingOpen = false
                    activeTab = 4
                },
                onDismiss = { qualityDialogOpen = false },
            )

            contextSheetTrack?.let { target ->
                TrackContextSheet(
                    track = target,
                    artwork = if (target.id == state.currentTrack?.id) state.artwork else null,
                    isLiked = state.likedKeys.contains(MochyDatabase.trackKey(target)),
                    playlists = state.savedPlaylists,
                    onDismiss = { contextSheetTrack = null },
                    onToggleLike = { viewModel.toggleLike(target) },
                    onPlayNext = { viewModel.addNextInQueue(target) },
                    onAddToQueue = { viewModel.addToEndOfQueue(target) },
                    onStartAutomix = { viewModel.startAutomixFrom(target) },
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
        if (state.tracks.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Recently Added", color = Color.White, fontFamily = InterFontFamily, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp))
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
                            color = Color.White.copy(alpha = 0.70f),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                        )
                    }
                    if (!state.ytSignedIn) {
                        ActionPill("Sign in", primary = true, onClick = onSignIn)
                    } else {
                        IconButton(onClick = onRefresh) {
                            Icon(painterResource(R.drawable.ic_refresh), contentDescription = "Refresh", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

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
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.14f))
                                .border(1.dp, Color.White.copy(alpha = if (active) 0.9f else 0.22f), RoundedCornerShape(50))
                                .clickable { onMoodToggle(mood) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(mood, color = if (active) Color(0xFF0C0D12) else Color.White, fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (state.ytSignedIn && dedupedPlaylists.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Your Playlists", color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp))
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
                item { Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) } }
            }

            val visibleShelves = state.ytHomeShelves.filterNot { it.title.contains("radio", ignoreCase = true) }
            items(visibleShelves) { shelf ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(shelf.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp))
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
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Recently Played", color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        itemsIndexed(state.history.take(12), key = { i, t -> "rp_${t.id}_$i" }) { idx, track ->
                            HomeTrackSquareCard(track) { onPlayTrack(state.history, idx) }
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
            placeholder = { Text("Search for tracks, albums, artists...", color = Color.White.copy(alpha = 0.60f), fontFamily = InterFontFamily) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = Color.White.copy(alpha = 0.80f), modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear", tint = Color.White.copy(alpha = 0.80f), modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.White.copy(alpha = 0.42f),
                unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                focusedContainerColor = Color(0x66121624),
                unfocusedContainerColor = Color(0x4D121624),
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
                            Text("Clear", color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onClearRecents).padding(6.dp))
                        }
                    }
                    items(state.recentSearches, key = { it.query }) { entry ->
                        val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(entry.artUrl, 192), entry.artUrl) {
                            if (value == null && entry.artUrl.isNotEmpty()) value = ArtworkLoader.load(entry.artUrl, maxDimPx = 192)
                        }
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth().clickable { onTapRecent(entry.query) },
                            cornerRadius = 15.dp,
                            tintAlpha = 0.48f,
                            borderAlpha = 0.22f,
                            elevation = 4.dp,
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                ArtworkBox(bitmap = bmp, size = 38.dp, corner = 9.dp)
                                Spacer(Modifier.width(12.dp))
                                Text(entry.query, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = { onRemoveRecent(entry.query) }, modifier = Modifier.size(32.dp)) {
                                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove", tint = Color.White.copy(alpha = 0.62f), modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                } else {
                    item { EmptyNote("Type a song, artist, or album to search.") }
                }
            }
        } else {
            if (state.ytSearchLoading) {
                Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp), strokeWidth = 2.dp) }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.ytSearchResults.isNotEmpty()) {
                    item { Text("YouTube Music", color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    itemsIndexed(state.ytSearchResults, key = { i, t -> "yt_${t.ytVideoId}_$i" }) { _, track ->
                        TrackRow(track, isCurrent = state.currentTrack?.id == track.id, onMore = { onMore(track) }) {
                            onPlayTrack(listOf(track), 0)
                        }
                    }
                }
                if (filteredLocal.isNotEmpty()) {
                    item { Text("Local Library", color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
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

/**
 * Redesigned Liquid Glass Library tab:
 * - Fitted stat grid (zero mid-word clipping like "Play...")
 * - Real embedded album artwork for Albums view
 * - Frosted Liquid Glass cards & filter capsules
 */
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
    val ctx = LocalContext.current

    if (!hasAudioPermission && selectedFilter != "Liked" && selectedFilter != "Playlists") {
        PermissionCard(onRequestPermission = onRequestPermission, onPickFile = onPickFile)
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips) { chip ->
                    val active = chip == selectedFilter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Color.White else Color.White.copy(alpha = 0.14f))
                            .border(1.dp, Color.White.copy(alpha = if (active) 0.9f else 0.24f), RoundedCornerShape(50))
                            .clickable { onSelectFilter(chip) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(chip, color = if (active) Color(0xFF0C0D12) else Color.White, fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Clean Liquid Glass 4-stat strip sized evenly edge-to-edge so zero labels truncate.
        item {
            val stats = listOf(
                "Songs" to state.tracks.size,
                "Albums" to albumGroups.size,
                "Artists" to artistGroups.size,
                "Playlists" to totalPlaylists,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                stats.forEach { (label, count) ->
                    LiquidGlassSurface(
                        modifier = Modifier.weight(1f).clickable { onSelectFilter(label) },
                        cornerRadius = 16.dp,
                        tintAlpha = 0.52f,
                        borderAlpha = 0.28f,
                        elevation = 6.dp,
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
                            Text("$count", color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                            Text(label, color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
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
                item { ActionPill("New Playlist", primary = true, iconRes = R.drawable.ic_plus, onClick = onCreatePlaylist) }
                items(state.savedPlaylists, key = { "lpl_${it.id}" }) { pl ->
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenLocalPlaylist(pl) },
                        cornerRadius = 16.dp,
                        tintAlpha = 0.52f,
                        borderAlpha = 0.24f,
                        elevation = 6.dp,
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.ic_library), contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(pl.name, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("${pl.trackCount} tracks • Local", color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp)
                            }
                        }
                    }
                }
                items(state.ytPlaylists, key = { "ypl_${it.playlistId}" }) { pl ->
                    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(pl.artUrl, 192), pl.artUrl) {
                        if (value == null && pl.artUrl.isNotEmpty()) value = ArtworkLoader.load(pl.artUrl, maxDimPx = 192)
                    }
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenOnlinePlaylist(pl) },
                        cornerRadius = 16.dp,
                        tintAlpha = 0.52f,
                        borderAlpha = 0.24f,
                        elevation = 6.dp,
                    ) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtworkBox(bitmap = bmp, size = 44.dp, corner = 10.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(pl.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("${pl.subtitle.ifEmpty { "YouTube Music" }} • Online", color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            "Albums" -> {
                items(albumGroups.entries.toList(), key = { it.key }) { (album, list) ->
                    val first = list.firstOrNull()
                    val bmp by produceState<Bitmap?>(
                        initialValue = first?.let { MediaScanner.getCachedArtwork(it) },
                        first?.uriString,
                    ) {
                        if (value == null && first != null) value = MediaScanner.loadArtwork(ctx, first, maxDimPx = 192)
                    }
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth().clickable { onPlayTracks(list, 0) },
                        cornerRadius = 16.dp,
                        tintAlpha = 0.52f,
                        borderAlpha = 0.24f,
                        elevation = 6.dp,
                    ) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtworkBox(bitmap = bmp, size = 50.dp, corner = 11.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(album, color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${first?.artist.orEmpty()} • ${list.size} tracks", color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            "Artists" -> {
                items(artistGroups.entries.toList(), key = { it.key }) { (artist, list) ->
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth().clickable { onPlayTracks(list, 0) },
                        cornerRadius = 16.dp,
                        tintAlpha = 0.52f,
                        borderAlpha = 0.24f,
                        elevation = 6.dp,
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(artist, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("${list.size} tracks", color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp)
                        }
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
private fun EmptyNote(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 18.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White.copy(alpha = 0.70f), fontFamily = InterFontFamily, fontSize = 14.sp)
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
        Text(track.artist, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HomeTrackSquareCard(track: Track, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(
        initialValue = if (track.isOnline) ArtworkLoader.getMemoryCached(track.artUrl, 320) else MediaScanner.getCachedArtwork(track),
        track.uriString,
        track.artUrl,
    ) {
        if (value == null) {
            value = if (track.isOnline && track.artUrl.isNotEmpty()) ArtworkLoader.load(track.artUrl, maxDimPx = 320)
            else if (!track.isOnline) MediaScanner.loadArtwork(ctx, track, maxDimPx = 320)
            else null
        }
    }
    Column(
        modifier = Modifier.width(136.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 136.dp, corner = 14.dp)
        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(track.artist, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OnlinePlaylistCard(playlist: OnlinePlaylist, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(playlist.artUrl, 320), playlist.artUrl) {
        if (value == null) value = ArtworkLoader.load(playlist.artUrl, maxDimPx = 320)
    }
    Column(
        modifier = Modifier.width(142.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(142.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (bmp == null) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = playlist.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(painterResource(R.drawable.ic_heart_filled), contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp))
            }
        }
        Text(playlist.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(playlist.subtitle, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OnlineTrackCard(track: Track, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(track.artUrl, 320), track.artUrl) {
        if (value == null) value = ArtworkLoader.load(track.artUrl, maxDimPx = 320)
    }
    Column(
        modifier = Modifier.width(142.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 142.dp, corner = 14.dp)
        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(track.artist, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp)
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
internal fun TrackRow(track: Track, isCurrent: Boolean, onMore: () -> Unit, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val art by produceState<Bitmap?>(
        initialValue = if (track.isOnline) ArtworkLoader.getMemoryCached(track.artUrl, 192) else MediaScanner.getCachedArtwork(track),
        track.uriString,
        track.artUrl,
    ) {
        if (value == null) {
            value = if (track.isOnline && track.artUrl.isNotEmpty()) ArtworkLoader.load(track.artUrl, maxDimPx = 192)
            else if (!track.isOnline) MediaScanner.loadArtwork(ctx, track, maxDimPx = 192)
            else null
        }
    }
    // Borderless song row directly over the mosaic backdrop (matches desktop QueueView.qml / SearchView.qml);
    // only the actively playing track receives a subtle translucent pill highlight.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) Color.White.copy(alpha = 0.13f) else Color.Transparent)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtworkBox(bitmap = art, size = 46.dp, corner = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${track.artist} • ${if (track.isOnline) "YT Music" else FormatBadge.codecLabel(track.mimeType, track.filePath)}",
                    color = Color.White.copy(alpha = 0.70f),
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (track.durationMs > 0L) {
                Spacer(Modifier.width(8.dp))
                Text(
                    FormatBadge.formatDuration(track.durationMs),
                    color = Color.White.copy(alpha = 0.60f),
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.width(2.dp))
            IconButton(onClick = onMore, modifier = Modifier.size(34.dp)) {
                Icon(painterResource(R.drawable.ic_more), contentDescription = "Options", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun MiniPlayerProgressBar(positionMsFlow: StateFlow<Long>, durationMs: Long, modifier: Modifier = Modifier) {
    val positionMs by positionMsFlow.collectAsState()
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    androidx.compose.foundation.Canvas(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 2.dp)
            .height(2.dp)
            .clip(RoundedCornerShape(1.dp)),
    ) {
        drawRect(color = Color.White.copy(alpha = 0.16f))
        val fillW = size.width * progress
        if (fillW > 0.5f) {
            drawRect(color = Color.White.copy(alpha = 0.88f), size = androidx.compose.ui.geometry.Size(fillW, size.height))
        }
    }
}

@Composable
private fun TimeLabelsRow(
    track: Track,
    isResolvingStream: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onQualityClick: () -> Unit,
) {
    val positionMs by positionMsFlow.collectAsState()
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
        Box(modifier = Modifier.align(Alignment.Center)) {
            if (isResolvingStream) {
                Text("Resolving…", color = Color.White.copy(alpha = 0.76f), fontFamily = InterFontFamily, fontSize = 11.sp)
            } else {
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
private fun MiniPlayerBar(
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
        tintAlpha = 0.80f,
        tintColor = Color(0xFF10131D),
        borderAlpha = 0.36f,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            MiniPlayerProgressBar(
                positionMsFlow = positionMsFlow,
                durationMs = state.durationMs,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            Row(
                modifier = Modifier.fillMaxSize().padding(start = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { onArtPositioned(it.boundsInRoot()) }
                        .alpha(if (hideThumbForHero) 0f else 1f),
                ) {
                    ArtworkBox(bitmap = state.artwork, size = 44.dp, corner = 12.dp)
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(track.artist, color = Color.White.copy(alpha = 0.70f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        AudioQualityBadge(track = track, compact = true, onClick = onQualityClick)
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

@Composable
private fun NowPlayingScreen(
    track: Track,
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    activePage: String,
    heroProgress: Float,
    heroFlyActive: Boolean,
    isLiked: Boolean,
    onArtPositioned: (Rect) -> Unit,
    onPageChange: (String) -> Unit,
    onClose: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutomix: () -> Unit,
    onClearQueue: () -> Unit,
    onClearHistory: () -> Unit,
    onPlayHistory: (List<Track>, Int) -> Unit,
    onToggleLike: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenQualityDialog: () -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    onRefetchLyrics: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onPlayAutomixIndex: (Int) -> Unit,
    onMoreTrack: (Track) -> Unit,
) {
    val morphedCompact = activePage == "lyrics" || activePage == "queue"
    val morphProgress by animateFloatAsState(
        targetValue = if (morphedCompact) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = HeroEase),
        label = "npMorph",
    )
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.94f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.78f),
        label = "artScale",
    )
    val stageFade = if (morphedCompact) {
        ((heroProgress - 0.28f) / 0.68f).coerceIn(0f, 1f)
    } else {
        ((heroProgress - 0.62f) / 0.38f).coerceIn(0f, 1f)
    }
    val sheetSlideYPx = if (morphedCompact) {
        with(LocalDensity.current) { ((1f - heroProgress) * 44.dp.toPx()).roundToInt() }
    } else {
        0
    }

    var controlsVisible by remember(activePage, state.settings.autoHideLyricsControls) { mutableStateOf(true) }
    var controlsPokeCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(activePage, state.isPlaying, controlsVisible, controlsPokeCount, state.settings.autoHideLyricsControls) {
        if (activePage == "lyrics" && state.isPlaying && controlsVisible && state.settings.autoHideLyricsControls) {
            delay(3_200L)
            controlsVisible = false
        }
    }

    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val animatedDragY by animateFloatAsState(dragOffsetY, spring(stiffness = Spring.StiffnessMedium), label = "dragY")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, (animatedDragY.roundToInt().coerceAtLeast(0)) + sheetSlideYPx) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragOffsetY > 170f) onClose()
                        dragOffsetY = 0f
                    },
                    onDragCancel = { dragOffsetY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        if (dragAmount > 0f || dragOffsetY > 0f) dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                    },
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = stageFade }
                .statusBarsPadding(),
        ) {
            AnimatedVisibility(
                visible = morphedCompact,
                enter = if (heroProgress >= 0.96f) {
                    fadeIn(tween(260, easing = HeroEase)) + expandVertically(tween(320, easing = HeroEase))
                } else {
                    fadeIn(tween(180))
                },
                exit = if (heroProgress >= 0.96f) {
                    fadeOut(tween(180)) + shrinkVertically(tween(240, easing = HeroEase))
                } else {
                    fadeOut(tween(160))
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = NowPlayingPagePadX, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clickable { onPageChange("artwork") }
                            .shadow(10.dp, RoundedCornerShape(11.dp), clip = false),
                    ) {
                        ArtworkBox(bitmap = state.artwork, size = 58.dp, corner = 11.dp)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f).clickable { onPageChange("artwork") }) {
                        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, color = Color.White.copy(alpha = 0.74f), fontFamily = InterFontFamily, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onToggleLike),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart),
                            contentDescription = "Like",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onOpenMenu),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_more),
                            contentDescription = "Options",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = activePage,
                    transitionSpec = {
                        (fadeIn(tween(240, easing = HeroEase)) +
                            scaleIn(initialScale = 0.975f, animationSpec = tween(240, easing = HeroEase)))
                            .togetherWith(fadeOut(tween(180)))
                    },
                    label = "nowPlayingPageTransition",
                ) { page ->
                    when (page) {
                        "lyrics" -> {
                            val showLyricsControls = controlsVisible || !state.settings.autoHideLyricsControls
                            val density = LocalDensity.current
                            var controlsPanelHeightPx by remember { mutableIntStateOf(0) }
                            val fallbackBlockPx = with(density) { 235.dp.roundToPx() }
                            val featherTopPx = with(density) { 30.dp.roundToPx() }
                            val blockedBottomPx = if (controlsPanelHeightPx > 0) {
                                (controlsPanelHeightPx - featherTopPx).coerceAtLeast(fallbackBlockPx / 2)
                            } else {
                                fallbackBlockPx
                            }
                            Box(modifier = Modifier.fillMaxSize()) {
                                // Full-height lyrics aligned strictly to NowPlayingPagePadX; soft alpha masks above controls or gesture bar.
                                WordSweepLyricsPanel(
                                    lyrics = state.lyrics,
                                    loading = state.lyricsLoading,
                                    message = state.lyricsMessage,
                                    positionMsFlow = positionMsFlow,
                                    offsetMs = state.lyricOffsetMs,
                                    isPlaying = state.isPlaying,
                                    highQuality = state.settings.glassQuality != "Reduced",
                                    controlsVisible = showLyricsControls,
                                    showTimingFooter = false,
                                    onTapSurface = {
                                        controlsVisible = !controlsVisible
                                        if (controlsVisible) controlsPokeCount++
                                    },
                                    onRevealControls = {
                                        controlsVisible = true
                                        controlsPokeCount++
                                    },
                                    onSeek = { pos ->
                                        onSeek(pos)
                                        controlsPokeCount++
                                    },
                                    onRefetch = onRefetchLyrics,
                                    modifier = Modifier.fillMaxSize(),
                                    pagePadX = NowPlayingPagePadX,
                                    blockedBottomPx = blockedBottomPx,
                                )

                                // Bottom-anchored slow auto-fading controls + seamless gradient scrim (380ms reveal, 820ms hide).
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = showLyricsControls,
                                    enter = fadeIn(tween(380, easing = HeroEase)),
                                    exit = fadeOut(tween(820, easing = ControlsFadeOutEase)),
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onSizeChanged { if (it.height > 0) controlsPanelHeightPx = it.height }
                                            .background(
                                                Brush.verticalGradient(
                                                    0.0f to Color.Transparent,
                                                    0.28f to Color(0x3606070B),
                                                    0.64f to Color(0x8406070B),
                                                    1.0f to Color(0xB806070B),
                                                ),
                                            )
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                            ) {
                                                controlsVisible = true
                                                controlsPokeCount++
                                            }
                                            .navigationBarsPadding()
                                            .padding(horizontal = NowPlayingPagePadX)
                                            .padding(top = 56.dp, bottom = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        NowPlayingTransportBlock(
                                            track = track,
                                            state = state,
                                            positionMsFlow = positionMsFlow,
                                            activePage = page,
                                            onSeek = onSeek,
                                            onOpenQualityDialog = onOpenQualityDialog,
                                            onToggleShuffle = onToggleShuffle,
                                            onPrevious = onPrevious,
                                            onPlayPause = onPlayPause,
                                            onNext = onNext,
                                            onCycleRepeat = onCycleRepeat,
                                            onPageChange = onPageChange,
                                        )
                                    }
                                }
                            }
                        }
                        "queue" -> {
                            QueueContentPanel(
                                state = state,
                                bottomPad = 12.dp,
                                showNowPlayingCard = false,
                                onOpenNowPlaying = { onPageChange("artwork") },
                                onToggleShuffle = onToggleShuffle,
                                onCycleRepeat = onCycleRepeat,
                                onToggleAutomix = onToggleAutomix,
                                onClearQueue = onClearQueue,
                                onClearHistory = onClearHistory,
                                onPlayQueueIndex = onPlayQueueIndex,
                                onRemoveQueueIndex = onRemoveQueueIndex,
                                onMoveQueueItem = onMoveQueueItem,
                                onPlayAutomixIndex = onPlayAutomixIndex,
                                onPlayHistory = onPlayHistory,
                                onMoreTrack = onMoreTrack,
                            )
                        }
                        else -> {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = NowPlayingPagePadX),
                                contentAlignment = Alignment.Center,
                            ) {
                                val cardSize = minOf(maxWidth, (maxHeight - 20.dp).coerceAtLeast(160.dp))
                                Box(
                                    modifier = Modifier
                                        .size(cardSize)
                                        .onGloballyPositioned { if (activePage == "artwork" && !heroFlyActive) onArtPositioned(it.boundsInRoot()) }
                                        .alpha(if (heroFlyActive && activePage == "artwork") 0f else 1f)
                                        .scale(artScale)
                                        .shadow(22.dp, RoundedCornerShape(14.dp), clip = false)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0x44181C2C)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (state.artwork != null) {
                                        Image(
                                            bitmap = state.artwork.asImageBitmap(),
                                            contentDescription = track.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(painterResource(R.drawable.ic_mochy_mark), contentDescription = null, tint = Color.White.copy(alpha = 0.25f), modifier = Modifier.size(86.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (activePage != "lyrics") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = NowPlayingPagePadX)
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
                                Text(sub, color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable(onClick = onToggleLike),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(painterResource(if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart), contentDescription = "Like", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable(onClick = onOpenMenu),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(painterResource(R.drawable.ic_more), contentDescription = "Options", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }

                    NowPlayingTransportBlock(
                        track = track,
                        state = state,
                        positionMsFlow = positionMsFlow,
                        activePage = activePage,
                        onSeek = onSeek,
                        onOpenQualityDialog = onOpenQualityDialog,
                        onToggleShuffle = onToggleShuffle,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onCycleRepeat = onCycleRepeat,
                        onPageChange = onPageChange,
                    )
                }
            }
        }
    }
}

@Composable
private fun NowPlayingTransportBlock(
    track: Track,
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    activePage: String,
    onSeek: (Long) -> Unit,
    onOpenQualityDialog: () -> Unit,
    onToggleShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit,
    onPageChange: (String) -> Unit,
) {
    AppleScrubber(positionMsFlow = positionMsFlow, durationMs = state.durationMs, onSeek = onSeek)
    TimeLabelsRow(track = track, isResolvingStream = state.isResolvingStream, positionMsFlow = positionMsFlow, durationMs = state.durationMs, onQualityClick = onOpenQualityDialog)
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
                Icon(
                    painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = "Play/Pause",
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
                .background(if (activePage == "lyrics") Color.White.copy(alpha = 0.20f) else Color.Transparent)
                .clickable { onPageChange(if (activePage == "lyrics") "artwork" else "lyrics") },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_lyrics),
                contentDescription = "Lyrics",
                tint = if (activePage == "lyrics") Color.White else Color.White.copy(alpha = 0.56f),
                modifier = Modifier.size(20.dp),
            )
        }

        // Single non-duplicate borderless glass lyrics badge ("TTML" / "Word" / "LRC" / "Text") dead-center on utility row.
        val lyricsFormatLabel = when {
            activePage != "lyrics" || state.lyrics == null -> ""
            state.lyrics.formatTag.isNotEmpty() -> state.lyrics.formatTag
            state.lyrics.isOfficialTtml && state.lyrics.isWordSynced -> "TTML"
            state.lyrics.isWordSynced -> "Word"
            state.lyrics.isSynced -> "LRC"
            else -> "Text"
        }
        if (lyricsFormatLabel.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = lyricsFormatLabel,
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
                .clickable { onPageChange(if (activePage == "queue") "artwork" else "queue") },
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
private fun TransportGlyphButton(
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
            .scale(pressScale)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = pressAlpha))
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeLoginOverlay(onCookiesReady: (String) -> Unit, onClose: () -> Unit) {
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
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Close", tint = Color.White, modifier = Modifier.size(20.dp)) }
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
    LiquidGlassSurface(modifier = Modifier.fillMaxWidth().padding(20.dp), cornerRadius = 22.dp, tintAlpha = 0.65f) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Allow Audio Access", color = Color.White, fontFamily = InterFontFamily, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Grant access to your music files so Mochy can scan FLAC, ALAC, MP3, M4A, Opus, and WAV tracks.", color = Color.White.copy(alpha = 0.80f), fontFamily = InterFontFamily, fontSize = 14.sp)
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
internal fun ArtworkBox(bitmap: Bitmap?, size: Dp, corner: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Color(0x55181C2C))
            .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap = bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(painterResource(R.drawable.ic_mochy_mark), contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(size * 0.44f))
        }
    }
}
