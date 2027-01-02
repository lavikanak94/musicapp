package com.mochy.android.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.mochy.android.online.StreamHeadersRegistry
import com.mochy.android.online.StreamHttpHeaders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.ref.WeakReference

enum class VideoRecoveryAction {
    IGNORE_STALE,
    RETRY_VIDEO,
    FALLBACK_AUDIO,
}

/**
 * Pure ownership, slot, and recovery guards ensuring safe `TextureView` handoffs,
 * instant frame-0 16:9 video slots, and bounded mid-stream video recovery.
 */
object VideoSurfaceOwnership {
    fun shouldClearSurface(currentOwnerToken: Int, detachingToken: Int): Boolean =
        currentOwnerToken != 0 && currentOwnerToken == detachingToken

    fun formatResolutionBadge(isAuto: Boolean, resolutionLabel: String): String = when {
        resolutionLabel.isBlank() -> if (isAuto) "Auto" else ""
        isAuto -> "Auto • $resolutionLabel"
        else -> resolutionLabel
    }

    /**
     * Resolves the UI quality pill label without ever flashing back to a stale lower resolution
     * after the user explicitly selects a target (e.g. `1080p`).
     */
    fun formatPillLabel(
        isAuto: Boolean,
        selectedHeight: Int?,
        activeHeight: Int,
        fallbackLabel: String,
        isSwitching: Boolean,
        switchingTargetLabel: String,
    ): String = when {
        isSwitching && switchingTargetLabel.isNotBlank() -> switchingTargetLabel
        !isAuto && selectedHeight != null && selectedHeight > 0 -> "${selectedHeight}p"
        isAuto && activeHeight > 0 -> "Auto • ${activeHeight}p"
        else -> formatResolutionBadge(isAuto, fallbackLabel)
    }

    /**
     * Resolves the Auto row subtitle in `VideoQualitySheet`, preferring the live rendered
     * video height over any stale/initial track label (e.g. an early `144p` manifest pick).
     */
    fun resolveAutoSheetLabel(activeHeight: Int, fallbackLabel: String): String = when {
        activeHeight > 0 -> "${activeHeight}p"
        else -> fallbackLabel
    }

    /** True immediately on frame 0 when a track prefers video and user has not chosen Audio only. */
    fun shouldUseVideoSlot(preferVideo: Boolean, userSelectedAudioOnly: Boolean): Boolean =
        preferVideo && !userSelectedAudioOnly

    /** Bounded mid-stream recovery state machine rejecting stale callbacks from previous tracks. */
    fun decideVideoRecovery(
        activeGeneration: Long,
        eventGeneration: Long,
        retryCount: Int,
        maxRetries: Int = 2,
    ): VideoRecoveryAction = when {
        activeGeneration != eventGeneration -> VideoRecoveryAction.IGNORE_STALE
        retryCount < maxRetries -> VideoRecoveryAction.RETRY_VIDEO
        else -> VideoRecoveryAction.FALLBACK_AUDIO
    }

    /** Distinguishes discrete HLS manifest/segment GET URLs from progressive byte-range streams. */
    fun isHlsManifestOrSegmentUrl(url: String): Boolean {
        val u = url.lowercase()
        return u.contains("hls_variant") ||
            u.contains("hls_playlist") ||
            u.contains("/api/manifest/") ||
            u.contains(".m3u8") ||
            u.contains(".ts?") ||
            u.endsWith(".ts")
    }

    /** Auto-hide controls strictly while visible, playing, and idle (no buffering/scrubbing/sheet/switching). */
    fun shouldAutoHideVideoControls(
        visible: Boolean,
        isPlaying: Boolean,
        isBuffering: Boolean,
        isScrubbing: Boolean,
        isQualitySheetOpen: Boolean,
        isSwitchingQuality: Boolean,
    ): Boolean = visible && isPlaying && !isBuffering && !isScrubbing && !isQualitySheetOpen && !isSwitchingQuality

    fun nextTapToggleState(currentlyVisible: Boolean): Boolean = !currentlyVisible

    /** True when the video launcher should stop/clear directly on ExoPlayer to avoid Binder IPC races. */
    fun shouldUseDirectVideoStop(preferVideo: Boolean, hasDirectPlayer: Boolean): Boolean =
        preferVideo && hasDirectPlayer

