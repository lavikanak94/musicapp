package com.mochy.android.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.mochy.android.R
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.online.ArtistRelease
import com.mochy.android.online.ArtistSummary
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.OnlineArtistPage
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.ui.ArtworkBox
import com.mochy.android.ui.theme.InterFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtistPageScreen(
    artistPage: OnlineArtistPage?,
    fallbackName: String,
    fallbackArtUrl: String,
    loading: Boolean,
    errorMessage: String,
    isFollowed: Boolean,
    currentTrackId: Long?,
    bottomPad: Dp,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlayTopSongs: (Int) -> Unit,
    onShuffle: () -> Unit,
    onStartRadio: () -> Unit,
    onToggleFollow: () -> Unit,
    onMoreTrack: (Track) -> Unit,
    onOpenRelease: (ArtistRelease) -> Unit,
    onOpenVideo: (ArtistRelease) -> Unit,
    onOpenPlaylist: (OnlinePlaylist) -> Unit,
    onOpenRelatedArtist: (ArtistSummary) -> Unit,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val baseHeroHeight = 400.dp
    val baseHeroHeightPx = with(density) { baseHeroHeight.toPx() }
    val maxPullPx = with(density) { 220.dp.toPx() }
    val collapseRangePx = with(density) { 290.dp.toPx() }

    val pullOffsetAnim = remember { Animatable(0f) }
    var rawPullPx by remember { mutableFloatStateOf(0f) }

    val elasticNestedScroll = remember(listState, maxPullPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0f && rawPullPx > 0f) {
                    val consumedY = available.y.coerceAtLeast(-rawPullPx)
                    rawPullPx = (rawPullPx + consumedY).coerceAtLeast(0f)
                    val damped = computeHeroRubberBandPx(rawPullPx, maxPullPx)
                    scope.launch { pullOffsetAnim.snapTo(damped) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (
                    source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset == 0
                ) {
                    rawPullPx = (rawPullPx + available.y).coerceAtMost(maxPullPx * 5f)
                    val damped = computeHeroRubberBandPx(rawPullPx, maxPullPx)
                    scope.launch { pullOffsetAnim.snapTo(damped) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (rawPullPx > 0f || pullOffsetAnim.value > 0f) {
                    rawPullPx = 0f
                    pullOffsetAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = 0.86f,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (rawPullPx > 0f || pullOffsetAnim.value > 0f) {
                    rawPullPx = 0f
                    pullOffsetAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = 0.86f,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                }
                return Velocity.Zero
            }
        }
    }

    val collapseFraction by remember {
        derivedStateOf {
            computeHeroCollapseProgress(
                firstItemIndex = listState.firstVisibleItemIndex,
                firstItemScrollOffsetPx = listState.firstVisibleItemScrollOffset,
                heroCollapseRangePx = collapseRangePx,
            )
        }
    }
    val topTitleAlpha by remember {
        derivedStateOf {
            ((collapseFraction - 0.55f) / 0.40f).coerceIn(0f, 1f)
        }
    }
    var showAllSongs by remember(artistPage?.browseId) { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }

    val displayName = artistPage?.name?.takeIf { it.isNotBlank() } ?: fallbackName.ifBlank { "Artist" }
    val heroUrl = artistPage?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: fallbackArtUrl
    val fallbackBmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(fallbackArtUrl, 320), fallbackArtUrl) {
        if (value == null && fallbackArtUrl.isNotBlank() && fallbackArtUrl != heroUrl) {
            value = ArtworkLoader.load(fallbackArtUrl, maxDimPx = 320)
        }
    }
    val heroBmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(heroUrl, 1440), heroUrl) {
        if (value == null && heroUrl.isNotBlank()) value = ArtworkLoader.load(heroUrl, maxDimPx = 1440)
    }
    val displayedHeroBmp = heroBmp ?: fallbackBmp

    val shareArtist: () -> Unit = {
        val bid = artistPage?.browseId.orEmpty()
        val url = if (bid.isNotEmpty()) "https://music.youtube.com/channel/$bid" else ""
        val shareText = if (url.isNotEmpty()) "$displayName — $url" else displayName
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        runCatching { ctx.startActivity(Intent.createChooser(intent, "Share $displayName")) }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B0D14))) {
        when {
            artistPage == null && loading -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Loading $displayName…",
                        color = Color.White.copy(alpha = 0.78f),
                        fontFamily = InterFontFamily,
                        fontSize = 14.sp,
                    )
                }
            }
            artistPage == null && errorMessage.isNotEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        displayName,
                        color = Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        errorMessage,
                        color = Color.White.copy(alpha = 0.74f),
                        fontFamily = InterFontFamily,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF0C0D12),
                        ),
                        shape = RoundedCornerShape(50),
                    ) {
                        Text("Retry", fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            else -> {
                val page = artistPage ?: return@Box
                val songs = page.topSongs
                val visibleSongs = if (showAllSongs || songs.size <= 5) songs else songs.take(5)
                val hasContent = songs.isNotEmpty() || page.albums.isNotEmpty() ||
                    page.singles.isNotEmpty() || page.musicVideos.isNotEmpty() ||
                    page.liveAlbums.isNotEmpty() || page.compilations.isNotEmpty() ||
                    page.appearsOn.isNotEmpty() || page.playlists.isNotEmpty() ||
                    page.relatedArtists.isNotEmpty()

                // Elastic hero backdrop layer: expands downward on pull-down, glides up with parallax on scroll.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .layout { measurable, constraints ->
                            val targetHeight = (baseHeroHeightPx + pullOffsetAnim.value).roundToInt()
                                .coerceAtLeast(1)
                            val placeable = measurable.measure(
                                constraints.copy(minHeight = targetHeight, maxHeight = targetHeight),
                            )
                            layout(placeable.width, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer {
                            val scrollParallax = computeHeroParallaxTranslationPx(
                                firstItemIndex = listState.firstVisibleItemIndex,
                                firstItemScrollOffsetPx = listState.firstVisibleItemScrollOffset,
                                parallaxFactor = 0.48f,
                            )
                            val offscreen = listState.firstVisibleItemIndex > 0
                            val pullFraction = if (maxPullPx > 0f) (pullOffsetAnim.value / maxPullPx).coerceIn(0f, 1f) else 0f
                            val scale = 1f + pullFraction * 0.06f
                            translationY = if (offscreen) -baseHeroHeightPx else -scrollParallax
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0.5f, 0f)
                            alpha = if (offscreen) 0f else (1f - collapseFraction * 0.72f).coerceIn(0f, 1f)
                        },
                ) {
                    Crossfade(
                        targetState = displayedHeroBmp,
                        animationSpec = tween(durationMillis = 250),
                        label = "hero_banner_fade",
                        modifier = Modifier.fillMaxSize(),
                    ) { bmp ->
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = displayName,
                                contentScale = ContentScale.Crop,
                                alignment = BiasAlignment(0f, -0.35f),
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF171A26)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_mochy_mark),
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.20f),
                                    modifier = Modifier.size(96.dp),
                                )
                            }
                        }
                    }
                    // Adaptive scrim stays seamless into the page background throughout stretch and scroll.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color(0x520B0D14),
                                    0.32f to Color(0x100B0D14),
                                    0.58f to Color(0x700B0D14),
                                    0.82f to Color(0xDA0B0D14),
                                    1.0f to Color(0xFF0B0D14),
                                ),
                            ),
                    )
                }

                // Opaque lower surface starting cleanly below the hero so scrolled content never bleeds over artwork.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val scrollOffset = if (listState.firstVisibleItemIndex > 0) baseHeroHeightPx
                            else listState.firstVisibleItemScrollOffset.toFloat()
                            translationY = (baseHeroHeightPx + pullOffsetAnim.value - scrollOffset).coerceAtLeast(0f)
                        }
                        .background(Color(0xFF0B0D14)),
                )

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(elasticNestedScroll)
                        .graphicsLayer {
                            translationY = pullOffsetAnim.value
                        },
                    contentPadding = PaddingValues(bottom = bottomPad + 24.dp),
                ) {
                    // Full-bleed hero header: natural banner framing, seamless scrim, centered name & [i] [▶] [★] row.
                    item(key = "hero") {
                        val infoInteraction = remember { MutableInteractionSource() }
                        val playInteraction = remember { MutableInteractionSource() }
                        val followInteraction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(baseHeroHeight),
                        ) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 18.dp)
                                    .graphicsLayer {
                                        alpha = (1f - collapseFraction * 1.15f).coerceIn(0f, 1f)
                                        translationY = -collapseFraction * 18f
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Text(
                                    text = page.name,
                                    color = Color.White,
                                    fontFamily = InterFontFamily,
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = (-0.9).sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                // Centered 3-button row: [i] Info   [▶] Play   [★] Follow/Favorite
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .pressScale(infoInteraction)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.16f))
                                            .border(1.dp, Color.White.copy(alpha = 0.26f), CircleShape)
                                            .clickable(
                                                interactionSource = infoInteraction,
                                                indication = null,
                                            ) { showInfoSheet = true },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "i",
                                            color = Color.White,
                                            fontFamily = InterFontFamily,
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(62.dp)
                                            .pressScale(playInteraction, pressedScale = 0.94f)
                                            .graphicsLayer { alpha = if (songs.isNotEmpty()) 1f else 0.45f }
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .clickable(
                                                interactionSource = playInteraction,
                                                indication = null,
                                                enabled = songs.isNotEmpty(),
                                            ) { onPlayTopSongs(0) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.ic_play),
                                            contentDescription = "Play",
                                            tint = Color(0xFF0C0D12),
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .pressScale(followInteraction)
                                            .clip(CircleShape)
                                            .background(if (isFollowed) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.16f))
                                            .border(1.dp, Color.White.copy(alpha = if (isFollowed) 0.72f else 0.26f), CircleShape)
                                            .clickable(
                                                interactionSource = followInteraction,
                                                indication = null,
                                                onClick = onToggleFollow,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            if (isFollowed) "★" else "☆",
                                            color = if (isFollowed) Color(0xFFFFD666) else Color.White,
                                            fontSize = 21.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Optional Latest Release highlight card directly under the Play row
                    page.latestRelease?.let { latest ->
                        item(key = "latest_release") {
                            LatestReleaseCard(
                                release = latest,
                                onClick = { onOpenRelease(latest) },
                            )
                        }
                    }

                    if (!hasContent) {
                        item(key = "empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 42.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "No tracks or releases available for this artist yet.",
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontFamily = InterFontFamily,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }

                    // Top Songs > (no rank numbers, no per-row Heart clutter, "..." only)
                    if (songs.isNotEmpty()) {
                        item(key = "songs_header") {
                            ChevronSectionHeader(
                                title = "Top Songs",
                                actionLabel = if (songs.size > 5) (if (showAllSongs) "Show less" else "See all") else "",
                                onClick = { if (songs.size > 5) showAllSongs = !showAllSongs },
                            )
                        }
                        itemsIndexed(
                            visibleSongs,
                            key = { idx, t -> "artist_song_${t.ytVideoId}_$idx" },
                        ) { idx, track ->
                            val isCurrent = currentTrackId != null && currentTrackId == track.id
                            ArtistSongRow(
                                track = track,
                                isCurrent = isCurrent,
                                onMore = { onMoreTrack(track) },
                                onClick = { onPlayTopSongs(idx) },
                            )
                        }
                    }

                    if (page.albums.isNotEmpty()) {
                        item(key = "albums_header") { ChevronSectionHeader("Albums") }
                        item(key = "albums_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.albums, key = { "alb_${it.browseId}" }) { rel ->
                                    ReleaseCard(rel) { onOpenRelease(rel) }
                                }
                            }
                        }
                    }

                    if (page.singles.isNotEmpty()) {
                        item(key = "singles_header") { ChevronSectionHeader("Singles & EPs") }
                        item(key = "singles_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.singles, key = { "sng_${it.browseId}" }) { rel ->
                                    ReleaseCard(rel) { onOpenRelease(rel) }
                                }
                            }
                        }
                    }

                    if (page.musicVideos.isNotEmpty()) {
                        item(key = "videos_header") { ChevronSectionHeader("Music Videos") }
                        item(key = "videos_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.musicVideos, key = { "vid_${it.browseId}" }) { vid ->
                                    WideVideoCard(vid) { onOpenVideo(vid) }
                                }
                            }
                        }
                    }

                    if (page.liveAlbums.isNotEmpty()) {
                        item(key = "live_header") { ChevronSectionHeader("Live Albums") }
                        item(key = "live_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.liveAlbums, key = { "liv_${it.browseId}" }) { rel ->
                                    ReleaseCard(rel) { onOpenRelease(rel) }
                                }
                            }
                        }
                    }

                    if (page.compilations.isNotEmpty()) {
                        item(key = "comp_header") { ChevronSectionHeader("Compilations") }
                        item(key = "comp_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.compilations, key = { "cmp_${it.browseId}" }) { rel ->
                                    ReleaseCard(rel) { onOpenRelease(rel) }
                                }
                            }
                        }
                    }

                    if (page.appearsOn.isNotEmpty()) {
                        item(key = "appears_header") { ChevronSectionHeader("Appears On") }
                        item(key = "appears_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.appearsOn, key = { "app_${it.browseId}" }) { rel ->
                                    ReleaseCard(rel) { onOpenRelease(rel) }
                                }
                            }
                        }
                    }

                    if (page.playlists.isNotEmpty()) {
                        item(key = "playlists_header") { ChevronSectionHeader("Playlists") }
                        item(key = "playlists_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.playlists, key = { "apl_${it.playlistId}" }) { pl ->
                                    val rel = ArtistRelease(
                                        browseId = pl.playlistId,
                                        title = pl.title,
                                        subtitle = FormatBadge.cleanDisplayLabel(pl.subtitle),
                                        thumbnailUrl = pl.artUrl,
                                        isSingle = false,
                                    )
                                    ReleaseCard(rel) { onOpenPlaylist(pl) }
                                }
                            }
                        }
                    }

                    if (page.relatedArtists.isNotEmpty()) {
                        item(key = "related_header") { ChevronSectionHeader("Related Artists") }
                        item(key = "related_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(page.relatedArtists, key = { "rel_${it.browseId}" }) { artist ->
                                    RelatedArtistCircleCard(artist) { onOpenRelatedArtist(artist) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating frosted top controls: [←] left, [Share] [...] right; transitions smoothly into pinned bar on scroll.
        val titleOffsetPx = with(density) { 8.dp.toPx() }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0B0D14).copy(alpha = collapseFraction * 0.92f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FrostedCircleIconButton(
                    iconRes = R.drawable.ic_back,
                    contentDescription = "Back",
                    onClick = onBack,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = displayName,
                    color = Color.White,
                    fontFamily = InterFontFamily,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            alpha = topTitleAlpha
                            translationY = (1f - topTitleAlpha) * titleOffsetPx
                        },
                )
                if (artistPage != null) {
                    FrostedCircleIconButton(
                        iconRes = R.drawable.ic_share,
                        contentDescription = "Share Artist",
                        onClick = shareArtist,
                    )
                    Spacer(Modifier.width(8.dp))
                    FrostedCircleIconButton(
                        iconRes = R.drawable.ic_more,
                        contentDescription = "More",
                        onClick = { showMoreSheet = true },
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = collapseFraction * 0.12f)),
            )
        }
    }

    if (showMoreSheet && artistPage != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xF5111420),
            scrimColor = Color.Black.copy(alpha = 0.62f),
            contentColor = Color.White,
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (heroBmp != null) {
                            Image(heroBmp!!.asImageBitmap(), contentDescription = displayName, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                        } else {
                            Icon(painterResource(R.drawable.ic_mochy_mark), contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(22.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(artistPage.name, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (artistPage.subscribers.isNotBlank()) {
                            Text(artistPage.subscribers, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 12.sp)
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
                ) {
                    ArtistSheetRow(R.drawable.ic_automix_infinity, "Create Station (Radio)") {
                        showMoreSheet = false; onStartRadio()
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    ArtistSheetRow(R.drawable.ic_shuffle, "Shuffle") {
                        showMoreSheet = false; onShuffle()
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    ArtistSheetRow(
                        if (isFollowed) R.drawable.ic_heart_filled else R.drawable.ic_heart,
                        if (isFollowed) "Unfollow Artist" else "Follow Artist",
                    ) {
                        showMoreSheet = false; onToggleFollow()
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    ArtistSheetRow(R.drawable.ic_share, "Share Artist") {
                        showMoreSheet = false; shareArtist()
                    }
                }
            }
        }
    }

    if (showInfoSheet && artistPage != null) {
        Dialog(
            onDismissRequest = { showInfoSheet = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0B0D14)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(bottom = 32.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp),
                    ) {
                        if (heroBmp != null) {
                            Image(
                                bitmap = heroBmp!!.asImageBitmap(),
                                contentDescription = artistPage.name,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.0f to Color(0x550B0D14),
                                        0.55f to Color(0x550B0D14),
                                        1.0f to Color(0xFF0B0D14),
                                    ),
                                ),
                        )
                        Text(
                            text = artistPage.name,
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (artistPage.subscribers.isNotBlank()) {
                            Text(
                                artistPage.subscribers,
                                color = Color.White.copy(alpha = 0.72f),
                                fontFamily = InterFontFamily,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            artistPage.description.ifBlank { "No biography is available for this artist." },
                            color = Color.White.copy(alpha = 0.88f),
                            fontFamily = InterFontFamily,
                            fontSize = 15.sp,
                            lineHeight = 23.sp,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(14.dp),
                ) {
                    FrostedCircleIconButton(
                        iconRes = R.drawable.ic_close,
                        contentDescription = "Close",
                        onClick = { showInfoSheet = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun FrostedCircleIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.46f))
            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun ArtistSheetRow(@DrawableRes iconRes: Int, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = Color.White.copy(alpha = 0.90f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = Color.White, fontFamily = InterFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ChevronSectionHeader(
    title: String,
    actionLabel: String = "",
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 18.dp, end = 16.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$title  ›",
            color = Color.White,
            fontFamily = InterFontFamily,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel.isNotEmpty()) {
            Text(
                text = actionLabel,
                color = Color.White.copy(alpha = 0.72f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

internal fun computeHeroRubberBandPx(rawPullPx: Float, maxPullPx: Float): Float {
    if (rawPullPx <= 0f || maxPullPx <= 0f) return 0f
    val resistance = 0.55f
    return (maxPullPx * (1f - (1f / (1f + (rawPullPx * resistance / maxPullPx))))).coerceIn(0f, maxPullPx)
}

internal fun computeHeroCollapseProgress(
    firstItemIndex: Int,
    firstItemScrollOffsetPx: Int,
    heroCollapseRangePx: Float,
): Float {
    if (firstItemIndex > 0) return 1f
    if (heroCollapseRangePx <= 0f) return 1f
    return (firstItemScrollOffsetPx.coerceAtLeast(0) / heroCollapseRangePx).coerceIn(0f, 1f)
}

internal fun computeHeroParallaxTranslationPx(
    firstItemIndex: Int,
    firstItemScrollOffsetPx: Int,
    parallaxFactor: Float = 0.48f,
): Float {
    if (firstItemIndex > 0) return 0f
    return firstItemScrollOffsetPx.coerceAtLeast(0) * parallaxFactor
}

private fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.95f,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "press_scale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
private fun LatestReleaseCard(
    release: ArtistRelease,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(release.thumbnailUrl, 320), release.thumbnailUrl) {
        if (value == null && release.thumbnailUrl.isNotEmpty()) value = ArtworkLoader.load(release.thumbnailUrl, maxDimPx = 320)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 6.dp)
            .pressScale(interactionSource, pressedScale = 0.97f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkBox(bitmap = bmp, size = 76.dp, corner = 11.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                listOf("LATEST RELEASE", release.year).filter { it.isNotBlank() }.joinToString(" • "),
                color = Color.White.copy(alpha = 0.62f),
                fontFamily = InterFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
            )
            Text(
                release.title,
                color = Color.White,
                fontFamily = InterFontFamily,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (release.isSingle) "Single / EP" else "Album",
                color = Color.White.copy(alpha = 0.68f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
            )
        }
        Text(
            "›",
            color = Color.White.copy(alpha = 0.56f),
            fontSize = 24.sp,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun ArtistSongRow(
    track: Track,
    isCurrent: Boolean,
    onMore: () -> Unit,
    onClick: () -> Unit,
) {
    val art by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(track.artUrl, 192), track.artUrl) {
        if (value == null && track.artUrl.isNotEmpty()) value = ArtworkLoader.load(track.artUrl, maxDimPx = 192)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkBox(bitmap = art, size = 48.dp, corner = 10.dp)
        Spacer(Modifier.width(12.dp))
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
            val yearText = track.year.takeIf { it > 0 }?.toString().orEmpty()
            val sub = if (track.album.isNotBlank()) {
                FormatBadge.formatTrackSubtitle(track.album, yearText)
            } else {
                FormatBadge.formatTrackSubtitle(track.artist, yearText)
            }
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    color = Color.White.copy(alpha = 0.66f),
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onMore, modifier = Modifier.size(36.dp)) {
            Icon(
                painterResource(R.drawable.ic_more),
                contentDescription = "Options",
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ReleaseCard(release: ArtistRelease, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(release.thumbnailUrl, 360), release.thumbnailUrl) {
        if (value == null && release.thumbnailUrl.isNotEmpty()) value = ArtworkLoader.load(release.thumbnailUrl, maxDimPx = 360)
    }
    Column(
        modifier = Modifier
            .width(160.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        ArtworkBox(bitmap = bmp, size = 160.dp, corner = 14.dp)
        Text(
            release.title,
            color = Color.White,
            fontFamily = InterFontFamily,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = release.year.ifBlank { FormatBadge.cleanDisplayLabel(release.subtitle) }
        if (meta.isNotBlank()) {
            Text(
                meta,
                color = Color.White.copy(alpha = 0.64f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WideVideoCard(video: ArtistRelease, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(video.thumbnailUrl, 480), video.thumbnailUrl) {
        if (value == null && video.thumbnailUrl.isNotEmpty()) value = ArtworkLoader.load(video.thumbnailUrl, maxDimPx = 480)
    }
    Column(
        modifier = Modifier
            .width(220.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x55181C2C))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp!!.asImageBitmap(), contentDescription = video.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(painterResource(R.drawable.ic_play), contentDescription = null, tint = Color.White.copy(alpha = 0.62f), modifier = Modifier.size(30.dp))
            }
        }
        Text(video.title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (video.year.isNotBlank()) {
            Text(video.year, color = Color.White.copy(alpha = 0.64f), fontFamily = InterFontFamily, fontSize = 11.sp)
        }
    }
}

@Composable
private fun RelatedArtistCircleCard(artist: ArtistSummary, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = ArtworkLoader.getMemoryCached(artist.thumbnailUrl, 256), artist.thumbnailUrl) {
        if (value == null && artist.thumbnailUrl.isNotEmpty()) value = ArtworkLoader.load(artist.thumbnailUrl, maxDimPx = 256)
    }
    Column(
        modifier = Modifier
            .width(108.dp)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(106.dp)
                .clip(CircleShape)
                .background(Color(0x55181C2C))
                .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp!!.asImageBitmap(),
                    contentDescription = artist.name,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    painterResource(R.drawable.ic_mochy_mark),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.42f),
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        Text(
            artist.name,
            color = Color.White,
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
