package com.mochy.android.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.viewinterop.AndroidView
import com.mochy.android.R
import com.mochy.android.data.FollowedArtist
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.MediaScanner
import com.mochy.android.data.MochyDatabase
import com.mochy.android.data.RecentSearchEntry
import com.mochy.android.data.SavedPlaylist
import com.mochy.android.data.Track
import com.mochy.android.lyrics.hasUsableLyrics
import com.mochy.android.online.ArtistRelease
import com.mochy.android.online.ArtistSummary
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.OnlineAlbumPage
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.online.SearchCategory
import com.mochy.android.online.VideoStreamSelector
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.playback.VideoPlaybackBridge
import com.mochy.android.ui.components.AudioQualityDialog
import com.mochy.android.ui.components.CreatePlaylistDialog
import com.mochy.android.ui.components.FullscreenVideoOverlay
import com.mochy.android.ui.components.VideoQualitySheet
import com.mochy.android.ui.components.QueueContentPanel
import com.mochy.android.ui.components.TrackContextSheet
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.glass.MeshBackdrop
import com.mochy.android.ui.screens.ActionPill
import com.mochy.android.ui.screens.ArtistPageScreen
import com.mochy.android.ui.screens.SettingsScreen
import com.mochy.android.ui.theme.InterFontFamily
import com.mochy.android.ui.theme.MochyTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private val MOOD_CHIPS = listOf(
    "Podcasts", "Relax", "Romance", "Feel good", "Party",
    "Energize", "Commute", "Sad", "Workout", "Focus", "Sleep",
)

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun Rect.relativeTo(origin: Offset): Rect =
    if (origin == Offset.Zero) this else translate(-origin.x, -origin.y)

private fun Rect.toCenteredSquare(): Rect {
    val side = minOf(width, height).coerceAtLeast(1f)
    val cx = center.x
    val cy = center.y
    return Rect(cx - side * 0.5f, cy - side * 0.5f, cx + side * 0.5f, cy + side * 0.5f)
}