    fun shouldAcceptHiddenOverlayClick(controlsVisible: Boolean): Boolean = controlsVisible
}

data class VideoPlaybackState(
    val isVideoActive: Boolean = false,
    val isHlsStream: Boolean = false,
    val activeTrackId: Long = 0L,
    val activeGeneration: Long = 0L,
    val hasRenderedFirstFrame: Boolean = false,
    val activeSurfaceToken: Int = 0,
    val renderedSurfaceToken: Int = 0,
    val activeVideoItag: Int = 0,
    val resolutionLabel: String = "",
    val availableHeights: List<Int> = emptyList(),
    val isAutoQuality: Boolean = true,
    val selectedQualityHeight: Int? = null,
    val isSwitchingQuality: Boolean = false,
    val switchingTargetLabel: String = "",
    val aspectRatio: Float = 16f / 9f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isFullscreen: Boolean = false,
    val isMuted: Boolean = false,
    val isBuffering: Boolean = false,
    val bufferedPositionMs: Long = 0L,
    val hlsAudioBitrateBps: Int = 0,
) {
    /** True only when the currently attached `TextureView` has actually received a video frame. */
    fun isSurfaceReady(token: Int): Boolean =
        token != 0 && token == activeSurfaceToken && renderedSurfaceToken == token
}

data class VideoHlsStreamSpec(
    val trackId: Long,
    val generation: Long,
    val displayMediaItem: MediaItem,
    val masterUrl: String,
    val userAgent: String,
    val resolutionLabel: String,
    val availableHeights: List<Int>,
    val isAutoQuality: Boolean,
    val selectedQualityHeight: Int?,
    val maxCapHeight: Int,
    val aspectRatio: Float,
    val audioBitrateBps: Int = 0,
    val startPositionMs: Long = 0L,
    val playWhenReady: Boolean = true,
)

data class VideoStreamSpec(
    val trackId: Long,
    val generation: Long = 0L,
    val displayMediaItem: MediaItem,
    val videoUrl: String,
    val videoUserAgent: String,
    val videoItag: Int = 0,
    val audioUrl: String,
    val audioUserAgent: String,
    val resolutionLabel: String,
    val availableHeights: List<Int>,
    val isAutoQuality: Boolean,
    val selectedQualityHeight: Int?,
    val width: Int,
    val height: Int,
    val aspectRatio: Float,
    val startPositionMs: Long = 0L,
    val playWhenReady: Boolean = true,
)

/**
 * Coordinates ExoPlayer video surface ownership, HLS full-length playback, and adaptive video+audio
 * `MergingMediaSource` fallback on the existing Android 8–13 safe [AudioHttpTransport] stack.
 */
@UnstableApi
object VideoPlaybackBridge {
    private val _state = MutableStateFlow(VideoPlaybackState())
    val state: StateFlow<VideoPlaybackState> = _state.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var playerRef: WeakReference<ExoPlayer>? = null
    private var appContextRef: WeakReference<Context>? = null
    private var transportRef: WeakReference<AudioHttpTransport>? = null
    private var activeTextureViewRef: WeakReference<TextureView>? = null
    private var nextToken: Int = 1
    private var currentOwnerToken: Int = 0
    private var preMuteVolume: Float = 1.0f

