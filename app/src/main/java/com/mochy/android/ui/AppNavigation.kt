package com.mochy.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.ui.glass.GlassPillBar
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.glass.NavTabItem
import com.mochy.android.ui.theme.InterFontFamily
import kotlinx.coroutines.flow.StateFlow

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun mochyNavItems(): List<NavTabItem> = listOf(
    NavTabItem("Home", R.drawable.ic_home),
    NavTabItem("Search", R.drawable.ic_search),
    NavTabItem("Library", R.drawable.ic_library),
    NavTabItem("Queue", R.drawable.ic_queue),
    NavTabItem("Settings", R.drawable.ic_settings),
)

@Composable
internal fun MochyBackHandler(
    snapshot: BackNavSnapshot,
    onAction: (BackAction) -> Unit,
) {
    BackHandler(enabled = true) {
        val action = resolveBackAction(snapshot)
        Log.i(
            "MochyBack",
            "action=$action tab=${snapshot.activeTab} npOpen=${snapshot.nowPlayingOpen} npPage=${snapshot.nowPlayingPage}",
        )
        onAction(action)
    }
}

@Composable
internal fun MochyErrorToast(
    errorText: String,
    nowPlayingOpen: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    useStatusBarsPadding: Boolean = true,
    opaqueSurface: Boolean = false,
) {
    val baseModifier = if (useStatusBarsPadding) {
        modifier
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = if (nowPlayingOpen) 68.dp else 10.dp, bottom = 10.dp)
    } else {
        modifier.padding(horizontal = 16.dp, vertical = 6.dp)
    }
    AnimatedVisibility(
        visible = errorText.isNotEmpty(),
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(180)),
        modifier = baseModifier,
    ) {
        LiquidGlassSurface(
            cornerRadius = 16.dp,
            tintColor = Color(0xFF3A1218),
            tintAlpha = if (opaqueSurface) 0.99f else 0.92f,
            borderAlpha = 0.48f,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = errorText,
                    color = Color(0xFFFFD8D8),
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = "Dismiss",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun MochyBottomDock(
    state: MochyUiState,
    positionMsFlow: StateFlow<Long>,
    navItems: List<NavTabItem>,
    activeTab: Int,
    homeReveal: Float,
    hideThumbForHero: Boolean,
    onArtPositioned: (Rect) -> Unit,
    onOpenNowPlaying: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onOpenQueue: () -> Unit,
    onQualityClick: () -> Unit,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = homeReveal }
            .background(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.22f to Color(0x7007090F),
                    0.56f to Color(0xC207090F),
                    1.0f to Color(0xEE07090F),
                ),
            )
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.currentTrack != null) {
            MiniPlayerBar(
                state = state,
                positionMsFlow = positionMsFlow,
                hideThumbForHero = hideThumbForHero,
                onArtPositioned = onArtPositioned,
                onOpen = onOpenNowPlaying,
                onPlayPause = onPlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                onOpenQueue = onOpenQueue,
                onQualityClick = onQualityClick,
            )
        }
        GlassPillBar(
            items = navItems,
            selectedIndex = activeTab,
            onSelect = onSelectTab,
        )
    }
}

internal data class LyricsPageState(
    val page: String,
    val lyricsArmed: Boolean,
)

internal fun onLyricsButtonTap(
    currentPage: String,
    lyricsArmed: Boolean,
    hasUsableLyrics: Boolean,
    isLoading: Boolean = false,
): LyricsPageState = when (currentPage) {
    "queue" -> if (hasUsableLyrics) {
        LyricsPageState(page = "lyrics", lyricsArmed = true)
    } else {
        LyricsPageState(page = "queue", lyricsArmed = !lyricsArmed)
    }
    "artwork" -> if (hasUsableLyrics) {
        LyricsPageState(page = "lyrics", lyricsArmed = true)
    } else {
        LyricsPageState(page = "artwork", lyricsArmed = !lyricsArmed)
    }
    "lyrics" -> LyricsPageState(page = "artwork", lyricsArmed = false)
    else -> LyricsPageState(page = currentPage, lyricsArmed = if (isLoading) !lyricsArmed else lyricsArmed)
}

internal fun onQueueButtonTap(
    currentPage: String,
    lyricsArmed: Boolean,
    hasUsableLyrics: Boolean,
): LyricsPageState = if (currentPage == "queue") {
    val backPage = if (lyricsArmed && hasUsableLyrics) "lyrics" else "artwork"
    LyricsPageState(page = backPage, lyricsArmed = lyricsArmed)
} else {
    LyricsPageState(page = "queue", lyricsArmed = lyricsArmed)
}

internal fun onTrackOrLyricsChanged(
    currentPage: String,
    lyricsArmed: Boolean,
    hasUsableLyrics: Boolean,
    isLoading: Boolean,
): String = when {
    currentPage == "queue" -> "queue"
    hasUsableLyrics && lyricsArmed -> "lyrics"
    !isLoading && !hasUsableLyrics -> "artwork"
    !lyricsArmed -> "artwork"
    else -> currentPage
}