private fun Rect.scaleCentered(scale: Float): Rect {
    if (scale == 1f) return this
    val cx = center.x
    val cy = center.y
    val hw = width * 0.5f * scale
    val hh = height * 0.5f * scale
    return Rect(cx - hw, cy - hh, cx + hw, cy + hh)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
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
    var videoQualitySheetOpen by remember { mutableStateOf(false) }
    val videoState by VideoPlaybackBridge.state.collectAsState()
    val videoQualityOptions = remember(videoState.availableHeights) {
        VideoStreamSelector.buildQualityOptions(videoState.availableHeights)
    }
    val videoActivity = androidx.activity.compose.LocalActivity.current
    val keepScreenOn = (videoState.isFullscreen || (nowPlayingOpen && npPage == "artwork" && videoState.isVideoActive)) && state.isPlaying
    androidx.compose.runtime.DisposableEffect(videoActivity, keepScreenOn) {
        val window = videoActivity?.window
        if (keepScreenOn) {
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    var lyricsArmed by remember { mutableStateOf(npPage == "lyrics") }
    val currentTrackKey = state.currentTrack?.let { MochyDatabase.trackKey(it) }.orEmpty()
    val hasUsableLyrics = remember(state.lyrics) { hasUsableLyrics(state.lyrics) }
    LaunchedEffect(currentTrackKey, hasUsableLyrics, state.lyricsLoading, lyricsArmed) {
        val resolvedPage = onTrackOrLyricsChanged(
            currentPage = npPage,
            lyricsArmed = lyricsArmed,
            hasUsableLyrics = hasUsableLyrics,
            isLoading = state.lyricsLoading,
        )
        if (resolvedPage != npPage) {
            npPage = resolvedPage
        }
    }
    var activeTab by remember { mutableIntStateOf(0) } // 0=Home, 1=Search, 2=Library, 3=Queue, 4=Settings
    var visitedTabs by remember { mutableStateOf(setOf(0)) }
    LaunchedEffect(activeTab) {
        if (activeTab !in visitedTabs) {
            visitedTabs = visitedTabs + activeTab
        }
    }
    // Pre-warm Settings off-frame after idle startup so first tap stays warm without cold inflation.
    LaunchedEffect(Unit) {
        delay(1_200L)
        if (4 !in visitedTabs) {
            visitedTabs = visitedTabs + 4
        }
    }
    var showWebLogin by remember { mutableStateOf(false) }
    var qualityDialogOpen by remember { mutableStateOf(false) }
    var contextSheetTrack by remember { mutableStateOf<Track?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var showAccountPopover by remember { mutableStateOf(false) }
    var libraryFilter by remember { mutableStateOf("All") }

    // Shared-element hero transition rects (MiniPlayer thumb <-> NowPlaying cover or compact header thumb)
    var miniArtRect by remember { mutableStateOf<Rect?>(null) }
    var npArtRect by remember { mutableStateOf<Rect?>(null) }
    var compactArtRect by remember { mutableStateOf<Rect?>(null) }
    var closeStartRect by remember { mutableStateOf<Rect?>(null) }
    val npDragOffsetYState = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val npSubPageProgressState = animateFloatAsState(
        targetValue = if (npPage == "artwork") 0f else 1f,
        animationSpec = tween(durationMillis = 320, easing = HeroEase),
        label = "rootSubPageProgress",
    )
    var lastControlsHeightPx by remember { mutableIntStateOf(0) }
    var rootOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var rootSizePx by remember { mutableStateOf(IntSize.Zero) }
    val heroProgressState = animateFloatAsState(
        targetValue = if (nowPlayingOpen && state.currentTrack != null) 1f else 0f,
        animationSpec = tween(durationMillis = 390, easing = HeroEase),
        label = "heroProgress",
    )
    val isHeroFullyClosed by remember { derivedStateOf { heroProgressState.value <= 0.005f } }
    LaunchedEffect(isHeroFullyClosed, nowPlayingOpen) {
        if (isHeroFullyClosed && !nowPlayingOpen && closeStartRect != null) {
            closeStartRect = null
        }
    }
    // Tighter overlapping reveal with stageFade ((p - 0.42) / 0.58) clears Home faster with zero blank frame.
    val isHomeDrawn by remember {
        derivedStateOf { ((0.58f - heroProgressState.value) / 0.58f).coerceIn(0f, 1f) > 0.005f }
    }
    val isHomePointerBlocked by remember {
        derivedStateOf { ((0.58f - heroProgressState.value) / 0.58f).coerceIn(0f, 1f) <= 0.01f }
    }
    val isNowPlayingMounted by remember { derivedStateOf { heroProgressState.value > 0.005f } }
    // Match Desktop Main.qml:636 + NowPlayingView.qml:35-48: fly cover on artwork, lyrics, and queue.
    val safeSrcRect = miniArtRect?.takeIf { !it.isEmpty }
    val useHeroCoverFlight = state.artwork != null &&
        safeSrcRect != null &&
        rootSizePx.width > 0 && rootSizePx.height > 0
    // Keep flying hero cover active across the full deceleration tail on both open and close (zero early snap).
    val heroFlyActive by remember(useHeroCoverFlight) {
        derivedStateOf { useHeroCoverFlight && heroProgressState.value in 0.005f..0.9999f }
    }
    val hideThumbForHero by remember(useHeroCoverFlight) {
        derivedStateOf { useHeroCoverFlight && heroProgressState.value > 0.01f }
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hostActivity = LocalContext.current.findActivity()
    LaunchedEffect(nowPlayingOpen) {
        if (nowPlayingOpen) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    MochyBackHandler(
        snapshot = BackNavSnapshot(
            showCreatePlaylist = showCreatePlaylist,
            showWebLogin = showWebLogin,
            qualityDialogOpen = qualityDialogOpen,
            contextMenuOpen = contextSheetTrack != null,
            nowPlayingOpen = nowPlayingOpen && state.currentTrack != null,
            nowPlayingPage = npPage,
            hasOpenOnlinePlaylist = state.openPlaylist != null,
            hasOpenLocalPlaylist = state.openLocalPlaylist != null,
            hasOpenArtistPage = state.artistStack.isNotEmpty,
            activeTab = activeTab,
            searchQuery = state.searchQuery,
        ),
    ) { action ->
        when (action) {
            BackAction.CLOSE_CREATE_PLAYLIST -> showCreatePlaylist = false
            BackAction.CLOSE_WEB_LOGIN -> showWebLogin = false
            BackAction.CLOSE_QUALITY_DIALOG -> qualityDialogOpen = false
            BackAction.CLOSE_CONTEXT_MENU -> contextSheetTrack = null
            BackAction.CLOSE_NP_SUBPAGE -> {
                if (npPage == "lyrics") {
                    lyricsArmed = false
                    npPage = "artwork"
                } else {
                    val next = onQueueButtonTap(npPage, lyricsArmed, hasUsableLyrics)
                    npPage = next.page
                    lyricsArmed = next.lyricsArmed
                }
            }
            BackAction.CLOSE_NOW_PLAYING -> nowPlayingOpen = false
            BackAction.CLOSE_ONLINE_PLAYLIST -> viewModel.closeOnlinePlaylist()
            BackAction.CLOSE_LOCAL_PLAYLIST -> viewModel.closeLocalPlaylist()
            BackAction.CLOSE_ARTIST_PAGE -> viewModel.closeArtistPage()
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
    val navItems = remember { mochyNavItems() }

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
                .onSizeChanged { rootSizePx = it }
                .onGloballyPositioned { rootOriginInRoot = it.positionInRoot() },
        ) {
            // Shared draw-phase OKLab Voronoi mosaic backdrop.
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

            // Share a single homeReveal alpha layer between Home and MochyBottomDock so translucent
            // MiniPlayer glass never exposes brighter scrolled text ("Song mixes") during fade.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        if (isHomeDrawn) drawContent()
                    }
                    .graphicsLayer {
                        alpha = ((0.58f - heroProgressState.value) / 0.58f).coerceIn(0f, 1f)
                    },
            ) {
                // Keep main content shell mounted (preserves Home state & prevents Liked Music heart card reload blink).
                val isFullBleedArtist = state.artistStack.isNotEmpty && state.openPlaylist == null && state.openLocalPlaylist == null
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val r = ((0.58f - heroProgressState.value) / 0.58f).coerceIn(0f, 1f)
                            val s = 0.97f + 0.03f * r
                            scaleX = s
                            scaleY = s
                        }
                        .then(if (isFullBleedArtist) Modifier else Modifier.statusBarsPadding()),
                ) {
                    if (state.openPlaylist == null && state.openLocalPlaylist == null && !isFullBleedArtist) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_header_brand_logo),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            AnimatedContent(
                                targetState = activeTab,
                                transitionSpec = {
                                    fadeIn(tween(115, delayMillis = 70, easing = HeroEase))
                                        .togetherWith(fadeOut(tween(70, easing = HeroEase)))
                                        .using(SizeTransform(clip = true))
                                },
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier.weight(1f).clipToBounds(),
                                label = "mainHeaderTitle",
                            ) { tab ->
                                Text(
                                    text = when (tab) {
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
                                )
                            }
                            AnimatedContent(
                                targetState = activeTab,
                                transitionSpec = {
                                    fadeIn(tween(115, delayMillis = 70, easing = HeroEase))
                                        .togetherWith(fadeOut(tween(70, easing = HeroEase)))
                                        .using(SizeTransform(clip = false))
                                },
                                contentAlignment = Alignment.CenterEnd,
                                label = "mainHeaderAction",
                            ) { tab ->
                                when (tab) {
                                    0 -> com.mochy.android.ui.components.HomeAccountAvatarButton(
                                        avatarUrl = state.ytAccountAvatarUrl,
                                        displayName = state.ytAccountName,
                                        signedIn = state.ytSignedIn,
                                        onClick = { showAccountPopover = true },
                                    )
                                    2 -> IconButton(onClick = { showCreatePlaylist = true }) {
                                        Icon(painterResource(R.drawable.ic_plus), contentDescription = "New Playlist", tint = Color.White, modifier = Modifier.size(22.dp))
                                    }
                                    3 -> {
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
                                    else -> Spacer(Modifier.width(1.dp))
                                }
                            }
                        }
                    }

                    val hasMini = state.currentTrack != null
                    val bottomContentPad = if (hasMini) 196.dp else 112.dp
                    val detailKey = when {
                        state.openPlaylist != null -> "pl_online_${state.openPlaylist.playlistId}"
                        state.openLocalPlaylist != null -> "pl_local_${state.openLocalPlaylist.id}"
                        state.artistStack.isNotEmpty -> "artist_${state.artistStack.current?.browseId.orEmpty()}_${state.artistStack.current?.name.orEmpty()}"
                        else -> null
                    }
                    // Keep visited top-level tabs warm & mounted so warm switches (Home <-> Settings, etc.)
                    // skip full LazyColumn/Slider/Card teardown and re-inflation completely!
                    Box(modifier = Modifier.weight(1f)) {
                        for (tabIdx in visitedTabs) {
                            key(tabIdx) {
                            val tabVisible = detailKey == null && activeTab == tabIdx
                            val tabAlphaState = animateFloatAsState(
                                targetValue = if (tabVisible) 1f else 0f,
                                animationSpec = tween(
                                    durationMillis = if (tabVisible) 115 else 70,
                                    delayMillis = if (tabVisible) 70 else 0,
                                    easing = HeroEase,
                                ),
                                label = "tabAlpha_$tabIdx",
                            )
                            val tabDrawn by remember(tabAlphaState) {
                                derivedStateOf { tabAlphaState.value > 0.005f }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(if (tabVisible) 1f else 0f)
                                    .drawWithContent {
                                        if (tabDrawn) drawContent()
                                    }
                                    .graphicsLayer { alpha = tabAlphaState.value }
                                    .then(
                                        if (!tabVisible) {
                                            Modifier.pointerInput(tabIdx) {
                                                awaitPointerEventScope {
                                                    while (true) {
                                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                                        event.changes.forEach { it.consume() }
                                                    }
                                                }
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            ) {
                                when (tabIdx) {
                                    0 -> HomeScreen(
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
                                    )
                                    1 -> SearchScreen(
                                        state = state,
                                        filteredLocal = filteredLocal,
                                        bottomPad = bottomContentPad,
                                        onQueryChange = {
                                            viewModel.setSearchQuery(it)
                                            viewModel.searchYouTube(it)
                                        },
                                        onClearRecents = viewModel::clearRecentSearches,
                                        onRemoveRecent = viewModel::removeRecentSearch,
                                        onTapRecent = { entry ->
                                            when (entry.entityType) {
                                                "song", "video" -> {
                                                    val track = entry.toTrackOrNull()
                                                    if (track != null) {
                                                        viewModel.recordRecentTrack(track, isVideo = entry.entityType == "video")
                                                        viewModel.playTracks(listOf(track), 0)
                                                        nowPlayingOpen = true
                                                    } else {
                                                        viewModel.setSearchQuery(entry.displayTitle)
                                                        viewModel.searchYouTube(entry.displayTitle)
                                                    }
                                                }
                                                "artist" -> {
                                                    val a = ArtistSummary(browseId = entry.browseId, name = entry.displayTitle, thumbnailUrl = entry.artUrl)
                                                    viewModel.recordRecentArtist(a)
                                                    viewModel.openArtist(entry.browseId, entry.displayTitle, entry.artUrl)
                                                }
                                                "album" -> {
                                                    val artistGuess = entry.subtitle.split("•")
                                                        .map { it.trim() }
                                                        .firstOrNull {
                                                            it.isNotEmpty() &&
                                                                !it.equals("Album", ignoreCase = true) &&
                                                                !it.equals("Single", ignoreCase = true) &&
                                                                !it.equals("EP", ignoreCase = true) &&
                                                                !Regex("""^(19|20)\d{2}$""").matches(it)
                                                        }.orEmpty()
                                                    viewModel.recordRecentAlbum(ArtistRelease(browseId = entry.browseId, title = entry.displayTitle, subtitle = entry.subtitle, thumbnailUrl = entry.artUrl))
                                                    viewModel.openOnlinePlaylist(
                                                        OnlinePlaylist(playlistId = entry.browseId, title = entry.displayTitle, subtitle = entry.subtitle, artUrl = entry.artUrl),
                                                        fallbackArtistName = artistGuess,
                                                    )
                                                }
                                                "playlist" -> {
                                                    val pl = OnlinePlaylist(playlistId = entry.browseId, title = entry.displayTitle, subtitle = entry.subtitle, artUrl = entry.artUrl)
                                                    viewModel.recordRecentPlaylist(pl)
                                                    viewModel.openOnlinePlaylist(pl)
                                                }
                                                else -> {
                                                    viewModel.setSearchQuery(entry.query)
                                                    viewModel.searchYouTube(entry.query)
                                                }
                                            }
                                        },
                                        onPlayTrack = { list, idx ->
                                            list.getOrNull(idx)?.let { viewModel.recordRecentTrack(it, isVideo = it.preferVideo) }
                                            viewModel.playTracks(list, idx)
                                            nowPlayingOpen = true
                                        },
                                        onMore = { contextSheetTrack = it },
                                        onOpenArtist = { a ->
                                            viewModel.recordRecentArtist(a)
                                            viewModel.openArtist(a.browseId, a.name, a.thumbnailUrl)
                                        },
                                        onSelectCategory = viewModel::selectSearchCategory,
                                        onRetryCategory = viewModel::retrySearchCategory,
                                        onOpenAlbum = { rel ->
                                            viewModel.recordRecentAlbum(rel)
                                            val artistGuess = rel.subtitle.split("•")
                                                .map { it.trim() }
                                                .firstOrNull {
                                                    it.isNotEmpty() &&
                                                        !it.equals("Album", ignoreCase = true) &&
                                                        !it.equals("Single", ignoreCase = true) &&
                                                        !it.equals("EP", ignoreCase = true) &&
                                                        !Regex("""^(19|20)\d{2}$""").matches(it)
                                                }.orEmpty()
                                            viewModel.openOnlinePlaylist(
                                                OnlinePlaylist(
                                                    playlistId = rel.browseId,
                                                    title = rel.title,
                                                    subtitle = rel.subtitle,
                                                    artUrl = rel.thumbnailUrl,
                                                ),
                                                fallbackArtistName = artistGuess,
                                            )
                                        },
                                        onOpenPlaylist = { pl ->
                                            viewModel.recordRecentPlaylist(pl)
                                            viewModel.openOnlinePlaylist(pl)
                                        },
                                        onSelectLosslessMode = viewModel::setLosslessSearchMode,
                                        onPlayLossless = { list, idx ->
                                            viewModel.playArchiveOrLosslessTrack(list, idx)
                                            nowPlayingOpen = true
                                        },
                                    )
                                    2 -> LibraryScreen(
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
                                        onOpenArtist = { a -> viewModel.openArtist(a.browseId, a.name, a.thumbnailUrl) },
                                        onPlayTracks = { list, idx ->
                                            viewModel.playTracks(list, idx)
                                            nowPlayingOpen = true
                                        },
                                        onMore = { contextSheetTrack = it },
                                    )
                                    3 -> QueueContentPanel(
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
                                        onPlayPlayedHistoryIndex = viewModel::jumpToPlayedHistoryIndex,
                                        onMoreTrack = { contextSheetTrack = it },
                                    )
                                    else -> SettingsScreen(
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
                                        onUpdateLosslessSettings = viewModel::updateLosslessSettings,
                                        onSaveSubsonicConfig = viewModel::saveSubsonicConfig,
                                        onTestSubsonicConfig = viewModel::testSubsonicConfig,
                                        onClearSubsonicConfig = viewModel::clearSubsonicConfig,
                                    )
                                }
                            }
                            }
                        }

                        AnimatedContent(
                            targetState = detailKey,
                            transitionSpec = {
                                fadeIn(tween(150, delayMillis = 40, easing = HeroEase))
                                    .togetherWith(fadeOut(tween(90, easing = HeroEase)))
                            },
                            modifier = Modifier.fillMaxSize().zIndex(2f),
                            label = "detailOverlayTransition",
                        ) { targetKey ->
                            when {
                                targetKey == null -> Unit
                                targetKey.startsWith("pl_online_") && state.openPlaylist != null -> {
                                    val albumPage = state.openAlbumPage
                                    PlaylistDetailView(
                                        title = albumPage?.title?.ifBlank { state.openPlaylist.title } ?: state.openPlaylist.title,
                                        subtitle = if (albumPage?.isAlbum == true) {
                                            listOf(albumPage.year, "${state.openPlaylistTracks.size} tracks")
                                                .filter { it.isNotBlank() }
                                                .joinToString(" • ")
                                        } else {
                                            "${state.openPlaylistTracks.size} tracks"
                                        },
                                        tracks = state.openPlaylistTracks,
                                        loading = state.openPlaylistLoading,
                                        currentTrackId = state.currentTrack?.id,
                                        bottomPad = bottomContentPad,
                                        albumPage = albumPage?.takeIf { it.isAlbum },
                                        onOpenArtist = {
                                            val artistName = albumPage?.artistName.orEmpty()
                                            val artistId = albumPage?.artistBrowseId.orEmpty()
                                            if (artistId.isNotBlank() || artistName.isNotBlank()) {
                                                viewModel.openArtist(artistId, artistName, albumPage?.artworkUrl.orEmpty())
                                            }
                                        },
                                        onShuffle = {
                                            if (state.openPlaylistTracks.isNotEmpty()) {
                                                viewModel.playTracks(state.openPlaylistTracks.shuffled(), 0)
                                                nowPlayingOpen = true
                                            }
                                        },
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
                                targetKey.startsWith("artist_") && state.artistStack.isNotEmpty -> {
                                    val navEntry = state.artistStack.current
                                    val activePage = state.artistPage
                                    val followed = activePage?.browseId?.let { it in state.followedArtistIds } == true
                                    ArtistPageScreen(
                                        artistPage = activePage,
                                        fallbackName = navEntry?.name.orEmpty(),
                                        fallbackArtUrl = navEntry?.artUrl.orEmpty(),
                                        loading = state.artistLoading,
                                        errorMessage = state.artistError,
                                        isFollowed = followed,
                                        currentTrackId = state.currentTrack?.id,
                                        bottomPad = bottomContentPad,
                                        onBack = viewModel::closeArtistPage,
                                        onRetry = viewModel::retryArtistPage,
                                        onPlayTopSongs = { idx ->
                                            viewModel.playArtistTopSongs(idx)
                                            nowPlayingOpen = true
                                        },
                                        onShuffle = {
                                            viewModel.shuffleArtist()
                                            nowPlayingOpen = true
                                        },
                                        onStartRadio = {
                                            viewModel.startArtistRadio()
                                            nowPlayingOpen = true
                                        },
                                        onToggleFollow = {
                                            activePage?.let { p ->
                                                viewModel.toggleFollowArtist(
                                                    FollowedArtist(
                                                        browseId = p.browseId,
                                                        name = p.name,
                                                        thumbnailUrl = p.thumbnailUrl,
                                                        subscribers = p.subscribers,
                                                    ),
                                                )
                                            }
                                        },
                                        onMoreTrack = { contextSheetTrack = it },
                                        onOpenRelease = viewModel::openAlbumRelease,
                                        onOpenVideo = { vid ->
                                            viewModel.playVideoRelease(vid)
                                            nowPlayingOpen = true
                                        },
                                        onOpenPlaylist = viewModel::openOnlinePlaylist,
                                        onOpenRelatedArtist = { rel ->
                                            viewModel.openArtist(rel.browseId, rel.name, rel.thumbnailUrl)
                                        },
                                    )
                                }
                            }
                        }
                    }
            }

                // Keep bottom dock mounted so miniArtRect stays fresh; alpha is owned by the shared homeReveal Box above.
                MochyBottomDock(
                    state = state,
                    positionMsFlow = positionMsFlow,
                    navItems = navItems,
                    activeTab = activeTab,
                    homeReveal = 1f,
                    hideThumbForHero = hideThumbForHero,
                    onArtPositioned = { miniArtRect = it.relativeTo(rootOriginInRoot) },
                    onOpenNowPlaying = {
                        closeStartRect = null
                        nowPlayingOpen = true
                    },
                    onPlayPause = viewModel::playPause,
                    onNext = viewModel::next,
                    onPrevious = viewModel::previous,
                    onOpenQueue = {
                        closeStartRect = null
                        npPage = "queue"
                        nowPlayingOpen = true
                    },
                    onQualityClick = { qualityDialogOpen = true },
                    onSelectTab = {
                        activeTab = it
                        viewModel.closeOnlinePlaylist()
                        viewModel.closeLocalPlaylist()
                        viewModel.clearArtistStack()
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            // Dismissible Liquid Glass error toast (docked strictly above Lyrics/Queue inside NowPlayingScreen when morphed).
            if (!nowPlayingOpen || npPage == "artwork") {
                MochyErrorToast(
                    errorText = state.statusError,
                    nowPlayingOpen = nowPlayingOpen,
                    onDismiss = viewModel::dismissError,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }

            // Block any unconsumed touches from bleeding through to Home or MochyBottomDock while Now Playing is open.
            if (isHomePointerBlocked) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }

            // Compute resting target rects before NowPlayingScreen so swipe-down close can snapshot exact visual release rect.
            val density = LocalDensity.current
            val padXPx = with(density) { NowPlayingPagePadX.toPx() }
            val statusBarTopPx = with(density) { WindowInsets.statusBars.getTop(density).toFloat() }
            val navBarBottomPx = with(density) { WindowInsets.navigationBars.getBottom(density).toFloat() }
            val compactSizePx = with(density) { 58.dp.toPx() }
            val compactTopPx = statusBarTopPx + with(density) { 10.dp.toPx() }
            val fallbackControlsReservePx = if (lastControlsHeightPx > 0) {
                (lastControlsHeightPx - with(density) { 56.dp.toPx() }).coerceAtLeast(0f)
            } else {
                with(density) { (235.dp - 56.dp).toPx() } + navBarBottomPx
            }
            val titleRowEstPx = with(density) { 64.dp.toPx() }
            val fallbackNpRect = if (rootSizePx.width > 0 && rootSizePx.height > 0) {
                val maxCardW = (rootSizePx.width - 2f * padXPx).coerceAtLeast(120f)
                val availH = (rootSizePx.height - statusBarTopPx - fallbackControlsReservePx - titleRowEstPx).coerceAtLeast(maxCardW)
                val stageCenterY = statusBarTopPx + availH * 0.5f
                val cardSize = minOf(maxCardW, (availH - with(density) { 20.dp.toPx() }).coerceAtLeast(160f))
                val left = (rootSizePx.width - cardSize) * 0.5f
                Rect(left, (stageCenterY - cardSize * 0.5f).coerceAtLeast(statusBarTopPx), left + cardSize, (stageCenterY + cardSize * 0.5f).coerceAtLeast(statusBarTopPx + 120f))
            } else {
                null
            }
            val fallbackCompactRect = if (rootSizePx.width > 0 && rootSizePx.height > 0) {
                Rect(padXPx, compactTopPx, padXPx + compactSizePx, compactTopPx + compactSizePx)
            } else {
                null
            }
            // Match the rendered resting artwork scale (0.95x when paused in Artwork mode) for open, Back close, and drag close.
            val restingNpArtScale = if (npPage == "artwork" && !state.isPlaying) 0.95f else 1.0f
            val safeNpDst = npArtRect?.takeIf { !it.isEmpty && rootSizePx.height > 0 && it.top < rootSizePx.height * 0.45f } ?: fallbackNpRect
            val safeNpVisualDst = safeNpDst?.scaleCentered(restingNpArtScale)
            val safeCompactDst = compactArtRect?.takeIf { !it.isEmpty && rootSizePx.height > 0 && it.top < rootSizePx.height * 0.25f } ?: fallbackCompactRect
            val baseDst = if (npPage == "artwork") safeNpVisualDst else safeCompactDst

            // Full-screen Now Playing overlay synced to heroProgress
            val currentTrack = state.currentTrack
            if (isNowPlayingMounted && currentTrack != null) {
                val isLiked = state.likedKeys.contains(MochyDatabase.trackKey(currentTrack))
                HeroProgressBridge(heroProgressState) { heroProgress ->
                NowPlayingScreen(
                    track = currentTrack,
                    state = state,
                    positionMsFlow = positionMsFlow,
                    activePage = npPage,
                    lyricsArmed = lyricsArmed,
                    heroProgress = heroProgress,
                    heroFlyActive = heroFlyActive,
                    isLiked = isLiked,
                    initialControlsHeightPx = lastControlsHeightPx,
                    onControlsHeightChanged = { h ->
                        if (h > 0) lastControlsHeightPx = h
                    },
                    onArtPositioned = { rect ->
                        val local = rect.relativeTo(rootOriginInRoot)
                        if (!local.isEmpty && (rootSizePx.height == 0 || local.top < rootSizePx.height * 0.45f)) {
                            npArtRect = local
                        }
                    },
                    onCompactArtPositioned = { rect ->
                        val local = rect.relativeTo(rootOriginInRoot)
                        if (!local.isEmpty && (rootSizePx.height == 0 || local.top < rootSizePx.height * 0.25f)) {
                            compactArtRect = local
                        }
                    },
                    onPageChange = { target ->
                        if (npPage == "lyrics" && target == "artwork") {
                            lyricsArmed = false
                        }
                        npPage = target
                    },
                    onLyricsTap = {
                        val next = onLyricsButtonTap(
                            currentPage = npPage,
                            lyricsArmed = lyricsArmed,
                            hasUsableLyrics = hasUsableLyrics,
                            isLoading = state.lyricsLoading,
                        )
                        npPage = next.page
                        lyricsArmed = next.lyricsArmed
                    },
                    onQueueTap = {
                        val next = onQueueButtonTap(
                            currentPage = npPage,
                            lyricsArmed = lyricsArmed,
                            hasUsableLyrics = hasUsableLyrics,
                        )
                        npPage = next.page
                        lyricsArmed = next.lyricsArmed
                    },
                    onClose = {
                        closeStartRect = null
                        npDragOffsetYState.floatValue = 0f
                        nowPlayingOpen = false
                    },
                    onCloseFromDrag = { visualOffsetY ->
                        val startBase = if (npPage == "artwork") safeNpDst else safeCompactDst
                        closeStartRect = startBase?.translate(0f, visualOffsetY)
                        npDragOffsetYState.floatValue = 0f
                        nowPlayingOpen = false
                    },
                    onDragOffsetChanged = { dragY ->
                        npDragOffsetYState.floatValue = dragY
                    },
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
                    onToggleLike = { viewModel.toggleLike(currentTrack) },
                    onOpenMenu = { contextSheetTrack = currentTrack },
                    onOpenQualityDialog = { qualityDialogOpen = true },
                    onRefetchLyrics = viewModel::refetchLyrics,
                    onPlayQueueIndex = { idx -> viewModel.playTracks(state.queue, idx) },
                    onRemoveQueueIndex = viewModel::removeFromQueue,
                    onMoveQueueItem = viewModel::moveQueueItem,
                    onPlayAutomixIndex = viewModel::playAutomixIndex,
                    onPlayPlayedHistoryIndex = viewModel::jumpToPlayedHistoryIndex,
                    onMoreTrack = { contextSheetTrack = it },
                    onArtistClick = {
                        VideoPlaybackBridge.setFullscreen(false)
                        nowPlayingOpen = false
                        viewModel.openArtist(currentTrack.artistBrowseId, currentTrack.artist, currentTrack.artUrl)
                    },
                    onArtistNameClick = { artistName ->
                        VideoPlaybackBridge.setFullscreen(false)
                        nowPlayingOpen = false
                        val isPrimary = currentTrack.artist.trim().startsWith(artistName.trim(), ignoreCase = true)
                        if (isPrimary && currentTrack.artistBrowseId.isNotEmpty()) {
                            viewModel.openArtist(currentTrack.artistBrowseId, artistName, currentTrack.artUrl)
                        } else {
                            viewModel.openArtistByName(artistName, currentTrack.artUrl)
                        }
                    },
                    onAlbumClick = {
                        VideoPlaybackBridge.setFullscreen(false)
                        nowPlayingOpen = false
                        viewModel.openAlbumByTrack(currentTrack)
                    },
                    videoState = videoState,
                    isVideoQualitySheetOpen = videoQualitySheetOpen,
                    onOpenFullscreenVideo = { VideoPlaybackBridge.setFullscreen(true) },
                    onOpenVideoQualitySheet = { videoQualitySheetOpen = true },
                    errorText = state.statusError,
                    onDismissError = viewModel::dismissError,
                )
                }
            }

            // Shared-element flying hero cover overlay across Artwork, Lyrics, and Queue (matches Desktop Main.qml:636-654).
            // During swipe-down close, flies from closeStartRect (actual release screen rect) straight to miniArtRect.
            // Both endpoints are normalized to centered squares and scaled uniformly (scaleX == scaleY) from a single p.
            val src = safeSrcRect
            val dst = if (!nowPlayingOpen && closeStartRect != null) closeStartRect else baseDst
            val heroArt = state.artwork
            val isLiveVideoPersistent = currentTrack?.preferVideo == true && videoState.isVideoActive && !videoState.isFullscreen
            val suppressStaticHeroCover = isLiveVideoPersistent && videoState.videoWidth > 0 && videoState.videoHeight > 0
            if (!suppressStaticHeroCover && useHeroCoverFlight && baseDst != null && dst != null) {
                val baseSq = baseDst.toCenteredSquare()
                val srcSq = src.toCenteredSquare()
                val dstSq = dst.toCenteredSquare()
                val layoutSize = baseSq.width.coerceAtLeast(1f)
                val srcCornerPx = with(density) { 12.dp.toPx() }
                val dstCornerPx = with(density) { (if (npPage == "artwork") 14.dp * restingNpArtScale else 11.dp).toPx() }
                // Fixed square layout anchored at TopStart with deferred uniform graphicsLayer transform.
                Image(
                    bitmap = heroArt.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .requiredSize(with(density) { layoutSize.toDp() })
                        .graphicsLayer {
                            val p = heroProgressState.value
                            val curL = lerpFloat(srcSq.left, dstSq.left, p)
                            val curT = lerpFloat(srcSq.top, dstSq.top, p)
                            val curSize = lerpFloat(srcSq.width, dstSq.width, p).coerceAtLeast(1f)
                            val s = (curSize / layoutSize).coerceAtLeast(0.01f)
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = curL
                            translationY = curT
                            scaleX = s
                            scaleY = s
                            shape = RoundedCornerShape(lerpFloat(srcCornerPx, dstCornerPx, p) / s)
                            clip = true
                            alpha = if (useHeroCoverFlight && p in 0.005f..0.9999f) 1f else 0f
                        }
                        .drawWithContent {
                            if (heroFlyActive) drawContent()
                        },
                )
            }

            // Single persistent morphing TextureView across Artwork, Lyrics, Queue & MiniPlayer.
            // Keeps one ExoPlayer surface bound continuously (zero rebind churn, zero black flash, zero static cover flash).
            if (isLiveVideoPersistent && safeSrcRect != null && dst != null) {
                var persistentVideoView by remember { mutableStateOf<android.view.TextureView?>(null) }
                var persistentOwnerToken by remember { mutableIntStateOf(0) }
                val srcCornerPx = with(density) { 12.dp.toPx() }
                val dstCornerPx = with(density) { (if (npPage == "artwork") 14.dp else 11.dp).toPx() }
                val t = heroProgressState.value.coerceIn(0f, 1f)
                val subT = npSubPageProgressState.value.coerceIn(0f, 1f)
                val liveDragY = if (nowPlayingOpen) npDragOffsetYState.floatValue else 0f
                val npRect = safeNpDst ?: dst
                val cmpRect = safeCompactDst ?: dst
                val npCornerPx = with(density) { 14.dp.toPx() }
                val cmpCornerPx = with(density) { 8.dp.toPx() }
                val restingL = lerpFloat(npRect.left, cmpRect.left, subT)
                val restingT = lerpFloat(npRect.top, cmpRect.top, subT) + liveDragY
                val restingW = lerpFloat(npRect.width, cmpRect.width, subT)
                val restingH = lerpFloat(npRect.height, cmpRect.height, subT)
                val restingCornerPx = lerpFloat(npCornerPx, cmpCornerPx, subT)
                val targetL = if (!nowPlayingOpen && closeStartRect != null) closeStartRect!!.left else restingL
                val targetT = if (!nowPlayingOpen && closeStartRect != null) closeStartRect!!.top else restingT
                val targetW = if (!nowPlayingOpen && closeStartRect != null) closeStartRect!!.width else restingW
                val targetH = if (!nowPlayingOpen && closeStartRect != null) closeStartRect!!.height else restingH
                val targetCornerPx = if (!nowPlayingOpen && closeStartRect != null) {
                    if (npPage == "artwork") npCornerPx else cmpCornerPx
                } else restingCornerPx
                val curL = lerpFloat(safeSrcRect.left, targetL, t)
                val curT = lerpFloat(safeSrcRect.top, targetT, t)
                val curW = lerpFloat(safeSrcRect.width, targetW, t).coerceAtLeast(1f)
                val curH = lerpFloat(safeSrcRect.height, targetH, t).coerceAtLeast(1f)
                val curCornerPx = lerpFloat(with(density) { 8.dp.toPx() }, targetCornerPx, t)
                val curCornerDp = with(density) { curCornerPx.toDp() }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .graphicsLayer {
                            translationX = curL
                            translationY = curT
                            shape = RoundedCornerShape(curCornerDp)
                            clip = true
                        }
                        .size(
                            width = with(density) { curW.toDp() },
                            height = with(density) { curH.toDp() },
                        ),
                ) {
                    AndroidView(
                        factory = { ctx ->
                            android.view.TextureView(ctx).apply {
                                isClickable = false
                                isFocusable = false
                                isFocusableInTouchMode = false
                                clipToOutline = true
                                outlineProvider = object : android.view.ViewOutlineProvider() {
                                    override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                                        val r = (tag as? Float) ?: curCornerPx
                                        outline.setRoundRect(0, 0, view.width, view.height, r.coerceAtLeast(0f))
                                    }
                                }
                                tag = curCornerPx
                                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                    val tv = v as android.view.TextureView
                                    val vw = videoState.videoWidth.toFloat()
                                    val vh = videoState.videoHeight.toFloat()
                                    val viewW = tv.width.toFloat()
                                    val viewH = tv.height.toFloat()
                                    if (vw > 0f && vh > 0f && viewW > 0f && viewH > 0f) {
                                        val videoRatio = vw / vh
                                        val viewRatio = viewW / viewH
                                        val sx = if (videoRatio > viewRatio) videoRatio / viewRatio else 1f
                                        val sy = if (videoRatio > viewRatio) 1f else viewRatio / videoRatio
                                        val m = android.graphics.Matrix()
                                        m.setScale(sx, sy, viewW * 0.5f, viewH * 0.5f)
                                        tv.setTransform(m)
                                    }
                                    tv.invalidateOutline()
                                }
                                persistentVideoView = this
                                persistentOwnerToken = VideoPlaybackBridge.attachTextureView(this)
                            }
                        },
                        update = { tv ->
                            tv.isClickable = false
                            tv.isFocusable = false
                            tv.isFocusableInTouchMode = false
                            if (persistentVideoView !== tv) {
                                persistentVideoView = tv
                                persistentOwnerToken = VideoPlaybackBridge.attachTextureView(tv)
                            }
                            if ((tv.tag as? Float) != curCornerPx) {
                                tv.tag = curCornerPx
                                tv.invalidateOutline()
                            }
                            val vw = videoState.videoWidth.toFloat()
                            val vh = videoState.videoHeight.toFloat()
                            val viewW = tv.width.toFloat()
                            val viewH = tv.height.toFloat()
                            if (vw > 0f && vh > 0f && viewW > 0f && viewH > 0f) {
                                val videoRatio = vw / vh
                                val viewRatio = viewW / viewH
                                val sx = if (videoRatio > viewRatio) videoRatio / viewRatio else 1f
                                val sy = if (videoRatio > viewRatio) 1f else viewRatio / videoRatio
                                val matrix = android.graphics.Matrix()
                                matrix.setScale(sx, sy, viewW * 0.5f, viewH * 0.5f)
                                tv.setTransform(matrix)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Inline video controls rendered strictly ABOVE the persistent root TextureView
                    // (below modal sheets like VideoQualitySheet / TrackSheets and FullscreenVideoOverlay).
                    if (nowPlayingOpen && npPage == "artwork" && subT < 0.04f && t > 0.94f && kotlin.math.abs(liveDragY) < 4f && !videoState.isFullscreen) {
                        com.mochy.android.ui.components.VideoQualityPill(
                            label = com.mochy.android.playback.VideoSurfaceOwnership.formatPillLabel(
                                isAuto = videoState.isAutoQuality,
                                selectedHeight = videoState.selectedQualityHeight,
                                activeHeight = videoState.videoHeight,
                                fallbackLabel = videoState.resolutionLabel,
                                isSwitching = videoState.isSwitchingQuality,
                                switchingTargetLabel = videoState.switchingTargetLabel,
                            ),
                            isSwitching = videoState.isSwitchingQuality,
                            enabled = true,
                            onClick = { videoQualitySheetOpen = true },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp),
                        )
                        // Redesigned modern bottom-right 4-corner outward bracket fullscreen button.
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(44.dp)
                                .clickable(onClick = { VideoPlaybackBridge.setFullscreen(true) }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.48f))
                                    .border(0.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                androidx.compose.foundation.Canvas(modifier = Modifier.size(16.dp)) {
                                    val stroke = 1.75.dp.toPx()
                                    val arm = size.minDimension * 0.30f
                                    val w = size.width
                                    val h = size.height
                                    val cap = androidx.compose.ui.graphics.StrokeCap.Round
                                    val c = Color(0xF2FFFFFF)
                                    // Top-left bracket
                                    drawLine(c, Offset(0f, arm), Offset(0f, 0f), stroke, cap)
                                    drawLine(c, Offset(0f, 0f), Offset(arm, 0f), stroke, cap)
                                    // Top-right bracket
                                    drawLine(c, Offset(w - arm, 0f), Offset(w, 0f), stroke, cap)
                                    drawLine(c, Offset(w, 0f), Offset(w, arm), stroke, cap)
                                    // Bottom-left bracket
                                    drawLine(c, Offset(0f, h - arm), Offset(0f, h), stroke, cap)
                                    drawLine(c, Offset(0f, h), Offset(arm, h), stroke, cap)
                                    // Bottom-right bracket
                                    drawLine(c, Offset(w - arm, h), Offset(w, h), stroke, cap)
                                    drawLine(c, Offset(w, h), Offset(w, h - arm), stroke, cap)
                                }
                            }
                        }
                    }
                }
                androidx.compose.runtime.DisposableEffect(Unit) {
                    onDispose {
                        val tv = persistentVideoView
                        val tok = persistentOwnerToken
                        if (tv != null && tok != 0) {
                            VideoPlaybackBridge.detachTextureView(tv, tok)
                        }
                        persistentVideoView = null
                        persistentOwnerToken = 0
                    }
                }
            }

            // Crisp opaque single-image fullscreen layer (no scale double-image bleed-through).
            AnimatedVisibility(
                visible = videoState.isFullscreen && videoState.isVideoActive,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(140)),
            ) {
                val fsTrack = state.currentTrack
                FullscreenVideoOverlay(
                    trackTitle = fsTrack?.title.orEmpty(),
                    trackArtist = fsTrack?.artist.orEmpty(),
                    artwork = state.artwork,
                    videoState = videoState,
                    qualityOptions = videoQualityOptions,
                    showPauseIcon = state.isPlayIntended || state.isPlaying,
                    isBuffering = state.isResolvingStream || videoState.isBuffering,
                    durationMs = state.durationMs,
                    positionMsFlow = positionMsFlow,
                    onClose = { VideoPlaybackBridge.setFullscreen(false) },
                    onPlayPause = viewModel::playPause,
                    onSeek = viewModel::seekTo,
                    onToggleMute = { VideoPlaybackBridge.toggleMute() },
                    onSelectQuality = viewModel::selectVideoQuality,
                )
            }

            VideoQualitySheet(
                visible = videoQualitySheetOpen && videoState.isVideoActive && !videoState.isFullscreen,
                options = videoQualityOptions,
                isAutoSelected = videoState.isAutoQuality,
                selectedHeight = videoState.selectedQualityHeight,
                activeResolutionLabel = com.mochy.android.playback.VideoSurfaceOwnership.resolveAutoSheetLabel(
                    activeHeight = videoState.videoHeight,
                    fallbackLabel = videoState.resolutionLabel,
                ),
                onSelect = viewModel::selectVideoQuality,
                onDismiss = { videoQualitySheetOpen = false },
            )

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
                    onGoToArtist = {
                        nowPlayingOpen = false
                        viewModel.openArtist(target.artistBrowseId, target.artist, target.artUrl)
                    },
                    onGoToAlbum = {
                        nowPlayingOpen = false
                        viewModel.openAlbumByTrack(target)
                    },
                )
            }

            if (showCreatePlaylist) {
                CreatePlaylistDialog(
                    onDismiss = { showCreatePlaylist = false },
                    onCreate = viewModel::createLocalPlaylist,
                )
            }

            com.mochy.android.ui.components.SwitchAccountPopoverOverlay(
                visible = showAccountPopover,
                signedIn = state.ytSignedIn,
                accountName = state.ytAccountName,
                accountHandle = state.ytAccountHandle,
                accountAvatarUrl = state.ytAccountAvatarUrl,
                accounts = state.ytAccounts,
                selectedAccountIndex = state.ytAccounts.indexOfFirst { it.isSelected }.coerceAtLeast(0),
                onDismiss = { showAccountPopover = false },
                onSelectAccount = viewModel::selectAccountProfile,
                onAddAccount = { showWebLogin = true },
                onManageAccounts = {
                    activeTab = 4
                },
                onOpenSettings = {
                    activeTab = 4
                },
            )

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
    val visibleShelves = remember(state.ytHomeShelves) {
        state.ytHomeShelves.filterNot { it.title.contains("radio", ignoreCase = true) }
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
                    items(MOOD_CHIPS, key = { it }) { mood ->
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

            itemsIndexed(visibleShelves, key = { i, s -> "shelf_${s.title}_$i" }) { _, shelf ->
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
    onTapRecent: (RecentSearchEntry) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onMore: (Track) -> Unit,
    onOpenArtist: (ArtistSummary) -> Unit = {},
    onSelectCategory: (SearchCategory) -> Unit = {},
    onRetryCategory: () -> Unit = {},
    onOpenAlbum: (ArtistRelease) -> Unit = {},
    onOpenPlaylist: (OnlinePlaylist) -> Unit = {},
    onSelectLosslessMode: (String) -> Unit = {},
    onPlayLossless: (List<Track>, Int) -> Unit = { _, _ -> },
) {
    val resultsListState = rememberLazyListState()
    LaunchedEffect(state.selectedSearchCategory, state.searchQuery) {
        resultsListState.scrollToItem(0)
    }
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
                focusedContainerColor = Color(0x55101012),
                unfocusedContainerColor = Color(0x3D101012),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(10.dp))

        if (state.searchQuery.trim().isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(SearchCategory.entries, key = { it.name }) { cat ->
                    val active = state.losslessSearchMode == "youtube" && state.selectedSearchCategory == cat
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Color.White else Color(0x40101012))
                            .border(
                                width = 1.dp,
                                color = if (active) Color.White else Color.White.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(50),
                            )
                            .clickable {
                                if (state.losslessSearchMode != "youtube") onSelectLosslessMode("youtube")
                                onSelectCategory(cat)
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = cat.label,
                            color = if (active) Color(0xFF0C0D12) else Color.White.copy(alpha = 0.88f),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
                if (state.losslessSettings.internetArchiveEnabled) {
                    item(key = "lossless_archive") {
                        val active = state.losslessSearchMode == "archive"
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color.White else Color(0x40101012))
                                .border(
                                    width = 1.dp,
                                    color = if (active) Color.White else Color.White.copy(alpha = 0.28f),
                                    shape = RoundedCornerShape(50),
                                )
                                .clickable { onSelectLosslessMode("archive") }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Archive FLAC",
                                color = if (active) Color(0xFF0C0D12) else Color.White.copy(alpha = 0.92f),
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (state.losslessSettings.subsonic.isConfigured) {
                    item(key = "lossless_subsonic") {
                        val active = state.losslessSearchMode == "subsonic"
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color.White else Color(0x40101012))
                                .border(
                                    width = 1.dp,
                                    color = if (active) Color.White else Color.White.copy(alpha = 0.28f),
                                    shape = RoundedCornerShape(50),
                                )
                                .clickable { onSelectLosslessMode("subsonic") }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Lossless Server",
                                color = if (active) Color(0xFF0C0D12) else Color.White.copy(alpha = 0.92f),
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        if (state.searchQuery.trim().isNotEmpty() && state.losslessSearchMode == "archive") {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.archiveSearchLoading) {
                    item(key = "arch_loading") { EmptyNote("Searching Internet Archive FLAC items...") }
                } else if (state.archiveSearchResults.isEmpty()) {
                    item(key = "arch_empty") { EmptyNote("No downloadable Archive FLAC items found.") }
                } else {
                    itemsIndexed(state.archiveSearchResults, key = { i, t -> "arch_${t.losslessItemId}_$i" }) { idx, track ->
                        TrackRow(
                            track = track,
                            isCurrent = state.currentTrack?.id == track.id,
                            onMore = { onMore(track) },
                            onClick = { onPlayLossless(state.archiveSearchResults, idx) },
                        )
                    }
                }
            }
            return@Column
        }
        if (state.searchQuery.trim().isNotEmpty() && state.losslessSearchMode == "subsonic") {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.subsonicSearchLoading) {
                    item(key = "sub_loading") { EmptyNote("Searching OpenSubsonic server...") }
                } else if (state.subsonicSearchResults.isEmpty()) {
                    item(key = "sub_empty") { EmptyNote("No matching tracks on your server.") }
                } else {
                    itemsIndexed(state.subsonicSearchResults, key = { i, t -> "sub_${t.losslessItemId}_$i" }) { idx, track ->
                        TrackRow(
                            track = track,
                            isCurrent = state.currentTrack?.id == track.id,
                            onMore = { onMore(track) },
                            onClick = { onPlayLossless(state.subsonicSearchResults, idx) },
                        )
                    }
                }
            }
            return@Column
        }

        if (state.searchQuery.trim().isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.recentSearches.isNotEmpty()) {
                    item(key = "hdr_recently_searched") {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Recently Searched", color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("Clear", color = Color(0xFFFF453A), fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onClearRecents).padding(6.dp))
                        }
                    }
                    items(state.recentSearches, key = { it.stableKey }) { entry ->
                        val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(entry.artUrl, 192), entry.artUrl) {
                            if (value == null && entry.artUrl.isNotEmpty()) value = ArtworkLoader.load(entry.artUrl, maxDimPx = 192)
                        }
                        val recentTrack = remember(entry.trackJson) { entry.toTrackOrNull() }
                        val isLiked = (entry.entityType == "song" || entry.entityType == "video") &&
                            recentTrack != null && state.likedKeys.contains(MochyDatabase.trackKey(recentTrack))
                        val isArtist = entry.entityType == "artist"
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onTapRecent(entry) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.width(16.dp), contentAlignment = Alignment.Center) {
                                    if (isLiked) {
                                        Icon(
                                            imageVector = Icons.Rounded.Star,
                                            contentDescription = "Liked",
                                            tint = Color(0xFFFFD60A),
                                            modifier = Modifier.size(11.dp),
                                        )
                                    }
                                }
                                if (isArtist) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x40141416))
                                            .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (bmp != null) {
                                            Image(bmp!!.asImageBitmap(), contentDescription = entry.displayTitle, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        } else {
                                            Icon(painterResource(R.drawable.ic_mochy_mark), contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(18.dp))
                                        }
                                    }
                                } else {
                                    ArtworkBox(bitmap = bmp, size = 42.dp, corner = 9.dp)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.displayTitle, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val sub = entry.subtitle.ifBlank { entry.entityType.replaceFirstChar { it.uppercase() } }
                                    if (sub.isNotBlank()) {
                                        Text(sub, color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (recentTrack != null) {
                                    IconButton(onClick = { onMore(recentTrack) }, modifier = Modifier.size(32.dp)) {
                                        Icon(painterResource(R.drawable.ic_more), contentDescription = "More", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
                                    }
                                } else {
                                    IconButton(onClick = { onRemoveRecent(entry.stableKey) }, modifier = Modifier.size(32.dp)) {
                                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove", tint = Color.White.copy(alpha = 0.62f), modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item { EmptyNote("Type a song, artist, or album to search.") }
                }
            }
        } else {
            val rankedYtSongs = remember(state.ytSearchResults, state.likedKeys) {
                sortTracksLikedFirst(state.ytSearchResults, state.likedKeys)
            }
            val rankedLocalSongs = remember(filteredLocal, state.likedKeys) {
                sortTracksLikedFirst(filteredLocal, state.likedKeys)
            }
            if (state.ytSearchLoading) {
                Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp), strokeWidth = 2.dp) }
            }
            if (state.ytSearchError.isNotEmpty() && !state.ytSearchLoading) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(state.ytSearchError, color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 13.sp)
                    Button(
                        onClick = onRetryCategory,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0C0D12)),
                        shape = RoundedCornerShape(50),
                    ) {
                        Text("Retry", fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            } else {
                LazyColumn(
                    state = resultsListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (state.selectedSearchCategory) {
                        SearchCategory.TOP_RESULTS -> {
                            if (rankedYtSongs.isNotEmpty()) {
                                item(key = "hdr_songs") { SearchSectionHeader("Songs") }
                                itemsIndexed(rankedYtSongs, key = { i, t -> "yt_${t.ytVideoId}_$i" }) { _, track ->
                                    SearchLikedTrackRow(
                                        track = track,
                                        isLiked = state.likedKeys.contains(MochyDatabase.trackKey(track)),
                                        isCurrent = state.currentTrack?.id == track.id,
                                        onMore = { onMore(track) },
                                        onClick = { onPlayTrack(listOf(track), 0) },
                                    )
                                }
                            }
                            if (rankedLocalSongs.isNotEmpty()) {
                                item(key = "hdr_local") { SearchSectionHeader("Local Library", topPad = 8.dp) }
                                itemsIndexed(rankedLocalSongs, key = { i, t -> "sl_${t.id}_$i" }) { idx, track ->
                                    SearchLikedTrackRow(
                                        track = track,
                                        isLiked = state.likedKeys.contains(MochyDatabase.trackKey(track)),
                                        isCurrent = state.currentTrack?.id == track.id,
                                        onMore = { onMore(track) },
                                        onClick = { onPlayTrack(rankedLocalSongs, idx) },
                                    )
                                }
                            }
                            if (state.ytAlbumResults.isNotEmpty()) {
                                item(key = "hdr_top_albums") { SearchSectionHeader("Albums", topPad = 8.dp) }
                                item(key = "row_top_albums") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(state.ytAlbumResults, key = { "ta_${it.browseId}" }) { rel ->
                                            SearchSquarePreviewCard(rel.title, rel.subtitle, rel.thumbnailUrl) { onOpenAlbum(rel) }
                                        }
                                    }
                                }
                            }
                            if (state.ytPlaylistResults.isNotEmpty()) {
                                item(key = "hdr_top_playlists") { SearchSectionHeader("Playlists", topPad = 8.dp) }
                                item(key = "row_top_playlists") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(state.ytPlaylistResults, key = { "tp_${it.playlistId}" }) { pl ->
                                            SearchSquarePreviewCard(pl.title, pl.subtitle, pl.artUrl) { onOpenPlaylist(pl) }
                                        }
                                    }
                                }
                            }
                            if (state.ytVideoResults.isNotEmpty()) {
                                item(key = "hdr_top_videos") { SearchSectionHeader("Music Videos", topPad = 8.dp) }
                                item(key = "row_top_videos") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(state.ytVideoResults, key = { "tv_${it.ytVideoId}" }) { vid ->
                                            SearchVideoPreviewCard(vid) { onPlayTrack(listOf(vid), 0) }
                                        }
                                    }
                                }
                            }
                            // Keep Artists strictly at the end of Top Results.
                            if (state.ytArtistResults.isNotEmpty()) {
                                val hasAbove = state.ytSearchResults.isNotEmpty() || filteredLocal.isNotEmpty() ||
                                    state.ytAlbumResults.isNotEmpty() || state.ytPlaylistResults.isNotEmpty() || state.ytVideoResults.isNotEmpty()
                                item(key = "hdr_artists") { SearchSectionHeader("Artists", topPad = if (hasAbove) 8.dp else 0.dp) }
                                item(key = "row_artists") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(state.ytArtistResults, key = { "sa_${it.browseId}" }) { artist ->
                                            SearchArtistChipCard(artist) { onOpenArtist(artist) }
                                        }
                                    }
                                }
                            }
                            if (!state.ytSearchLoading && state.ytSearchResults.isEmpty() && filteredLocal.isEmpty() &&
                                state.ytArtistResults.isEmpty() && state.ytAlbumResults.isEmpty() &&
                                state.ytPlaylistResults.isEmpty() && state.ytVideoResults.isEmpty()
                            ) {
                                item(key = "empty_top") { EmptyNote("No results found.") }
                            }
                        }
                        SearchCategory.SONGS -> {
                            if (rankedYtSongs.isNotEmpty()) {
                                itemsIndexed(rankedYtSongs, key = { i, t -> "tab_song_${t.ytVideoId}_$i" }) { _, track ->
                                    SearchLikedTrackRow(
                                        track = track,
                                        isLiked = state.likedKeys.contains(MochyDatabase.trackKey(track)),
                                        isCurrent = state.currentTrack?.id == track.id,
                                        onMore = { onMore(track) },
                                        onClick = { onPlayTrack(listOf(track), 0) },
                                    )
                                }
                            }
                            if (rankedLocalSongs.isNotEmpty()) {
                                item(key = "hdr_songs_local") { SearchSectionHeader("Local Library", topPad = 8.dp) }
                                itemsIndexed(rankedLocalSongs, key = { i, t -> "tab_sl_${t.id}_$i" }) { idx, track ->
                                    SearchLikedTrackRow(
                                        track = track,
                                        isLiked = state.likedKeys.contains(MochyDatabase.trackKey(track)),
                                        isCurrent = state.currentTrack?.id == track.id,
                                        onMore = { onMore(track) },
                                        onClick = { onPlayTrack(rankedLocalSongs, idx) },
                                    )
                                }
                            }
                            if (!state.ytSearchLoading && rankedYtSongs.isEmpty() && rankedLocalSongs.isEmpty()) {
                                item(key = "empty_songs") { EmptyNote("No songs found.") }
                            }
                        }
                        SearchCategory.ARTISTS -> {
                            if (state.ytArtistResults.isNotEmpty()) {
                                items(state.ytArtistResults, key = { "tab_art_${it.browseId}" }) { artist ->
                                    SearchArtistRow(artist) { onOpenArtist(artist) }
                                }
                            } else if (!state.ytSearchLoading) {
                                item(key = "empty_artists") { EmptyNote("No artists found.") }
                            }
                        }
                        SearchCategory.ALBUMS -> {
                            if (state.ytAlbumResults.isNotEmpty()) {
                                items(state.ytAlbumResults, key = { "tab_alb_${it.browseId}" }) { rel ->
                                    SearchMediaRow(rel.title, rel.subtitle, rel.thumbnailUrl) { onOpenAlbum(rel) }
                                }
                            } else if (!state.ytSearchLoading) {
                                item(key = "empty_albums") { EmptyNote("No albums found.") }
                            }
                        }
                        SearchCategory.PLAYLISTS -> {
                            if (state.ytPlaylistResults.isNotEmpty()) {
                                items(state.ytPlaylistResults, key = { "tab_pl_${it.playlistId}" }) { pl ->
                                    SearchMediaRow(pl.title, pl.subtitle, pl.artUrl) { onOpenPlaylist(pl) }
                                }
                            } else if (!state.ytSearchLoading) {
                                item(key = "empty_playlists") { EmptyNote("No playlists found.") }
                            }
                        }
                        SearchCategory.MUSIC_VIDEOS -> {
                            if (state.ytVideoResults.isNotEmpty()) {
                                itemsIndexed(state.ytVideoResults, key = { i, t -> "tab_vid_${t.ytVideoId}_$i" }) { _, vid ->
                                    SearchVideoRow(
                                        track = vid,
                                        isCurrent = state.currentTrack?.id == vid.id,
                                        onMore = { onMore(vid) },
                                        onClick = { onPlayTrack(listOf(vid), 0) },
                                    )
                                }
                            } else if (!state.ytSearchLoading) {
                                item(key = "empty_videos") { EmptyNote("No music videos found.") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(title: String, topPad: Dp = 0.dp) {
    Text(
        text = title,
        color = Color.White.copy(alpha = 0.78f),
        fontFamily = InterFontFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = topPad),
    )
}

private fun sortTracksLikedFirst(tracks: List<Track>, likedKeys: Set<String>): List<Track> {
    if (tracks.isEmpty()) return tracks
    val seen = LinkedHashSet<String>(tracks.size)
    val likedOfficial = ArrayList<Track>()
    val official = ArrayList<Track>(tracks.size)
    val likedOther = ArrayList<Track>()
    val others = ArrayList<Track>(tracks.size)
    for (t in tracks) {
        val k = MochyDatabase.trackKey(t)
        if (!seen.add(k)) continue
        val isLiked = k in likedKeys
        val isOfficial = t.musicVideoType == com.mochy.android.online.YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV
        when {
            isOfficial && isLiked -> likedOfficial.add(t)
            isOfficial -> official.add(t)
            isLiked -> likedOther.add(t)
            else -> others.add(t)
        }
    }
    return likedOfficial + official + likedOther + others
}

@Composable
private fun SearchLikedTrackRow(
    track: Track,
    isLiked: Boolean,
    isCurrent: Boolean,
    onMore: () -> Unit,
    onClick: () -> Unit,
) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(track.artUrl, 192), track.artUrl) {
        if (value == null && track.artUrl.isNotEmpty()) value = ArtworkLoader.load(track.artUrl, maxDimPx = 192)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isCurrent) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(16.dp), contentAlignment = Alignment.Center) {
            if (isLiked) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = "Liked",
                    tint = Color(0xFFFFD60A),
                    modifier = Modifier.size(11.dp),
                )
            }
        }
        ArtworkBox(bitmap = bmp, size = 44.dp, corner = 9.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, color = if (isCurrent) Color(0xFF8BE9FD) else Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
            Icon(painterResource(R.drawable.ic_more), contentDescription = "More", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SearchArtistChipCard(artist: ArtistSummary, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(artist.thumbnailUrl, 220), artist.thumbnailUrl) {
        if (value == null && artist.thumbnailUrl.isNotEmpty()) value = ArtworkLoader.load(artist.thumbnailUrl, maxDimPx = 220)
    }
    Column(
        modifier = Modifier.width(92.dp).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(Color(0x40141416))
                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = artist.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(painterResource(R.drawable.ic_about_brand_logo), contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(30.dp))
            }
        }
        Text(artist.name, color = Color.White, fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SearchArtistRow(artist: ArtistSummary, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(artist.thumbnailUrl, 220), artist.thumbnailUrl) {
        if (value == null && artist.thumbnailUrl.isNotEmpty()) value = ArtworkLoader.load(artist.thumbnailUrl, maxDimPx = 220)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(Color(0x40141416))
                .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = artist.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(painterResource(R.drawable.ic_small_brand_logo), contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(artist.name, color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artist.subtitle.isNotBlank()) {
                Text(FormatBadge.cleanDisplayLabel(artist.subtitle), color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SearchSquarePreviewCard(title: String, subtitle: String, artUrl: String, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(artUrl, 320), artUrl) {
        if (value == null && artUrl.isNotEmpty()) value = ArtworkLoader.load(artUrl, maxDimPx = 320)
    }
    Column(
        modifier = Modifier.width(128.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 128.dp, corner = 12.dp)
        Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Text(FormatBadge.cleanDisplayLabel(subtitle), color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SearchMediaRow(title: String, subtitle: String, artUrl: String, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(artUrl, 240), artUrl) {
        if (value == null && artUrl.isNotEmpty()) value = ArtworkLoader.load(artUrl, maxDimPx = 240)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkBox(bitmap = bmp, size = 54.dp, corner = 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(FormatBadge.cleanDisplayLabel(subtitle), color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SearchVideoPreviewCard(track: Track, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(track.artUrl, 400), track.artUrl) {
        if (value == null && track.artUrl.isNotEmpty()) value = ArtworkLoader.load(track.artUrl, maxDimPx = 400)
    }
    Column(
        modifier = Modifier.width(184.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0x40141416))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(painterResource(R.drawable.ic_play), contentDescription = null, tint = Color.White.copy(alpha = 0.56f), modifier = Modifier.size(26.dp))
            }
        }
        Text(track.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val sub = FormatBadge.formatTrackSubtitle(track.artist, track.album.takeIf { it.isNotBlank() })
        if (sub.isNotBlank()) {
            Text(sub, color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SearchVideoRow(
    track: Track,
    isCurrent: Boolean,
    onMore: () -> Unit,
    onClick: () -> Unit,
) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(track.artUrl, 400), track.artUrl) {
        if (value == null && track.artUrl.isNotEmpty()) value = ArtworkLoader.load(track.artUrl, maxDimPx = 400)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(112.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x40141416))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(painterResource(R.drawable.ic_play), contentDescription = null, tint = Color.White.copy(alpha = 0.56f), modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                track.title,
                color = Color.White,
                fontFamily = InterFontFamily,
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val durText = if (track.durationMs > 0L) FormatBadge.formatDuration(track.durationMs) else ""
            val sub = FormatBadge.formatTrackSubtitle(track.artist, track.album.takeIf { it.isNotBlank() }, durText.takeIf { it.isNotBlank() })
            if (sub.isNotBlank()) {
                Text(sub, color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onMore, modifier = Modifier.size(34.dp)) {
            Icon(painterResource(R.drawable.ic_more), contentDescription = "More", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * Library tab with evenly sized stat strip, album artwork rows, and filter chips.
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
    onOpenArtist: (FollowedArtist) -> Unit = {},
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

        // Evenly sized 4-stat summary strip.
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
                    item { EmptyNote("No liked songs yet. Tap ★ in Now Playing to save favorites.") }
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
                                val plSub = FormatBadge.cleanDisplayLabel(pl.subtitle)
                                if (plSub.isNotEmpty()) {
                                    Text(plSub, color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp)
                                }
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
                if (state.followedArtists.isNotEmpty()) {
                    item { Text("Following", color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    items(state.followedArtists, key = { "fa_${it.browseId}" }) { artist ->
                        val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(artist.thumbnailUrl, 192), artist.thumbnailUrl) {
                            if (value == null && artist.thumbnailUrl.isNotEmpty()) value = ArtworkLoader.load(artist.thumbnailUrl, maxDimPx = 192)
                        }
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenArtist(artist) },
                            cornerRadius = 16.dp,
                            tintAlpha = 0.52f,
                            borderAlpha = 0.24f,
                            elevation = 6.dp,
                        ) {
                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x40141416))
                                        .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (bmp != null) {
                                        Image(bmp!!.asImageBitmap(), contentDescription = artist.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else {
                                        Icon(painterResource(R.drawable.ic_account_brand_logo), contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(20.dp))
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(artist.name, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(artist.subscribers.ifBlank { "Following" }, color = Color.White.copy(alpha = 0.66f), fontFamily = InterFontFamily, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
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
    albumPage: OnlineAlbumPage? = null,
    onOpenArtist: () -> Unit = {},
    onShuffle: () -> Unit = {},
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
    onMore: (Track) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            if (albumPage == null) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp)
                }
            }
        }
        if (loading && albumPage == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) }
        } else if (tracks.isEmpty() && albumPage == null) {
            EmptyNote("No tracks found in this playlist.")
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (albumPage != null) {
                    item(key = "album_header") {
                        val coverBmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(albumPage.artworkUrl, 600), albumPage.artworkUrl) {
                            if (value == null && albumPage.artworkUrl.isNotBlank()) value = ArtworkLoader.load(albumPage.artworkUrl, maxDimPx = 600)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ArtworkBox(bitmap = coverBmp, size = 210.dp, corner = 18.dp)
                            Text(
                                title,
                                color = Color.White,
                                fontFamily = InterFontFamily,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val cleanArtist = FormatBadge.cleanDisplayLabel(albumPage.artistName)
                            if (cleanArtist.isNotEmpty()) {
                                Text(
                                    cleanArtist,
                                    color = Color.White.copy(alpha = 0.86f),
                                    fontFamily = InterFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable(onClick = onOpenArtist),
                                )
                            }
                            if (subtitle.isNotBlank()) {
                                Text(
                                    subtitle,
                                    color = Color.White.copy(alpha = 0.62f),
                                    fontFamily = InterFontFamily,
                                    fontSize = 12.sp,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ActionPill(
                                    text = "Play",
                                    primary = true,
                                    iconRes = R.drawable.ic_play,
                                    onClick = { if (tracks.isNotEmpty()) onPlay(0) },
                                )
                                ActionPill(
                                    text = "Shuffle",
                                    iconRes = R.drawable.ic_shuffle,
                                    onClick = onShuffle,
                                )
                            }
                        }
                    }
                }
                if (loading) {
                    item(key = "album_loading") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                        }
                    }
                } else if (tracks.isEmpty()) {
                    item(key = "album_empty") {
                        EmptyNote("No tracks found in this release.")
                    }
                } else {
                    itemsIndexed(tracks, key = { idx, t -> "pl_${t.id}_$idx" }) { idx, track ->
                        if (albumPage != null) {
                            AlbumTrackRow(
                                number = idx + 1,
                                track = track,
                                albumArtist = albumPage.artistName,
                                isCurrent = currentTrackId == track.id,
                                onMore = { onMore(track) },
                                onClick = { onPlay(idx) },
                            )
                        } else {
                            TrackRow(track, isCurrent = currentTrackId == track.id, onMore = { onMore(track) }) { onPlay(idx) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumTrackRow(
    number: Int,
    track: Track,
    albumArtist: String,
    isCurrent: Boolean,
    onMore: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 2.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$number",
            color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.52f),
            fontFamily = InterFontFamily,
            fontSize = 14.sp,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.width(26.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                track.title,
                color = Color.White,
                fontFamily = InterFontFamily,
                fontSize = 15.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val cleanArtist = FormatBadge.cleanDisplayLabel(track.artist)
            val cleanAlbumArtist = FormatBadge.cleanDisplayLabel(albumArtist)
            if (cleanArtist.isNotEmpty() && !cleanArtist.equals(cleanAlbumArtist, ignoreCase = true)) {
                Text(
                    cleanArtist,
                    color = Color.White.copy(alpha = 0.66f),
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track.durationMs > 0L) {
            Spacer(Modifier.width(8.dp))
            Text(
                FormatBadge.formatDuration(track.durationMs),
                color = Color.White.copy(alpha = 0.58f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
        IconButton(onClick = onMore, modifier = Modifier.size(34.dp)) {
            Icon(painterResource(R.drawable.ic_more), contentDescription = "Options", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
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
                val sub = FormatBadge.formatTrackSubtitle(
                    artist = track.artist,
                    album = track.album,
                    extra = if (track.isOnline) "" else FormatBadge.codecLabel(track.mimeType, track.filePath),
                )
                if (sub.isNotEmpty()) {
                    Text(
                        sub,
                        color = Color.White.copy(alpha = 0.70f),
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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
            Text("Grant access to your music files so Shruti can scan FLAC, ALAC, MP3, M4A, Opus, and WAV tracks.", color = Color.White.copy(alpha = 0.80f), fontFamily = InterFontFamily, fontSize = 14.sp)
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
private fun HeroProgressBridge(
    progressState: State<Float>,
    content: @Composable (Float) -> Unit,
) {
    content(progressState.value)
}

@Composable
internal fun ArtworkBox(bitmap: Bitmap?, size: Dp, corner: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Color(0x40141416))
            .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap = bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            val markDp = size * 0.44f
            val markRes = when {
                markDp <= 21.dp -> R.drawable.ic_account_brand_logo
                markDp <= 24.dp -> R.drawable.ic_small_brand_logo
                markDp <= 28.dp -> R.drawable.ic_header_brand_logo
                markDp <= 36.dp -> R.drawable.ic_about_brand_logo
                else -> R.drawable.ic_mochy_mark
            }
            Icon(painterResource(markRes), contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(markDp))
        }
    }
}