    private val videoListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            if (_state.value.isVideoActive) {
                val tok = currentOwnerToken
                _state.update {
                    it.copy(
                        hasRenderedFirstFrame = true,
                        renderedSurfaceToken = if (tok != 0) tok else it.renderedSurfaceToken,
                        isSwitchingQuality = false,
                        switchingTargetLabel = "",
                    )
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!_state.value.isVideoActive) return
            _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!_state.value.isVideoActive || !_state.value.isHlsStream) return
            val activeVideoFmt = tracks.groups
                .asSequence()
                .filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                .flatMap { grp ->
                    (0 until grp.length).asSequence()
                        .filter { grp.isTrackSelected(it) }
                        .map { grp.getTrackFormat(it) }
                }
                .firstOrNull()
            val activeAudioBps = tracks.groups
                .asSequence()
                .filter { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                .flatMap { grp ->
                    (0 until grp.length).asSequence()
                        .filter { grp.isTrackSelected(it) }
                        .map { grp.getTrackFormat(it) }
                }
                .map { it.bitrate }
                .firstOrNull { it > 0 } ?: 0
            _state.update { cur ->
                val vH = activeVideoFmt?.height ?: 0
                val vW = activeVideoFmt?.width ?: 0
                // In manual mode never let a transient lower segment overwrite the user's selected label.
                val nextLabel = if (!cur.isAutoQuality && cur.selectedQualityHeight != null) {
                    "${cur.selectedQualityHeight}p"
                } else if (vH > 0) {
                    "${vH}p"
                } else {
                    cur.resolutionLabel
                }
                val reachedTarget = cur.isAutoQuality || cur.selectedQualityHeight == null || vH == cur.selectedQualityHeight
                val nextAudioBps = if (activeAudioBps > 0 && cur.hlsAudioBitrateBps <= 0) activeAudioBps else cur.hlsAudioBitrateBps
                cur.copy(
                    resolutionLabel = nextLabel,
                    videoWidth = if (vW > 0) vW else cur.videoWidth,
                    videoHeight = if (vH > 0) vH else cur.videoHeight,
                    hlsAudioBitrateBps = nextAudioBps,
                    isSwitchingQuality = if (reachedTarget) false else cur.isSwitchingQuality,
                    switchingTargetLabel = if (reachedTarget) "" else cur.switchingTargetLabel,
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (!_state.value.isVideoActive) return
            if (videoSize.width > 0 && videoSize.height > 0) {
                val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio / videoSize.height.toFloat())
                    .coerceIn(0.5f, 2.5f)
                val cur = _state.value
                android.util.Log.i(
                    "MochyStream",
                    "hls-video-size w=${videoSize.width} h=${videoSize.height} auto=${cur.isAutoQuality} selected=${cur.selectedQualityHeight ?: "auto"}",
                )
                val reachedTarget = cur.isAutoQuality || cur.selectedQualityHeight == null || videoSize.height == cur.selectedQualityHeight
                _state.update {
                    it.copy(
                        videoWidth = videoSize.width,
                        videoHeight = videoSize.height,
                        resolutionLabel = if (it.isAutoQuality || reachedTarget) "${videoSize.height}p" else it.resolutionLabel,
                        aspectRatio = ratio,
                        isSwitchingQuality = if (reachedTarget) false else it.isSwitchingQuality,
                        switchingTargetLabel = if (reachedTarget) "" else it.switchingTargetLabel,
                    )
                }
            }
        }
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action()
        else mainHandler.post(action)
    }

    internal fun attachService(player: ExoPlayer, appContext: Context, transport: AudioHttpTransport) {
        playerRef = WeakReference(player)
        appContextRef = WeakReference(appContext.applicationContext)
        transportRef = WeakReference(transport)
        player.addListener(videoListener)
    }

    fun detachService() {
        val player = playerRef?.get()
        player?.removeListener(videoListener)
        activeTextureViewRef?.get()?.let { tv ->
            player?.clearVideoTextureView(tv)
        }
        activeTextureViewRef = null
        currentOwnerToken = 0
        playerRef = null
        appContextRef = null
        transportRef = null
        _state.value = VideoPlaybackState()
    }

    /**
     * Stops and clears the in-process ExoPlayer directly so a cached `playHlsVideo()` call
     * cannot be wiped out by a delayed asynchronous `MediaController.clearMediaItems()` IPC.
     */
    fun stopAndClearDirect(): Boolean {
        val player = playerRef?.get() ?: return false
        runOnMain {
            player.stop()
            player.clearMediaItems()
        }
        return true
    }

    /** Reserves the rounded 16:9 video slot immediately on frame 0 while the stream resolves. */
    fun prepareLoadingVideoSlot(trackId: Long, generation: Long, aspectRatio: Float = 16f / 9f) {
        _state.update { cur ->
            VideoPlaybackState(
                isVideoActive = true,
                isHlsStream = false,
                activeTrackId = trackId,
                activeGeneration = generation,
                hasRenderedFirstFrame = false,
                aspectRatio = aspectRatio.coerceIn(16f / 9f, 2.1f),
                isFullscreen = cur.isFullscreen,
                isMuted = cur.isMuted,
                isBuffering = true,
            )
        }
    }

    fun attachTextureView(textureView: TextureView, existingToken: Int = 0): Int {
        val token = if (existingToken != 0 && activeTextureViewRef?.get() === textureView && currentOwnerToken == existingToken) {
            existingToken
        } else {
            nextToken++
        }
        runOnMain {
            val player = playerRef?.get() ?: return@runOnMain
            val prev = activeTextureViewRef?.get()
            if (prev === textureView && currentOwnerToken == token) {
                return@runOnMain
            }
            activeTextureViewRef = WeakReference(textureView)
            currentOwnerToken = token
            _state.update {
                it.copy(
                    activeSurfaceToken = token,
                    renderedSurfaceToken = 0,
                )
            }
            player.setVideoTextureView(textureView)
            if (!player.isPlaying &&
                player.playbackState != Player.STATE_IDLE &&
                player.playbackState != Player.STATE_ENDED
            ) {
                mainHandler.postDelayed({
                    val cur = playerRef?.get() ?: return@postDelayed
                    if (currentOwnerToken == token &&
                        _state.value.renderedSurfaceToken != token &&
                        !cur.isPlaying &&
                        cur.playbackState != Player.STATE_IDLE &&
                        cur.playbackState != Player.STATE_ENDED
                    ) {
                        cur.seekTo(cur.currentPosition.coerceAtLeast(0L))
                    }
                }, 140L)
            }
        }
        return token
    }

    fun detachTextureView(textureView: TextureView, ownerToken: Int) {
        runOnMain {
            if (!VideoSurfaceOwnership.shouldClearSurface(currentOwnerToken, ownerToken)) {
                return@runOnMain
            }
            val current = activeTextureViewRef?.get()
            if (current === textureView) {
                playerRef?.get()?.clearVideoTextureView(textureView)
                activeTextureViewRef = null
                currentOwnerToken = 0
                _state.update {
                    it.copy(
                        activeSurfaceToken = 0,
                        renderedSurfaceToken = 0,
                    )
                }
            }
        }
    }

    /** Primary full-length HLS video playback (zero mid-stream 5.5 MiB / 13.2 MiB 403 cutoffs). */
    fun playHlsVideo(spec: VideoHlsStreamSpec, onStarted: (() -> Unit)? = null): Boolean {
        val player = playerRef?.get() ?: return false
        val appContext = appContextRef?.get() ?: return false
        val transport = transportRef?.get() ?: return false
        StreamHeadersRegistry.register(
            spec.masterUrl,
            StreamHttpHeaders(userAgent = spec.userAgent),
        )
        runOnMain {
            val dataSourceFactory = DefaultDataSource.Factory(
                appContext,
                PerUrlHeadersDataSourceFactory(transport),
            )
            val hlsFactory = HlsMediaSource.Factory(dataSourceFactory)
                .setLoadErrorHandlingPolicy(MochyLoadErrorHandlingPolicy())
            val hlsItem = spec.displayMediaItem.buildUpon()
                .setUri(spec.masterUrl)
                .build()
            val mediaSource = hlsFactory.createMediaSource(hlsItem)
            val maxH = (spec.selectedQualityHeight ?: spec.maxCapHeight).coerceIn(144, 2160)
            val minH = spec.selectedQualityHeight?.coerceIn(144, 2160) ?: 0
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .setMinVideoSize(0, minH)
                .setMaxVideoSize(Int.MAX_VALUE, maxH)
                .setForceHighestSupportedBitrate(!spec.isAutoQuality && spec.selectedQualityHeight != null)
                .build()
            _state.update { cur ->
                cur.copy(
                    isVideoActive = true,
                    isHlsStream = true,
                    activeTrackId = spec.trackId,
                    activeGeneration = spec.generation,
                    hasRenderedFirstFrame = false,
                    renderedSurfaceToken = 0,
                    activeVideoItag = maxH,
                    resolutionLabel = spec.resolutionLabel,
                    availableHeights = spec.availableHeights,
                    isAutoQuality = spec.isAutoQuality,
                    selectedQualityHeight = spec.selectedQualityHeight,
                    aspectRatio = spec.aspectRatio,
                    isBuffering = true,
                    hlsAudioBitrateBps = spec.audioBitrateBps,
                )
            }
            player.setMediaSource(mediaSource, spec.startPositionMs.coerceAtLeast(0L))
            player.prepare()
            player.playWhenReady = spec.playWhenReady
            activeTextureViewRef?.get()?.let { tv -> player.setVideoTextureView(tv) }
            onStarted?.invoke()
        }
        return true
    }

    /**
     * Switches HLS quality via `TrackSelectionOverride` (when an exact track matches) and
     * `TrackSelectionParameters`, flushing the buffered segment at the current position when
     * the rendered height differs so manual locks (e.g. `1080p`) render promptly.
     */
    fun applyHlsQualitySelection(
        isAuto: Boolean,
        selectedHeight: Int?,
        maxCapHeight: Int,
        targetLabel: String,
    ): Boolean {
        val player = playerRef?.get() ?: return false
        val maxH = (if (isAuto) maxCapHeight else selectedHeight ?: maxCapHeight).coerceIn(144, 2160)
        val minH = if (isAuto || selectedHeight == null) 0 else selectedHeight.coerceIn(144, 2160)
        runOnMain {
            val builder = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .setMinVideoSize(0, minH)
                .setMaxVideoSize(Int.MAX_VALUE, maxH)
                .setForceHighestSupportedBitrate(!isAuto && selectedHeight != null)
            var exactOverrideApplied = false
            if (!isAuto && selectedHeight != null) {
                val match = findVideoTrackOverride(player.currentTracks, maxH)
                if (match != null) {
                    builder.addOverride(match)
                    exactOverrideApplied = true
                }
            }
            player.trackSelectionParameters = builder.build()
            val curHeight = _state.value.videoHeight
            val curPos = player.currentPosition.coerceAtLeast(0L)
            val needFlush = !isAuto &&
                selectedHeight != null &&
                curHeight != maxH &&
                player.playbackState != Player.STATE_IDLE &&
                player.playbackState != Player.STATE_ENDED
            _state.update { cur ->
                cur.copy(
                    isAutoQuality = isAuto,
                    selectedQualityHeight = if (isAuto) null else selectedHeight,
                    activeVideoItag = maxH,
                    resolutionLabel = if (!isAuto && selectedHeight != null) "${selectedHeight}p" else cur.resolutionLabel,
                    isSwitchingQuality = true,
                    switchingTargetLabel = targetLabel,
                )
            }
            if (needFlush) {
                player.seekTo(curPos)
            }
            android.util.Log.i(
                "MochyStream",
                "hls-quality-apply auto=$isAuto target=${selectedHeight ?: "auto"} maxH=$maxH override=$exactOverrideApplied flush=$needFlush curH=$curHeight pos=$curPos",
            )
        }
        return true
    }

    private fun findVideoTrackOverride(tracks: Tracks, targetHeight: Int): TrackSelectionOverride? {
        var bestGroup: TrackGroup? = null
        var bestIndex = -1
        var bestBitrate = -1
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val fmt = group.getTrackFormat(i)
                if (fmt.height == targetHeight) {
                    val bps = fmt.bitrate.coerceAtLeast(0)
                    if (bestGroup == null || bps > bestBitrate) {
                        bestGroup = group.mediaTrackGroup
                        bestIndex = i
                        bestBitrate = bps
                    }
                }
            }
        }
        return bestGroup?.let { TrackSelectionOverride(it, bestIndex) }
    }

    /** Fallback progressive adaptive video+audio `MergingMediaSource`. */
    fun playMergedVideo(spec: VideoStreamSpec, onStarted: (() -> Unit)? = null): Boolean {
        val player = playerRef?.get() ?: return false
        val appContext = appContextRef?.get() ?: return false
        val transport = transportRef?.get() ?: return false
        StreamHeadersRegistry.register(
            spec.videoUrl,
            StreamHttpHeaders(userAgent = spec.videoUserAgent),
        )
        StreamHeadersRegistry.register(
            spec.audioUrl,
            StreamHttpHeaders(userAgent = spec.audioUserAgent),
        )
        runOnMain {
            val dataSourceFactory = DefaultDataSource.Factory(
                appContext,
                PerUrlHeadersDataSourceFactory(transport),
            )
            val progressiveFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
                .setLoadErrorHandlingPolicy(MochyLoadErrorHandlingPolicy())
            val videoItem = MediaItem.Builder()
                .setUri(spec.videoUrl)
                .build()
            val audioItem = spec.displayMediaItem.buildUpon()
                .setUri(spec.audioUrl)
                .build()
            val merged = MergingMediaSource(
                progressiveFactory.createMediaSource(videoItem),
                progressiveFactory.createMediaSource(audioItem),
            )
            // Reset any prior HLS min/max constraints or manual overrides.
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .clearVideoSizeConstraints()
                .build()
            _state.update { cur ->
                cur.copy(
                    isVideoActive = true,
                    isHlsStream = false,
                    activeTrackId = spec.trackId,
                    activeGeneration = spec.generation,
                    hasRenderedFirstFrame = false,
                    renderedSurfaceToken = 0,
                    activeVideoItag = spec.videoItag,
                    resolutionLabel = spec.resolutionLabel,
                    availableHeights = spec.availableHeights,
                    isAutoQuality = spec.isAutoQuality,
                    selectedQualityHeight = spec.selectedQualityHeight,
                    aspectRatio = spec.aspectRatio,
                    videoWidth = spec.width,
                    videoHeight = spec.height,
                    isBuffering = true,
                )
            }
            player.setMediaSource(merged, spec.startPositionMs.coerceAtLeast(0L))
            player.prepare()
            player.playWhenReady = spec.playWhenReady
            activeTextureViewRef?.get()?.let { tv ->
                player.setVideoTextureView(tv)
            }
            onStarted?.invoke()
        }
        return true
    }

    fun setSwitchingQuality(switching: Boolean, targetLabel: String = "") {
        _state.update {
            it.copy(
                isSwitchingQuality = switching,
                switchingTargetLabel = if (switching) targetLabel else "",
            )
        }
    }

    fun updateBufferedPosition(bufferedMs: Long) {
        if (!_state.value.isVideoActive) return
        val safe = bufferedMs.coerceAtLeast(0L)
        if (_state.value.bufferedPositionMs != safe) {
            _state.update { it.copy(bufferedPositionMs = safe) }
        }
    }

    fun livePositionMs(): Long = runCatching { playerRef?.get()?.currentPosition ?: -1L }.getOrDefault(-1L)

    fun togglePlayPauseDirect(): Boolean {
        val player = playerRef?.get() ?: return false
        runOnMain {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
                player.play()
            } else if (player.playWhenReady) {
                player.pause()
            } else {
                player.play()
            }
        }
        return true
    }

    fun seekDirect(positionMs: Long): Boolean {
        val player = playerRef?.get() ?: return false
        val safe = positionMs.coerceAtLeast(0L)
        runOnMain { player.seekTo(safe) }
        return true
    }

    fun clearVideo() {
        runOnMain {
            val player = playerRef?.get()
            activeTextureViewRef?.get()?.let { tv ->
                player?.clearVideoTextureView(tv)
            }
            activeTextureViewRef = null
            currentOwnerToken = 0
            player?.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .clearVideoSizeConstraints()
                .build()
            if (_state.value.isMuted) {
                player?.volume = preMuteVolume
            }
            _state.value = VideoPlaybackState()
        }
    }

    fun setFullscreen(enabled: Boolean) {
        _state.update { it.copy(isFullscreen = enabled && it.isVideoActive) }
    }

    fun toggleMute() {
        runOnMain {
            val player = playerRef?.get() ?: return@runOnMain
            val currentlyMuted = _state.value.isMuted
            if (currentlyMuted) {
                player.volume = preMuteVolume.coerceIn(0f, 1f)
                _state.update { it.copy(isMuted = false) }
            } else {
                preMuteVolume = player.volume.coerceIn(0.05f, 1f)
                player.volume = 0f
                _state.update { it.copy(isMuted = true) }
            }
        }
    }
}
