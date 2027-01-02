package com.mochy.android.ui

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.mochy.android.data.FollowedArtist
import com.mochy.android.data.FormatBadge
import com.mochy.android.data.MediaScanner
import com.mochy.android.data.MochyDatabase
import com.mochy.android.data.MochySettings
import com.mochy.android.data.RecentSearchEntry
import com.mochy.android.data.SavedPlaylist
import com.mochy.android.data.SettingsStore
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LyricsRepository
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.hasUsableLyrics
import com.mochy.android.online.AccountProfile
import com.mochy.android.online.ArtistRelease
import com.mochy.android.online.ArtistSummary
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.LocalTrackMatcher
import com.mochy.android.online.OnlineAlbumPage
import com.mochy.android.online.OnlineArtistPage
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.online.OnlineShelf
import com.mochy.android.online.ResolvedStream
import com.mochy.android.online.SearchCategory
import com.mochy.android.online.SearchTabResults
import com.mochy.android.online.StreamRecovery
import com.mochy.android.online.ResolvedVideoSource
import com.mochy.android.online.VideoQualityOption
import com.mochy.android.online.VideoStreamSelector
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.online.YouTubeMusicClient
import com.mochy.android.playback.AudioDspBridge
import com.mochy.android.playback.MochyPlaybackService
import com.mochy.android.playback.NextTrackPreloader
import com.mochy.android.playback.PlaybackHistoryState
import com.mochy.android.playback.VideoHlsStreamSpec
import com.mochy.android.playback.VideoPlaybackBridge
import com.mochy.android.playback.VideoRecoveryAction
import com.mochy.android.playback.VideoStreamSpec
import com.mochy.android.playback.VideoSurfaceOwnership
import com.mochy.android.playback.PlaybackTransportBridge
import com.mochy.android.playback.PreloadTargetSelector
import com.mochy.android.playback.PreloadedHeadCache
import com.mochy.android.playback.QueueLogic
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.playback.StepNextResult
import com.mochy.android.playback.StepPreviousResult
import com.mochy.android.ui.theme.ArtworkPaletteExtractor
import com.mochy.android.ui.theme.MosaicPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Immutable UI state — excludes 20 Hz `positionMs` so the main UI tree does not recompose per tick.
 */
data class MochyUiState(
    val tracks: List<Track> = emptyList(),
    // Distinct User Queue ("Up Next") vs Infinite Automix ("Automix ∞")
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    // Ordered session Back stack (oldest -> newest, capped at QueueLogic.MAX_PLAYED_HISTORY).
    val playedHistory: List<Track> = emptyList(),
    val automixTracks: List<Track> = emptyList(),
    val automixLoading: Boolean = false,
    val currentTrack: Track? = null,
    val artwork: Bitmap? = null,
    val palette: MosaicPalette = MosaicPalette(),
    val isPlaying: Boolean = false,
    val isPlayIntended: Boolean = false,
    val isScanning: Boolean = false,
    val isEnded: Boolean = false,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val lyrics: ParsedLyrics? = null,
    val lyricsLoading: Boolean = false,
    val lyricsMessage: String = "",
    val lyricOffsetMs: Long = 0L,
    val searchQuery: String = "",
    val statusError: String = "",
    // Persistence
    val likedTracks: List<Track> = emptyList(),
    val likedKeys: Set<String> = emptySet(),
    val followedArtists: List<FollowedArtist> = emptyList(),
    val followedArtistIds: Set<String> = emptySet(),
    val savedPlaylists: List<SavedPlaylist> = emptyList(),
    val history: List<Track> = emptyList(),
    val recentSearches: List<RecentSearchEntry> = emptyList(),
    val settings: MochySettings = MochySettings(),
    val onlineCacheBytes: Long = 0L,
    val openLocalPlaylist: SavedPlaylist? = null,
    val openLocalPlaylistTracks: List<Track> = emptyList(),
    // Signed-in YouTube Music
    val ytSignedIn: Boolean = false,
    val ytAccountName: String = "",
    val ytAccountHandle: String = "",
    val ytAccountAvatarUrl: String = "",
    val ytAccounts: List<AccountProfile> = emptyList(),
    val ytPlaylists: List<OnlinePlaylist> = emptyList(),
    val ytHomeShelves: List<OnlineShelf> = emptyList(),
    val ytHomeLoading: Boolean = false,
    val selectedSearchCategory: SearchCategory = SearchCategory.TOP_RESULTS,
    val ytSearchResults: List<Track> = emptyList(),
    val ytArtistResults: List<ArtistSummary> = emptyList(),
    val ytAlbumResults: List<ArtistRelease> = emptyList(),
    val ytPlaylistResults: List<OnlinePlaylist> = emptyList(),
    val ytVideoResults: List<Track> = emptyList(),
    val ytSearchLoading: Boolean = false,
    val ytSearchError: String = "",
    val selectedMoodFilter: String = "",
    val openPlaylist: OnlinePlaylist? = null,
    val openAlbumPage: OnlineAlbumPage? = null,
    val openPlaylistTracks: List<Track> = emptyList(),
    val openPlaylistLoading: Boolean = false,
    val artistStack: ArtistNavStack = ArtistNavStack(),
    val artistPage: OnlineArtistPage? = null,
    val artistLoading: Boolean = false,
    val artistError: String = "",
    val isResolvingStream: Boolean = false,
    // $0 Lossless FLAC sources (Internet Archive & OpenSubsonic)
    val losslessSettings: com.mochy.android.lossless.LosslessSettings = com.mochy.android.lossless.LosslessSettings(),
    val subsonicTesting: Boolean = false,
    val subsonicStatusOk: Boolean = false,
    val subsonicStatusMessage: String = "",
    val losslessSearchMode: String = "youtube", // "youtube" | "archive" | "subsonic"
    val archiveSearchResults: List<Track> = emptyList(),
    val archiveSearchLoading: Boolean = false,
    val subsonicSearchResults: List<Track> = emptyList(),
    val subsonicSearchLoading: Boolean = false,
)

class MochyViewModel(application: Application) : AndroidViewModel(application) {
    private val auth = YouTubeAuthManager(application)
    private val db = MochyDatabase(application)
    private val settingsStore = SettingsStore(application)
    private val losslessSettingsStore = com.mochy.android.lossless.LosslessSettingsStore(application)
    private val archiveSource = com.mochy.android.lossless.InternetArchiveSource()
    private val subsonicSource = com.mochy.android.lossless.OpenSubsonicSource(
        configProvider = { losslessSettingsStore.settings.value.subsonic },
    )
    private val losslessResolver = com.mochy.android.lossless.LosslessSourceResolver(
        subsonicSource = subsonicSource,
        preferLocalLossless = { settingsStore.settings.value.preferLocalLosslessMatch },
        wifiOnlyLossless = { losslessSettingsStore.settings.value.wifiOnlyLossless },
        isMeteredConnection = {
            val cm = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
            cm?.isActiveNetworkMetered ?: false
        },
    )
    private var losslessSearchJob: Job? = null
    private var activeScrobbledSongId: String = ""

    private val _state = MutableStateFlow(
        MochyUiState(
            ytSignedIn = auth.isSignedIn(),
            settings = settingsStore.settings.value,
            losslessSettings = losslessSettingsStore.settings.value,
        ),
    )
    val state: StateFlow<MochyUiState> = _state.asStateFlow()

    // Dedicated high-frequency flow read by Scrubber, 2 dp progress bar, and active lyric sweep.
    private val _positionMs = MutableStateFlow(0L)
    val positionMsFlow: StateFlow<Long> = _positionMs.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var enrichJob: Job? = null
    private var searchJob: Job? = null
    private val searchTabJobs = mutableMapOf<SearchCategory, Job>()
    private val searchTokens = mutableMapOf<SearchCategory, Long>()
    private val searchTabCache = object : LinkedHashMap<SearchCacheKey, SearchTabResults>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SearchCacheKey, SearchTabResults>?): Boolean =
            size > 48
    }
    private var artistJob: Job? = null
    private val artistGuard = ArtistRequestGuard()
    private val artistCache = ArtistPageCache(maxEntries = 16)
    private var automixJob: Job? = null
    private var officialAudioJob: Job? = null
    private var officialAudioToken: Long = 0L
    private var videoQualityTimeoutJob: Job? = null
    private var videoGeneration: Long = 0L
    private var videoRetryCount: Int = 0
    private var userSelectedAudioOnlyTrackId: Long = 0L
    private var lastVideoAudioStream: ResolvedStream? = null
    private var lastCachedSwitchOption: VideoQualityOption? = null
    private var cachedSwitchRetriedFresh: Boolean = false
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private var lastWorkingVideoSpec: VideoStreamSpec? = null
    private var errorClearJob: Job? = null
    private data class PendingPlayRequest(
        val tracks: List<Track>,
        val startIndex: Int,
        val preserveAutomix: Boolean,
        val startPositionMs: Long,
        val pushCurrentToHistory: Boolean,
        val explicitHistory: List<Track>?,
    )

    private val transportCallbacks = PlaybackTransportBridge.HandlerCallbacks(
        hasCurrent = { _state.value.currentTrack != null },
        hasPrevious = { _state.value.playedHistory.isNotEmpty() || _state.value.queueIndex > 0 },
        hasNext = {
            val cur = _state.value
            (cur.queueIndex + 1 in cur.queue.indices) || (cur.settings.upNextAutoplay && cur.automixTracks.isNotEmpty())
        },
        onPrevious = { previous() },
        onNext = { next() },
    )

    private var pendingPlayRequest: PendingPlayRequest? = null
    private var pendingRestorePositionMs: Long = 0L
    private var pendingRestoreTrackKey: String = ""
    private var awaitingReadyAfterResolve: Boolean = false
    private var lastPrepareAtMs: Long = 0L
    private var lastTrackTapAtMs: Long = 0L
    private var lastPreloadHitAtMs: Long = 0L
    private val trackById = mutableMapOf<String, Track>()
    private var lastQueueSaveMs: Long = 0L
    private val dbCloseLock = Any()
    @Volatile
    private var isCleared: Boolean = false
    private var automixContinuation: String = ""
    private var automixSeedVideoId: String = ""
    private var lastActivatedKey: String = ""

    private fun trackKey(track: Track?): String = when {
        track == null -> ""
        track.ytVideoId.isNotEmpty() -> "yt:${track.ytVideoId}"
        else -> "id:${track.id}:${track.uriString}"
    }

    private val recovery = PlaybackRecoveryController(
        scope = viewModelScope,
        trackKeyOf = ::trackKey,
        currentTrackKey = { trackKey(_state.value.currentTrack) },
        allowLowBandwidthFallback = { settingsStore.settings.value.allowLowBandwidthFallback },
        currentPositionMs = { controller?.currentPosition ?: 0L },
        onResolvingChanged = { resolving ->
            _state.update { it.copy(isResolvingStream = resolving, isEnded = if (resolving) false else it.isEnded) }
        },
        onStartResolvedStream = ::startResolvedStream,
        onError = ::showTransientError,
    )

    private val preloader = NextTrackPreloader(
        scope = viewModelScope,
        allowLowBandwidthFallback = { settingsStore.settings.value.allowLowBandwidthFallback },
        allowLyricsOnline = { settingsStore.settings.value.lyricsOnlineEnabled },
        currentGenerationId = { recovery.currentGenerationId() },
    )

    private fun refreshPreloadAfterReady(reason: String = "") {
        val cur = _state.value
        val target = PreloadTargetSelector.selectNextTarget(
            repeatMode = cur.repeatMode,
            currentTrack = cur.currentTrack,
            queue = cur.queue,
            queueIndex = cur.queueIndex,
            automixEnabled = cur.settings.upNextAutoplay,
            automixTracks = cur.automixTracks,
        )
        if (controller?.playbackState == Player.STATE_READY) {
            preloader.scheduleAfterReady(recovery.currentGenerationId(), target)
        } else if (reason.isNotEmpty()) {
            preloader.cancelAndInvalidate(reason)
        }
    }

    private val lyricsCoordinator = LyricsCoordinator(
        scope = viewModelScope,
        trackKeyOf = ::trackKey,
        currentTrackKey = { trackKey(_state.value.currentTrack) },
        allowOnline = { settingsStore.settings.value.lyricsOnlineEnabled },
        onLoading = { _state.update { it.copy(lyricsLoading = true, lyricsMessage = "") } },
        onLoaded = { key, result ->
            _state.update { cur ->
                if (trackKey(cur.currentTrack) != key) return@update cur
                if (hasUsableLyrics(result)) cur.copy(lyrics = result, lyricsLoading = false, lyricsMessage = "")
                else cur.copy(lyrics = null, lyricsLoading = false, lyricsMessage = "No lyrics for this song")
            }
        },
        onOffsetUpdated = { key, offsetMs ->
            _state.update { cur ->
                if (trackKey(cur.currentTrack) == key) cur.copy(lyricOffsetMs = offsetMs) else cur
            }
        },
    )

    private val playerListener = object : Player.Listener {
        private fun syncPlaybackState(c: Player?) {
            if (c == null) return
            val intended = c.playWhenReady &&
                c.playbackState != Player.STATE_ENDED &&
                c.playbackState != Player.STATE_IDLE
            _state.update { it.copy(isPlaying = c.isPlaying, isPlayIntended = intended) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val c = controller
            syncPlaybackState(c)
            Log.i(TAG, "isPlaying=$isPlaying playWhenReady=${c?.playWhenReady} pos=${c?.currentPosition ?: 0} dur=${c?.duration ?: 0}")
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            syncPlaybackState(controller)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ended = playbackState == Player.STATE_ENDED
            val isReady = playbackState == Player.STATE_READY
            val c = controller
            val intended = c != null && c.playWhenReady &&
                playbackState != Player.STATE_ENDED &&
                playbackState != Player.STATE_IDLE
            val clearResolving = StreamRecovery.shouldClearResolvingOnReady(awaitingReadyAfterResolve, isReady)
            if (clearResolving) {
                awaitingReadyAfterResolve = false
                val now = android.os.SystemClock.elapsedRealtime()
                val prepareMs = if (lastPrepareAtMs > 0L) now - lastPrepareAtMs else -1L
                val tapToReadyMs = if (lastTrackTapAtMs > 0L) now - lastTrackTapAtMs else -1L
                val preloadHitMs = if (lastPreloadHitAtMs > 0L) now - lastPreloadHitAtMs else -1L
                lastPreloadHitAtMs = 0L
                val curTrack = _state.value.currentTrack
                val transitionSuffix = if (preloadHitMs >= 0L) " transitionToReadyMs=$preloadHitMs" else ""
                Log.i(
                    "MochyStream",
                    "ready vid=${curTrack?.ytVideoId.orEmpty()} kbps=${(curTrack?.bitrateBps ?: 0) / 1000} pos=${c?.currentPosition ?: 0} buf=${c?.bufferedPosition ?: 0} dur=${c?.duration ?: 0} prepareToReadyMs=$prepareMs tapToReadyMs=$tapToReadyMs$transitionSuffix",
                )
                if (curTrack?.preferVideo == true && curTrack.id != userSelectedAudioOnlyTrackId) {
                    Log.i("MochyStream", "tapToFirstVideoFrameMs=$tapToReadyMs vid=${curTrack.ytVideoId}")
                }
            }
            if (isReady) {
                refreshPreloadAfterReady("state-ready")
            }
            _state.update {
                it.copy(
                    isEnded = ended,
                    isPlayIntended = intended,
                    isResolvingStream = if (clearResolving) false else it.isResolvingStream,
                )
            }
            val label = when (playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> playbackState.toString()
            }
            Log.i(TAG, "playbackState=$label playWhenReady=${c?.playWhenReady} pos=${c?.currentPosition ?: 0} dur=${c?.duration ?: 0}")
            if (ended) {
                val curTrack = _state.value.currentTrack
                val reported = controller?.currentPosition ?: 0L
                if (curTrack != null && recovery.shouldRecoverPrematureEnd(reported, curTrack)) {
                    Log.w(
                        "MochyStream",
                        "premature-eof vid=${curTrack.ytVideoId} pos=$reported buf=${c?.bufferedPosition ?: 0} dur=${curTrack.durationMs} kbps=${curTrack.bitrateBps / 1000}",
                    )
                    recovery.recoverOnlineStreamAtPosition(curTrack, reason = "PREMATURE_EOF", reportedPosMs = reported)
                } else {
                    handleTrackEnded()
                }
            }
        }

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        override fun onPlayerError(error: PlaybackException) {
            val c = controller
            val curTrack = _state.value.currentTrack
            awaitingReadyAfterResolve = false
            Log.e(TAG, "Playback error: ${error.errorCodeName} ${error.message}")
            Log.w(
                "MochyStream",
                "player-error err=${error.errorCodeName} vid=${curTrack?.ytVideoId.orEmpty()} pos=${c?.currentPosition ?: 0} buf=${c?.bufferedPosition ?: 0} dur=${c?.duration ?: 0} kbps=${(curTrack?.bitrateBps ?: 0) / 1000} msg=${error.message}",
            )
            if (curTrack != null && curTrack.isOnline) {
                if (curTrack.preferVideo && userSelectedAudioOnlyTrackId != curTrack.id) {
                    val vState = VideoPlaybackBridge.state.value
                    val eventGen = vState.activeGeneration
                    val action = VideoSurfaceOwnership.decideVideoRecovery(
                        activeGeneration = videoGeneration,
                        eventGeneration = eventGen,
                        retryCount = videoRetryCount,
                        maxRetries = 2,
                    )
                    val bridgePos = VideoPlaybackBridge.livePositionMs()
                    val savedPosMs = maxOf(
                        c?.currentPosition ?: 0L,
                        if (bridgePos >= 0L) bridgePos else 0L,
                        _positionMs.value,
                    ).coerceAtLeast(0L)
                    when (action) {
                        VideoRecoveryAction.IGNORE_STALE -> {
                            Log.i("MochyStream", "video-recovery skip=stale activeGen=$videoGeneration eventGen=$eventGen vid=${curTrack.ytVideoId}")
                            return
                        }
                        VideoRecoveryAction.RETRY_VIDEO -> {
                            videoRetryCount++
                            val opt = lastCachedSwitchOption
                            Log.w("MochyStream", "video-recovery action=retry attempt=$videoRetryCount/2 vid=${curTrack.ytVideoId} pos=$savedPosMs")
                            retryVideoStreamFresh(
                                curTrack = curTrack,
                                option = opt,
                                savedPosMs = savedPosMs,
                                wasPlaying = _state.value.isPlayIntended || _state.value.isPlaying,
                                gen = videoGeneration,
                            )
                            return
                        }
                        VideoRecoveryAction.FALLBACK_AUDIO -> {
                            lastCachedSwitchOption = null
                            VideoPlaybackBridge.setSwitchingQuality(false)
                            videoQualityTimeoutJob?.cancel()
                            showTransientError("Video stream unavailable — playing audio.")
                        }
                    }
                }
                if (curTrack.uriString.isNotEmpty()) {
                    preloader.evictUrl(curTrack.uriString)
                    PreloadedHeadCache.evict(curTrack.uriString)
                }
                val reported = c?.currentPosition ?: 0L
                if (recovery.recoverOnlineStreamAtPosition(curTrack, reason = error.errorCodeName, reportedPosMs = reported)) {
                    return
                }
            }
            _state.update { it.copy(isResolvingStream = false) }
            showTransientError("Playback failed (${error.errorCodeName.replace("ERROR_CODE_", "")}). Tap Retry or pick another track.")
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            val track = trackById[id] ?: return
            val cur = _state.value
            val prevTrack = cur.currentTrack
            val cIdx = controller?.currentMediaItemIndex ?: -1
            val idx = if (cIdx in cur.queue.indices && cur.queue[cIdx].id == track.id) {
                cIdx
            } else {
                cur.queue.indexOfFirst { it.id == track.id }.takeIf { it >= 0 } ?: cur.queueIndex
            }
            val nextHistory = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && prevTrack != null &&
                QueueLogic.stableTrackKey(prevTrack) != QueueLogic.stableTrackKey(track)
            ) {
                QueueLogic.pushHistory(cur.playedHistory, prevTrack)
            } else {
                cur.playedHistory
            }
            _state.update { it.copy(queueIndex = idx, playedHistory = nextHistory) }
            PlaybackTransportBridge.notifyCommandsChanged()
            activateTrackMetadata(track)
        }

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            val cur = _state.value.currentTrack ?: return
            for (group in tracks.groups) {
                if (!group.isSelected || group.type != androidx.media3.common.C.TRACK_TYPE_AUDIO) continue
                for (i in 0 until group.length) {
                    if (!group.isTrackSelected(i)) continue
                    val fmt = group.getTrackFormat(i)
                    val chosenBps = StreamRecovery.shouldOverwriteBitrateBps(
                        currentBps = cur.bitrateBps,
                        trackFormatAvgBps = fmt.averageBitrate,
                        trackFormatPeakBps = fmt.bitrate,
                    )
                    val realHz = fmt.sampleRate.takeIf { it > 0 } ?: cur.sampleRateHz
                    val pcmBits = when (fmt.pcmEncoding) {
                        androidx.media3.common.C.ENCODING_PCM_8BIT -> 8
                        androidx.media3.common.C.ENCODING_PCM_16BIT -> 16
                        androidx.media3.common.C.ENCODING_PCM_24BIT,
                        androidx.media3.common.C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
                        androidx.media3.common.C.ENCODING_PCM_32BIT,
                        androidx.media3.common.C.ENCODING_PCM_32BIT_BIG_ENDIAN,
                        androidx.media3.common.C.ENCODING_PCM_FLOAT -> 32
                        else -> 0
                    }
                    val realBits = if (pcmBits > 0 && cur.bitsPerSample <= 0) pcmBits else cur.bitsPerSample
                    val realMime = fmt.sampleMimeType?.takeIf { it.isNotEmpty() } ?: cur.mimeType
                    if (chosenBps != cur.bitrateBps || realHz != cur.sampleRateHz || realBits != cur.bitsPerSample || realMime != cur.mimeType) {
                        val updated = cur.copy(
                            bitrateBps = chosenBps,
                            sampleRateHz = realHz,
                            bitsPerSample = realBits,
                            mimeType = realMime,
                        )
                        _state.update { stateNow ->
                            if (trackKey(stateNow.currentTrack) == trackKey(cur)) stateNow.copy(currentTrack = updated) else stateNow
                        }
                        if (FormatBadge.isLossless(realMime, updated.filePath) && realHz > 0) {
                            com.mochy.android.playback.UsbDacMixerHelper.applyIfSupported(
                                getApplication(),
                                realHz,
                                realBits,
                            )
                        }
                    }
                    return
                }
            }
        }
    }

    init {
        ArtworkLoader.init(application)
        LyricsRepository.init(db)
        PlaybackTransportBridge.register(transportCallbacks)
        loadDbSnapshot()
        connectController()
        startProgressTicker()
        viewModelScope.launch {
            settingsStore.settings.collect { s ->
                _state.update { it.copy(settings = s, onlineCacheBytes = ArtworkLoader.cacheSizeBytes()) }
                AudioDspBridge.update(s.eqEnabled, s.eqPreset, s.loudnessBoostMb)
            }
        }
        viewModelScope.launch {
            losslessSettingsStore.settings.collect { ls ->
                _state.update { it.copy(losslessSettings = ls) }
            }
        }
        if (settingsStore.settings.value.onlineDiscoveryEnabled) {
            refreshYouTube(verifyAccount = auth.isSignedIn())
        }
    }

    private fun handleTrackEnded() {
        val cur = _state.value
        val endedTrack = cur.currentTrack
        if (endedTrack != null &&
            endedTrack.losslessSource == com.mochy.android.lossless.LosslessSourceKind.OPENSUBSONIC.name &&
            endedTrack.losslessItemId.isNotBlank() &&
            activeScrobbledSongId != endedTrack.losslessItemId
        ) {
            val sid = endedTrack.losslessItemId
            activeScrobbledSongId = sid
            viewModelScope.launch { subsonicSource.scrobble(sid, submission = true) }
        }
        if (cur.repeatMode == RepeatModeState.ONE && cur.currentTrack != null) {
            controller?.seekTo(0L)
            controller?.play()
            return
        }
        val nextUserIdx = cur.queueIndex + 1
        if (nextUserIdx in cur.queue.indices) {
            // User Queue ("Up Next") plays before Automix.
            if (cur.currentTrack?.isOnline == true || cur.queue[nextUserIdx].isOnline) {
                next()
            }
            return
        }
        // User queue finished -> pull from Infinite Automix if enabled.
        if (cur.settings.upNextAutoplay && cur.automixTracks.isNotEmpty()) {
            playNextFromAutomix()
        } else if (cur.repeatMode == RepeatModeState.ALL && cur.queue.isNotEmpty()) {
            playTracks(cur.queue, 0)
        }
    }

    private fun advanceAutomix(
        cur: MochyUiState,
        nextTrack: Track,
        nextHistory: List<Track>,
        logPrefix: String,
    ) {
        val remaining = cur.automixTracks.drop(1)
        _state.update { it.copy(automixTracks = remaining) }
        Log.i(TAG, "$logPrefix -> \"${nextTrack.title}\" (history=${nextHistory.size} remaining=${remaining.size})")
        playTracks(
            listOf(nextTrack),
            0,
            preserveAutomix = true,
            pushCurrentToHistory = false,
            explicitHistory = nextHistory,
        )
        if (remaining.size < 3 && cur.settings.upNextAutoplay) {
            refillAutomixIfNeeded(nextTrack)
        }
    }

    private fun playNextFromAutomix() {
        val cur = _state.value
        if (cur.automixTracks.isEmpty()) return
        val nextTrack = cur.automixTracks.first()
        val nextHistory = QueueLogic.pushHistory(cur.playedHistory, cur.currentTrack)
        advanceAutomix(cur, nextTrack, nextHistory, "Automix (∞) advancing")
    }

    private fun refillAutomixIfNeeded(seedTrack: Track) {
        val cur = _state.value
        if (!cur.settings.upNextAutoplay) return
        if (cur.automixTracks.size >= 8 && seedTrack.ytVideoId == automixSeedVideoId) return
        automixJob?.cancel()
        automixJob = viewModelScope.launch {
            _state.update { it.copy(automixLoading = true) }
            val headers = auth.authHeaders()
            var vid = seedTrack.ytVideoId
            if (vid.isEmpty()) {
                // Local track: resolve matching online seed for Automix.
                val found = YouTubeMusicClient.searchSongs("${seedTrack.title} ${seedTrack.artist}".trim(), headers)
                vid = found.firstOrNull()?.ytVideoId.orEmpty()
            }
            if (vid.isEmpty()) {
                _state.update { it.copy(automixLoading = false) }
                return@launch
            }
            val useCont = if (vid == automixSeedVideoId) automixContinuation else ""
            val page = YouTubeMusicClient.fetchAutomixTracks(vid, headers, useCont)
            automixSeedVideoId = vid
            automixContinuation = page.continuation
            val currentKeys = (
                _state.value.queue.map { it.ytVideoId } +
                    _state.value.playedHistory.map { it.ytVideoId } +
                    _state.value.currentTrack?.ytVideoId.orEmpty()
                ).filter { it.isNotEmpty() }.toSet()
            val merged = (_state.value.automixTracks + page.tracks)
                .distinctBy { it.ytVideoId }
                .filterNot { it.ytVideoId in currentKeys }
            _state.update { it.copy(automixTracks = merged, automixLoading = false) }
            PlaybackTransportBridge.notifyCommandsChanged()
            refreshPreloadAfterReady("automix-refill")
            Log.i(TAG, "Automix (∞) loaded=${page.tracks.size} total=${merged.size} seed=$vid")
        }
    }

    private fun loadDbSnapshot() {
        viewModelScope.launch(Dispatchers.IO) {
            val likes = db.getLikedTracks()
            val followed = db.getFollowedArtists()
            val pls = db.getPlaylists()
            val hist = db.getHistory(40)
            val recents = db.getRecentSearchEntities(16)
            val savedQueue = db.loadQueueState()
            val cacheBytes = ArtworkLoader.cacheSizeBytes()
            val restoredTrack = savedQueue?.let { it.first.getOrNull(it.second) }
            val restoredArt = restoredTrack?.let { t ->
                if (t.isOnline) ArtworkLoader.load(t.artUrl) else MediaScanner.loadArtwork(getApplication(), t)
            }
            val restoredPalette = restoredArt?.let { ArtworkPaletteExtractor.extract(it) }
            val restoredPos = savedQueue?.third?.coerceAtLeast(0L) ?: 0L
            withContext(Dispatchers.Main) {
                val cur = _state.value
                val shouldRestoreTrack = cur.currentTrack == null && restoredTrack != null
                if (shouldRestoreTrack && restoredPos > 0L) {
                    pendingRestorePositionMs = restoredPos
                    pendingRestoreTrackKey = trackKey(restoredTrack)
                    _positionMs.value = restoredPos
                } else if (cur.currentTrack == null && savedQueue != null) {
                    _positionMs.value = restoredPos
                }
                _state.update { stateNow ->
                    stateNow.copy(
                        likedTracks = likes,
                        likedKeys = likes.map { MochyDatabase.trackKey(it) }.toSet(),
                        followedArtists = followed,
                        followedArtistIds = followed.map { it.browseId }.toSet(),
                        savedPlaylists = pls,
                        history = hist,
                        recentSearches = recents,
                        onlineCacheBytes = cacheBytes,
                        queue = if (savedQueue != null && stateNow.queue.isEmpty()) savedQueue.first else stateNow.queue,
                        queueIndex = if (savedQueue != null && stateNow.currentTrack == null) savedQueue.second else stateNow.queueIndex,
                        currentTrack = stateNow.currentTrack ?: restoredTrack,
                        artwork = stateNow.artwork ?: restoredArt,
                        palette = if (stateNow.currentTrack == null && restoredPalette != null) restoredPalette else stateNow.palette,
                        durationMs = if (stateNow.durationMs == 0L && restoredTrack != null) restoredTrack.durationMs else stateNow.durationMs,
                    )
                }
            }
        }
    }

    private fun showTransientError(msg: String) {
        errorClearJob?.cancel()
        _state.update { it.copy(statusError = msg) }
        errorClearJob = viewModelScope.launch {
            delay(8_000L)
            _state.update { if (it.statusError == msg) it.copy(statusError = "") else it }
        }
    }

    fun dismissError() {
        errorClearJob?.cancel()
        _state.update { it.copy(statusError = "") }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun connectController() {
        val ctx = getApplication<Application>()
        val token = SessionToken(ctx, ComponentName(ctx, MochyPlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { mc ->
                        controller = mc
                        mc.addListener(playerListener)
                        val pending = pendingPlayRequest
                        if (pending != null) {
                            pendingPlayRequest = null
                            playTracks(
                                pending.tracks,
                                pending.startIndex,
                                pending.preserveAutomix,
                                pending.startPositionMs,
                                pending.pushCurrentToHistory,
                                pending.explicitHistory,
                            )
                        } else if (mc.currentMediaItem != null) {
                            trackById[mc.currentMediaItem!!.mediaId]?.let(::activateTrackMetadata)
                        }
                    }
                    .onFailure { e ->
                        Log.e(TAG, "Failed to connect MediaController", e)
                        showTransientError("Playback service unavailable: ${e.message}")
                    }
            },
            ContextCompat.getMainExecutor(ctx),
        )
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            while (isActive) {
                val c = controller
                if (c != null && c.currentMediaItem != null && !_state.value.isResolvingStream) {
                    val pos = c.currentPosition.coerceAtLeast(0L)
                    if (c.playbackState == Player.STATE_READY) {
                        recovery.noteValidPosition(pos)
                    }
                    val dur = c.duration.takeIf { it > 0L } ?: _state.value.currentTrack?.durationMs ?: 0L
                    val intended = c.playWhenReady &&
                        c.playbackState != Player.STATE_ENDED &&
                        c.playbackState != Player.STATE_IDLE
                    _positionMs.value = pos
                    VideoPlaybackBridge.updateBufferedPosition(c.bufferedPosition)
                    val cur = _state.value
                    if (cur.durationMs != dur || cur.isPlaying != c.isPlaying || cur.isPlayIntended != intended) {
                        _state.update { it.copy(durationMs = dur, isPlaying = c.isPlaying, isPlayIntended = intended) }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastQueueSaveMs > 6_000L && cur.queue.isNotEmpty() && !isCleared) {
                        lastQueueSaveMs = now
                        val q = cur.queue
                        val idx = cur.queueIndex.coerceAtLeast(0)
                        viewModelScope.launch(Dispatchers.IO) {
                            synchronized(dbCloseLock) {
                                if (!isCleared) db.saveQueueState(q, idx, pos)
                            }
                        }
                    }
                }
                delay(if (_state.value.isPlaying) 32L else 250L)
            }
        }
    }

    fun scanLibrary() {
        if (_state.value.isScanning) return
        _state.update { it.copy(isScanning = true) }
        dismissError()
        val includeVoice = settingsStore.settings.value.includeVoiceNotes
        viewModelScope.launch {
            val found = try {
                MediaScanner.scanDeviceAudio(getApplication(), includeVoiceNotes = includeVoice)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "MediaStore scan failed", e)
                showTransientError("Couldn't scan audio: ${e.message}")
                emptyList()
            }
            found.forEach { trackById[it.id.toString()] = it }
            _state.update { it.copy(tracks = found, isScanning = false) }
            Log.i(TAG, "Scanned ${found.size} local music tracks (includeVoice=$includeVoice)")
        }
    }

    fun openAndPlayUri(uri: Uri) {
        viewModelScope.launch {
            val track = MediaScanner.loadTrackFromUri(getApplication(), uri)
            if (track == null) {
                showTransientError("Could not open selected audio file.")
                return@launch
            }
            trackById[track.id.toString()] = track
            val existing = _state.value.tracks
            val updated = if (existing.any { it.uriString == track.uriString }) existing else listOf(track) + existing
            _state.update { it.copy(tracks = updated) }
            dismissError()
            playTracks(listOf(track), 0)
        }
    }

    fun updateSettings(transform: (MochySettings) -> MochySettings) {
        val prevInclude = settingsStore.settings.value.includeVoiceNotes
        val prevOnline = settingsStore.settings.value.onlineDiscoveryEnabled
        val prevAuto = settingsStore.settings.value.upNextAutoplay
        settingsStore.update(transform)
        val cur = settingsStore.settings.value
        if (cur.includeVoiceNotes != prevInclude) scanLibrary()
        if (cur.onlineDiscoveryEnabled && !prevOnline) refreshYouTube(verifyAccount = auth.isSignedIn())
        if (cur.upNextAutoplay && !prevAuto) _state.value.currentTrack?.let(::refillAutomixIfNeeded)
        if (cur.upNextAutoplay != prevAuto) refreshPreloadAfterReady("automix-toggle")
    }

    fun selectAccountProfile(index: Int) {
        val profiles = _state.value.ytAccounts
        val safeIndex = if (profiles.isNotEmpty()) index.coerceIn(0, profiles.lastIndex) else index.coerceAtLeast(0)
        val profile = profiles.getOrNull(safeIndex)
        settingsStore.update { it.copy(activeAccountIndex = safeIndex) }
        auth.setActiveAccount(
            authUser = if (profile != null && profile.authUser > 0) profile.authUser else safeIndex,
            pageId = profile?.pageId.orEmpty(),
            datasyncIdToken = profile?.datasyncIdToken.orEmpty(),
        )
        _state.update { cur ->
            cur.copy(
                ytAccountName = profile?.name ?: cur.ytAccountName,
                ytAccountHandle = profile?.handle ?: cur.ytAccountHandle,
                ytAccountAvatarUrl = profile?.avatarUrl?.ifEmpty { cur.ytAccountAvatarUrl } ?: cur.ytAccountAvatarUrl,
                ytHomeShelves = emptyList(),
                ytPlaylists = emptyList(),
                openPlaylist = null,
                openPlaylistTracks = emptyList(),
            )
        }
        if (settingsStore.settings.value.onlineDiscoveryEnabled) {
            refreshYouTube(verifyAccount = auth.isSignedIn())
        }
    }

    fun clearOnlineArtworkCache() {
        ArtworkLoader.clearCache()
        _state.update { it.copy(onlineCacheBytes = 0L) }
    }

    fun clearAllLyricsCache() {
        lyricsCoordinator.clearAllCache(_state.value.currentTrack)
    }

    fun toggleLike(track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            db.toggleLike(track)
            val likes = db.getLikedTracks()
            _state.update {
                it.copy(
                    likedTracks = likes,
                    likedKeys = likes.map { t -> MochyDatabase.trackKey(t) }.toSet(),
                )
            }
        }
    }

    fun createLocalPlaylist(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.createPlaylist(name)
            _state.update { it.copy(savedPlaylists = db.getPlaylists()) }
        }
    }

    fun addTrackToLocalPlaylist(playlistId: Long, track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            db.addTrackToPlaylist(playlistId, track)
            val pls = db.getPlaylists()
            _state.update { cur ->
                cur.copy(
                    savedPlaylists = pls,
                    openLocalPlaylistTracks = if (cur.openLocalPlaylist?.id == playlistId) {
                        db.getPlaylistTracks(playlistId)
                    } else cur.openLocalPlaylistTracks,
                )
            }
        }
    }

    fun openLocalPlaylist(pl: SavedPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            val tracks = db.getPlaylistTracks(pl.id)
            _state.update { it.copy(openLocalPlaylist = pl, openLocalPlaylistTracks = tracks, openPlaylist = null) }
        }
    }

    fun closeLocalPlaylist() {
        _state.update { it.copy(openLocalPlaylist = null, openLocalPlaylistTracks = emptyList()) }
    }

    private fun buildMediaItem(t: Track): MediaItem =
        MediaItem.Builder()
            .setMediaId(t.id.toString())
            .setUri(Uri.parse(t.uriString))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title)
                    .setArtist(t.artist)
                    .setAlbumTitle(t.album)
                    .apply {
                        if (t.artUrl.isNotBlank()) setArtworkUri(Uri.parse(t.artUrl))
                    }
                    .setExtras(android.os.Bundle().apply { putBoolean(EXTRA_PREFER_VIDEO, t.preferVideo) })
                    .build(),
            )
            .build()

    private fun isLocalQueueSynced(c: MediaController?, before: MochyUiState): Boolean {
        val curTrack = before.currentTrack ?: return false
        return c != null && !curTrack.isOnline && c.mediaItemCount == before.queue.size
    }

    // "Play Next" inserts immediately after current track (ahead of existing queue & Automix).
    fun addNextInQueue(track: Track) {
        val before = _state.value
        val insertPos = (before.queueIndex + 1).coerceIn(0, before.queue.size)
        val beforeUpcoming = before.queue.drop(insertPos)
        val updatedUpcoming = QueueLogic.enqueuePlayNext(before.currentTrack, beforeUpcoming, track)
        if (updatedUpcoming == beforeUpcoming) return
        val existingOffset = beforeUpcoming.indexOfFirst {
            QueueLogic.stableTrackKey(it) == QueueLogic.stableTrackKey(track)
        }
        trackById[track.id.toString()] = track
        var insertedIdx = -1
        _state.update { cur ->
            val splitIdx = (cur.queueIndex + 1).coerceIn(0, cur.queue.size)
            val prefix = cur.queue.take(splitIdx)
            val upcoming = cur.queue.drop(splitIdx)
            val nextUpcoming = QueueLogic.enqueuePlayNext(cur.currentTrack, upcoming, track)
            if (nextUpcoming == upcoming) cur
            else {
                insertedIdx = splitIdx
                cur.copy(queue = prefix + nextUpcoming)
            }
        }
        val c = controller
        if (insertedIdx >= 0 && isLocalQueueSynced(c, before) && !track.isOnline && track.uriString.isNotEmpty()) {
            val existingIdx = if (existingOffset >= 0) insertPos + existingOffset else -1
            if (existingIdx in 0 until c!!.mediaItemCount && existingIdx != c.currentMediaItemIndex) {
                c.moveMediaItem(existingIdx, insertedIdx.coerceIn(0, c.mediaItemCount - 1))
            } else {
                c.addMediaItem(insertedIdx.coerceIn(0, c.mediaItemCount), buildMediaItem(track))
            }
        }
        PlaybackTransportBridge.notifyCommandsChanged()
        refreshPreloadAfterReady("play-next")
    }

    fun addToEndOfQueue(track: Track) {
        val before = _state.value
        val beforeUpcoming = before.queue.drop((before.queueIndex + 1).coerceAtLeast(0))
        val updatedUpcoming = QueueLogic.enqueueUpNextFifo(before.currentTrack, beforeUpcoming, track)
        if (updatedUpcoming.size == beforeUpcoming.size) return
        trackById[track.id.toString()] = track
        _state.update { cur ->
            val upcoming = cur.queue.drop((cur.queueIndex + 1).coerceAtLeast(0))
            val nextUpcoming = QueueLogic.enqueueUpNextFifo(cur.currentTrack, upcoming, track)
            if (nextUpcoming.size == upcoming.size) cur
            else cur.copy(queue = cur.queue + track)
        }
        val c = controller
        if (isLocalQueueSynced(c, before) && !track.isOnline && track.uriString.isNotEmpty()) {
            c!!.addMediaItem(buildMediaItem(track))
        }
        PlaybackTransportBridge.notifyCommandsChanged()
        refreshPreloadAfterReady("enqueue-up-next")
    }

    fun jumpToPlayedHistoryIndex(historyIndex: Int) {
        val cur = _state.value
        val upcoming = cur.queue.drop((cur.queueIndex + 1).coerceAtLeast(0))
        val jumped = QueueLogic.jumpToHistoryIndex(
            state = PlaybackHistoryState(
                currentTrack = cur.currentTrack,
                playedHistory = cur.playedHistory,
                upcomingQueue = upcoming,
            ),
            historyIndex = historyIndex,
        ) ?: return
        val (uiQ, uiIdx) = QueueLogic.toUiQueueAndIndex(jumped.target, jumped.state.upcomingQueue)
        Log.i(TAG, "JumpHistory[$historyIndex] -> \"${jumped.target.title}\" (history=${jumped.state.playedHistory.size} upcoming=${jumped.state.upcomingQueue.size})")
        playTracks(
            uiQ,
            uiIdx,
            preserveAutomix = true,
            startPositionMs = 0L,
            pushCurrentToHistory = false,
            explicitHistory = jumped.state.playedHistory,
        )
    }

    fun startAutomixFrom(track: Track) {
        automixSeedVideoId = ""
        automixContinuation = ""
        _state.update { it.copy(automixTracks = emptyList()) }
        refreshPreloadAfterReady("automix-restart")
        refillAutomixIfNeeded(track)
    }

    fun playAutomixIndex(idx: Int) {
        val cur = _state.value
        if (idx !in cur.automixTracks.indices) return
        val chosen = cur.automixTracks[idx]
        val remaining = cur.automixTracks.drop(idx + 1)
        _state.update { it.copy(automixTracks = remaining) }
        playTracks(listOf(chosen), 0, preserveAutomix = true)
        if (remaining.size < 3) refillAutomixIfNeeded(chosen)
    }

    fun removeFromQueue(index: Int) {
        val before = _state.value
        if (index !in before.queue.indices || index == before.queueIndex) return
        val removedTrack = before.queue[index]
        _state.update { cur ->
            if (index !in cur.queue.indices || index == cur.queueIndex) return@update cur
            val q = cur.queue.toMutableList().apply { removeAt(index) }
            val newIdx = when {
                q.isEmpty() -> -1
                index < cur.queueIndex -> cur.queueIndex - 1
                else -> cur.queueIndex.coerceAtMost(q.lastIndex)
            }
            cur.copy(queue = q, queueIndex = newIdx)
        }
        val c = controller
        if (isLocalQueueSynced(c, before) &&
            index in 0 until c!!.mediaItemCount &&
            index != c.currentMediaItemIndex &&
            c.getMediaItemAt(index).mediaId == removedTrack.id.toString()
        ) {
            c.removeMediaItem(index)
        }
        refreshPreloadAfterReady("queue-remove")
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val before = _state.value
        if (fromIndex !in before.queue.indices || toIndex !in before.queue.indices || fromIndex == toIndex) return
        val movedTrack = before.queue[fromIndex]
        val (updatedQueue, updatedIdx) = QueueLogic.moveItem(before.queue, before.queueIndex, fromIndex, toIndex)

        _state.update { cur ->
            val (q, idx) = QueueLogic.moveItem(cur.queue, cur.queueIndex, fromIndex, toIndex)
            cur.copy(queue = q, queueIndex = idx)
        }

        val c = controller
        if (isLocalQueueSynced(c, before) &&
            fromIndex < c!!.mediaItemCount && toIndex < c.mediaItemCount &&
            c.getMediaItemAt(fromIndex).mediaId == movedTrack.id.toString()
        ) {
            c.moveMediaItem(fromIndex, toIndex)
        }

        viewModelScope.launch(Dispatchers.IO) {
            if (updatedQueue.isNotEmpty()) {
                db.saveQueueState(updatedQueue, updatedIdx, _positionMs.value)
            }
        }
        refreshPreloadAfterReady("queue-move")
    }

    fun clearQueue() {
        val before = _state.value
        _state.update { cur ->
            val current = cur.currentTrack
            if (current != null) cur.copy(queue = listOf(current), queueIndex = 0)
            else cur.copy(queue = emptyList(), queueIndex = -1)
        }
        val c = controller
        if (isLocalQueueSynced(c, before)) {
            val current = before.currentTrack
            val curIdx = c!!.currentMediaItemIndex
            if (current != null &&
                curIdx == before.queueIndex &&
                curIdx in 0 until c.mediaItemCount &&
                c.getMediaItemAt(curIdx).mediaId == current.id.toString()
            ) {
                // Remove items after current first so indices below curIdx remain stable.
                if (curIdx + 1 < c.mediaItemCount) {
                    c.removeMediaItems(curIdx + 1, c.mediaItemCount)
                }
                if (curIdx > 0) {
                    c.removeMediaItems(0, curIdx)
                }
            }
        }
        refreshPreloadAfterReady("queue-clear")
        PlaybackTransportBridge.notifyCommandsChanged()
    }

    fun clearHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            db.clearHistory()
            _state.update { it.copy(history = emptyList()) }
        }
    }

    fun setMoodFilter(mood: String) {
        _state.update { it.copy(selectedMoodFilter = if (it.selectedMoodFilter == mood) "" else mood) }
    }

    fun removeRecentSearch(entityKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.removeRecentSearchEntity(entityKey)
            _state.update { it.copy(recentSearches = db.getRecentSearchEntities(16)) }
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch(Dispatchers.IO) {
            db.clearRecentSearches()
            _state.update { it.copy(recentSearches = emptyList()) }
        }
    }

    fun recordRecentTrack(track: Track, isVideo: Boolean = track.preferVideo) {
        val type = if (isVideo) "video" else "song"
        val key = "$type:${MochyDatabase.trackKey(track)}"
        val subtitle = buildString {
            append(if (isVideo) "Video" else "Song")
            if (track.artist.isNotBlank()) append(" • ${track.artist}")
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.addRecentSearchEntity(
                RecentSearchEntry(
                    query = track.title,
                    title = track.title,
                    artUrl = track.artUrl,
                    timestampMs = System.currentTimeMillis(),
                    entityKey = key,
                    entityType = type,
                    subtitle = subtitle,
                    ytVideoId = track.ytVideoId,
                    artistBrowseId = track.artistBrowseId,
                    albumBrowseId = track.albumBrowseId,
                    isLocal = !track.isOnline,
                    trackJson = MochyDatabase.encodeTrackJson(track),
                ),
            )
            _state.update { it.copy(recentSearches = db.getRecentSearchEntities(16)) }
        }
    }

    fun recordRecentArtist(artist: ArtistSummary) {
        val id = artist.browseId.ifBlank { artist.name.lowercase() }
        viewModelScope.launch(Dispatchers.IO) {
            db.addRecentSearchEntity(
                RecentSearchEntry(
                    query = artist.name,
                    title = artist.name,
                    artUrl = artist.thumbnailUrl,
                    timestampMs = System.currentTimeMillis(),
                    entityKey = "artist:$id",
                    entityType = "artist",
                    subtitle = "Artist",
                    browseId = artist.browseId,
                ),
            )
            _state.update { it.copy(recentSearches = db.getRecentSearchEntities(16)) }
        }
    }

    fun recordRecentAlbum(album: ArtistRelease) {
        val id = album.browseId.ifBlank { album.title.lowercase() }
        viewModelScope.launch(Dispatchers.IO) {
            db.addRecentSearchEntity(
                RecentSearchEntry(
                    query = album.title,
                    title = album.title,
                    artUrl = album.thumbnailUrl,
                    timestampMs = System.currentTimeMillis(),
                    entityKey = "album:$id",
                    entityType = "album",
                    subtitle = album.subtitle.ifBlank { "Album" },
                    browseId = album.browseId,
                ),
            )
            _state.update { it.copy(recentSearches = db.getRecentSearchEntities(16)) }
        }
    }

    fun recordRecentPlaylist(playlist: OnlinePlaylist) {
        val id = playlist.playlistId.ifBlank { playlist.title.lowercase() }
        viewModelScope.launch(Dispatchers.IO) {
            db.addRecentSearchEntity(
                RecentSearchEntry(
                    query = playlist.title,
                    title = playlist.title,
                    artUrl = playlist.artUrl,
                    timestampMs = System.currentTimeMillis(),
                    entityKey = "playlist:$id",
                    entityType = "playlist",
                    subtitle = playlist.subtitle.ifBlank { "Playlist" },
                    browseId = playlist.playlistId,
                ),
            )
            _state.update { it.copy(recentSearches = db.getRecentSearchEntities(16)) }
        }
    }

    fun recordRecentSearch(query: String, title: String = "", artUrl: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            db.addRecentSearch(query, title, artUrl)
            _state.update { it.copy(recentSearches = db.getRecentSearchEntities(16)) }
        }
    }

    fun onWebViewCookiesCaptured(rawCookies: String): Boolean {
        if (!auth.saveCookieString(rawCookies)) return false
        Log.i(TAG, "YouTube session saved from WebView (cookies redacted)")
        refreshYouTube(verifyAccount = true)
        return true
    }

    fun signOutYouTube() {
        auth.signOut()
        settingsStore.update { it.copy(activeAccountIndex = 0) }
        _state.update {
            it.copy(
                ytSignedIn = false,
                ytAccountName = "",
                ytAccountHandle = "",
                ytAccountAvatarUrl = "",
                ytAccounts = emptyList(),
                ytPlaylists = emptyList(),
                openPlaylist = null,
                openPlaylistTracks = emptyList(),
            )
        }
        Log.i(TAG, "Signed out of YouTube Music")
        refreshYouTube(verifyAccount = false)
    }

    fun refreshYouTube(verifyAccount: Boolean = auth.isSignedIn()) {
        if (!settingsStore.settings.value.onlineDiscoveryEnabled) return
        viewModelScope.launch {
            _state.update { it.copy(ytHomeLoading = true) }
            val headers = auth.authHeaders()
            if (verifyAccount && headers.isNotEmpty()) {
                val info = YouTubeMusicClient.fetchAccountMenu(headers)
                val profiles = info.accounts.ifEmpty {
                    if (info.name.isNotEmpty()) listOf(AccountProfile(info.name, info.handle, isSelected = true))
                    else emptyList()
                }
                val storedIdx = settingsStore.settings.value.activeAccountIndex.coerceAtLeast(0)
                val effectiveIdx = if (storedIdx in profiles.indices) {
                    storedIdx
                } else {
                    if (storedIdx != 0) settingsStore.update { it.copy(activeAccountIndex = 0) }
                    0
                }
                val selectedProfile = profiles.getOrNull(effectiveIdx)
                if (info.signedIn && selectedProfile != null) {
                    auth.setActiveAccount(
                        authUser = if (selectedProfile.authUser > 0) selectedProfile.authUser else effectiveIdx,
                        pageId = selectedProfile.pageId,
                        datasyncIdToken = selectedProfile.datasyncIdToken,
                    )
                }
                val displayName = if (selectedProfile != null && (effectiveIdx > 0 || info.name.isEmpty())) {
                    selectedProfile.name
                } else {
                    selectedProfile?.name?.ifEmpty { info.name } ?: info.name
                }
                val displayHandle = if (selectedProfile != null && (effectiveIdx > 0 || info.handle.isEmpty())) {
                    selectedProfile.handle
                } else {
                    selectedProfile?.handle?.ifEmpty { info.handle } ?: info.handle
                }
                val displayAvatarUrl = selectedProfile?.avatarUrl?.ifEmpty { info.avatarUrl } ?: info.avatarUrl
                _state.update {
                    it.copy(
                        ytSignedIn = info.signedIn,
                        ytAccountName = displayName,
                        ytAccountHandle = displayHandle,
                        ytAccountAvatarUrl = displayAvatarUrl,
                        ytAccounts = profiles,
                    )
                }
                val activeHeaders = auth.authHeaders()
                if (info.signedIn) {
                    val pls = YouTubeMusicClient.fetchLibraryPlaylists(activeHeaders)
                    _state.update { it.copy(ytPlaylists = pls) }
                } else {
                    _state.update { it.copy(ytPlaylists = emptyList()) }
                }
            }
            val shelves = YouTubeMusicClient.fetchHomeShelves(auth.authHeaders())
            _state.update { it.copy(ytHomeShelves = shelves, ytHomeLoading = false) }
        }
    }

    fun selectSearchCategory(category: SearchCategory) {
        val cur = _state.value
        val q = cur.searchQuery.trim()
        if (cur.selectedSearchCategory == category && cur.ytSearchError.isEmpty()) return
        _state.update { it.copy(selectedSearchCategory = category, ytSearchError = "") }
        if (q.length < 2) return
        val key = SearchCacheKey.of(q, category)
        val cached = synchronized(searchTabCache) { searchTabCache[key] }
        if (cached != null) {
            applySearchResultsToState(category, cached)
            return
        }
        fetchSearchCategory(q, category, debounceMs = 0L)
    }

    fun retrySearchCategory() {
        val cur = _state.value
        val q = cur.searchQuery.trim()
        if (q.length < 2) return
        val key = SearchCacheKey.of(q, cur.selectedSearchCategory)
        synchronized(searchTabCache) { searchTabCache.remove(key) }
        fetchSearchCategory(q, cur.selectedSearchCategory, debounceMs = 0L)
    }

    private fun applySearchResultsToState(category: SearchCategory, results: SearchTabResults) {
        _state.update { cur ->
            when (category) {
                SearchCategory.TOP_RESULTS -> cur.copy(
                    ytSearchResults = results.songs,
                    ytArtistResults = results.artists,
                    ytAlbumResults = results.albums,
                    ytPlaylistResults = results.playlists,
                    ytVideoResults = results.videos,
                    ytSearchLoading = false,
                    ytSearchError = "",
                )
                SearchCategory.SONGS -> cur.copy(
                    ytSearchResults = results.songs,
                    ytSearchLoading = false,
                    ytSearchError = "",
                )
                SearchCategory.ARTISTS -> cur.copy(
                    ytArtistResults = results.artists,
                    ytSearchLoading = false,
                    ytSearchError = "",
                )
                SearchCategory.ALBUMS -> cur.copy(
                    ytAlbumResults = results.albums,
                    ytSearchLoading = false,
                    ytSearchError = "",
                )
                SearchCategory.PLAYLISTS -> cur.copy(
                    ytPlaylistResults = results.playlists,
                    ytSearchLoading = false,
                    ytSearchError = "",
                )
                SearchCategory.MUSIC_VIDEOS -> cur.copy(
                    ytVideoResults = results.videos,
                    ytSearchLoading = false,
                    ytSearchError = "",
                )
            }
        }
    }

    private fun fetchSearchCategory(q: String, category: SearchCategory, debounceMs: Long) {
        searchTabJobs[category]?.cancel()
        val token = (searchTokens[category] ?: 0L) + 1L
        searchTokens[category] = token
        val job = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            _state.update { cur ->
                if (cur.searchQuery.trim() == q && cur.selectedSearchCategory == category) {
                    cur.copy(ytSearchLoading = true, ytSearchError = "")
                } else cur
            }
            val res = try {
                YouTubeMusicClient.searchByCategory(q, category, auth.authHeaders())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (isSearchResponseCurrent(searchTokens[category] ?: 0L, token, _state.value.searchQuery.trim(), q, _state.value.selectedSearchCategory, category)) {
                    _state.update { it.copy(ytSearchLoading = false, ytSearchError = "Could not load ${category.label.lowercase()}.") }
                }
                return@launch
            }
            synchronized(searchTabCache) {
                searchTabCache[SearchCacheKey.of(q, category)] = res
            }
            if (isSearchResponseCurrent(searchTokens[category] ?: 0L, token, _state.value.searchQuery.trim(), q, _state.value.selectedSearchCategory, category)) {
                applySearchResultsToState(category, res)
            }
        }
        searchTabJobs[category] = job
        searchJob = job
    }

    fun searchYouTube(query: String) {
        val q = query.trim()
        val prevQ = _state.value.searchQuery.trim()
        val category = _state.value.selectedSearchCategory
        _state.update {
            if (prevQ != q) {
                it.copy(
                    searchQuery = query,
                    ytSearchResults = emptyList(),
                    ytArtistResults = emptyList(),
                    ytAlbumResults = emptyList(),
                    ytPlaylistResults = emptyList(),
                    ytVideoResults = emptyList(),
                    ytSearchError = "",
                )
            } else {
                it.copy(searchQuery = query)
            }
        }
        if (prevQ != q) {
            searchTabJobs.values.forEach { it.cancel() }
            searchTabJobs.clear()
        }
        searchJob?.cancel()
        if (q.length < 2) {
            _state.update {
                it.copy(
                    ytSearchResults = emptyList(),
                    ytArtistResults = emptyList(),
                    ytAlbumResults = emptyList(),
                    ytPlaylistResults = emptyList(),
                    ytVideoResults = emptyList(),
                    ytSearchLoading = false,
                    ytSearchError = "",
                )
            }
            return
        }
        val cached = synchronized(searchTabCache) { searchTabCache[SearchCacheKey.of(q, category)] }
        if (cached != null) {
            applySearchResultsToState(category, cached)
            return
        }
        fetchSearchCategory(q, category, debounceMs = 260L)
    }

    fun openArtist(browseId: String, name: String = "", artUrl: String = "") {
        val cleanId = browseId.trim()
        if (cleanId.isEmpty()) {
            if (name.isNotBlank()) openArtistByName(name, artUrl)
            return
        }
        val entry = ArtistNavEntry(cleanId, name.trim(), artUrl)
        _state.update { cur ->
            val nextStack = cur.artistStack.push(entry)
            val cached = artistCache.get(cleanId)
            cur.copy(
                openPlaylist = null,
                openLocalPlaylist = null,
                artistStack = nextStack,
                artistPage = cached,
                artistLoading = cached == null,
                artistError = "",
            )
        }
        fetchArtistIntoState(entry, forceRefresh = false)
    }

    fun openArtistByName(artistName: String, fallbackArtUrl: String = "") {
        val clean = artistName.substringBefore(",").substringBefore(" feat.").substringBefore(" ft.")
            .substringBefore(" & ").substringBefore(" x ").trim()
        if (clean.isEmpty() || clean.equals("Unknown Artist", ignoreCase = true) || clean.equals("YouTube Music", ignoreCase = true)) {
            showTransientError("Artist info unavailable for this track.")
            return
        }
        val entry = ArtistNavEntry(browseId = "", name = clean, artUrl = fallbackArtUrl)
        artistJob?.cancel()
        val token = artistGuard.next()
        _state.update { cur ->
            cur.copy(
                openPlaylist = null,
                openLocalPlaylist = null,
                artistStack = cur.artistStack.push(entry),
                artistPage = null,
                artistLoading = true,
                artistError = "",
            )
        }
        artistJob = viewModelScope.launch {
            try {
                val headers = auth.authHeaders()
                val match = YouTubeMusicClient.searchArtists(clean, headers).firstOrNull()
                if (!artistGuard.isCurrent(token)) return@launch
                if (match == null) {
                    _state.update {
                        it.copy(
                            artistLoading = false,
                            artistError = "Couldn't find an artist page for \"$clean\".",
                        )
                    }
                    return@launch
                }
                val resolvedEntry = ArtistNavEntry(
                    browseId = match.browseId,
                    name = match.name.ifBlank { clean },
                    artUrl = match.thumbnailUrl.ifBlank { fallbackArtUrl },
                )
                val cached = artistCache.get(match.browseId)
                _state.update { cur ->
                    cur.copy(
                        artistStack = cur.artistStack.replaceTop(resolvedEntry),
                        artistPage = cached,
                        artistLoading = cached == null,
                        artistError = "",
                    )
                }
                if (cached != null) return@launch
                val page = YouTubeMusicClient.fetchArtistPage(match.browseId, headers)
                if (!artistGuard.isCurrent(token)) return@launch
                if (page != null) {
                    artistCache.put(match.browseId, page)
                    _state.update { it.copy(artistPage = page, artistLoading = false, artistError = "") }
                } else {
                    _state.update { it.copy(artistLoading = false, artistError = "Unable to load artist right now.") }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (artistGuard.isCurrent(token)) {
                    _state.update { it.copy(artistLoading = false, artistError = "Unable to load artist right now.") }
                }
            }
        }
    }

    private fun fetchArtistIntoState(entry: ArtistNavEntry, forceRefresh: Boolean) {
        artistJob?.cancel()
        val cached = if (!forceRefresh) artistCache.get(entry.browseId) else null
        if (cached != null) {
            artistGuard.invalidate()
            _state.update { it.copy(artistPage = cached, artistLoading = false, artistError = "") }
            return
        }
        val token = artistGuard.next()
        artistJob = viewModelScope.launch {
            try {
                val page = YouTubeMusicClient.fetchArtistPage(entry.browseId, auth.authHeaders())
                if (!artistGuard.isCurrent(token)) return@launch
                if (page != null) {
                    artistCache.put(entry.browseId, page)
                    _state.update { cur ->
                        if (cur.artistStack.current?.browseId == entry.browseId) {
                            cur.copy(artistPage = page, artistLoading = false, artistError = "")
                        } else cur
                    }
                } else {
                    _state.update { cur ->
                        if (cur.artistStack.current?.browseId == entry.browseId) {
                            cur.copy(artistLoading = false, artistError = "Unable to load artist right now.")
                        } else cur
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (artistGuard.isCurrent(token)) {
                    _state.update { cur ->
                        if (cur.artistStack.current?.browseId == entry.browseId) {
                            cur.copy(artistLoading = false, artistError = "Unable to load artist right now.")
                        } else cur
                    }
                }
            }
        }
    }

    fun retryArtistPage() {
        val current = _state.value.artistStack.current ?: return
        if (current.browseId.isNotEmpty()) {
            _state.update { it.copy(artistPage = null, artistLoading = true, artistError = "") }
            fetchArtistIntoState(current, forceRefresh = true)
        } else {
            openArtistByName(current.name, current.artUrl)
        }
    }

    fun closeArtistPage() {
        artistJob?.cancel()
        artistGuard.invalidate()
        val popped = _state.value.artistStack.pop()
        val prev = popped.current
        if (prev == null) {
            _state.update { it.copy(artistStack = popped, artistPage = null, artistLoading = false, artistError = "") }
            return
        }
        val cached = if (prev.browseId.isNotEmpty()) artistCache.get(prev.browseId) else null
        _state.update {
            it.copy(
                artistStack = popped,
                artistPage = cached,
                artistLoading = cached == null,
                artistError = "",
            )
        }
        if (cached == null && prev.browseId.isNotEmpty()) {
            fetchArtistIntoState(prev, forceRefresh = false)
        }
    }

    fun clearArtistStack() {
        artistJob?.cancel()
        artistGuard.invalidate()
        _state.update { it.copy(artistStack = ArtistNavStack(), artistPage = null, artistLoading = false, artistError = "") }
    }

    fun openAlbumRelease(release: ArtistRelease) {
        val artistPage = _state.value.artistPage
        val pl = OnlinePlaylist(
            playlistId = release.browseId,
            title = release.title,
            subtitle = listOf(release.year, if (release.isSingle) "Single" else "Album").filter { it.isNotBlank() }.joinToString(" • "),
            artUrl = release.thumbnailUrl,
        )
        openOnlinePlaylist(
            playlist = pl,
            fallbackArtistName = artistPage?.name.orEmpty(),
            fallbackArtistBrowseId = artistPage?.browseId.orEmpty(),
        )
    }

    fun openAlbumByTrack(track: Track) {
        if (track.albumBrowseId.isNotBlank()) {
            openOnlinePlaylist(
                playlist = OnlinePlaylist(
                    playlistId = track.albumBrowseId,
                    title = track.album.ifBlank { "Album" },
                    subtitle = track.artist,
                    artUrl = track.artUrl,
                ),
                fallbackArtistName = track.artist,
                fallbackArtistBrowseId = track.artistBrowseId,
            )
            return
        }
        if (track.artistBrowseId.isNotBlank()) {
            openArtist(track.artistBrowseId, track.artist, track.artUrl)
        } else {
            openArtistByName(track.artist, track.artUrl)
        }
    }

    fun playVideoRelease(video: ArtistRelease) {
        if (video.browseId.isBlank()) return
        val artistName = _state.value.artistPage?.name.orEmpty()
        val artistId = _state.value.artistPage?.browseId.orEmpty()
        val t = Track(
            id = YouTubeMusicClient.stableOnlineTrackId(video.browseId),
            uriString = "",
            title = video.title,
            artist = artistName,
            album = "",
            durationMs = 0L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = video.browseId,
            artUrl = video.thumbnailUrl,
            isOnline = true,
            artistBrowseId = artistId,
            year = video.year.toIntOrNull() ?: 0,
            preferVideo = true,
        )
        playTracks(listOf(t), 0)
    }

    fun playArtistTopSongs(startIndex: Int = 0) {
        val songs = _state.value.artistPage?.topSongs.orEmpty()
        if (songs.isEmpty()) return
        playTracks(songs, startIndex.coerceIn(0, songs.lastIndex))
    }

    fun shuffleArtist() {
        val page = _state.value.artistPage ?: return
        if (page.topSongs.isNotEmpty()) {
            playTracks(page.topSongs.shuffled(), 0)
            return
        }
        if (page.shufflePlaylistId.isNotEmpty()) {
            viewModelScope.launch {
                val tracks = YouTubeMusicClient.fetchPlaylistTracks(page.shufflePlaylistId, auth.authHeaders())
                if (tracks.isNotEmpty()) {
                    playTracks(tracks.shuffled(), 0)
                } else {
                    showTransientError("No playable tracks found for ${page.name}.")
                }
            }
        }
    }

    fun startArtistRadio() {
        val page = _state.value.artistPage ?: return
        val seed = page.topSongs.firstOrNull()
        if (seed != null) {
            playTracks(listOf(seed), 0)
            startAutomixFrom(seed)
            return
        }
        if (page.radioPlaylistId.isNotEmpty()) {
            viewModelScope.launch {
                val tracks = YouTubeMusicClient.fetchPlaylistTracks(page.radioPlaylistId, auth.authHeaders())
                if (tracks.isNotEmpty()) {
                    playTracks(tracks, 0)
                } else {
                    showTransientError("Radio is unavailable for ${page.name}.")
                }
            }
        }
    }

    fun toggleFollowArtist(artist: FollowedArtist) {
        if (artist.browseId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.toggleFollowArtist(artist)
            val followed = db.getFollowedArtists()
            _state.update {
                it.copy(
                    followedArtists = followed,
                    followedArtistIds = followed.map { a -> a.browseId }.toSet(),
                )
            }
        }
    }

    fun openOnlinePlaylist(
        playlist: OnlinePlaylist,
        fallbackArtistName: String = "",
        fallbackArtistBrowseId: String = "",
    ) {
        val isAlbum = playlist.playlistId.startsWith("MPRE") || playlist.playlistId.startsWith("OLAK")
        val initialAlbum = if (isAlbum) {
            OnlineAlbumPage(
                browseId = playlist.playlistId,
                title = playlist.title,
                artistName = fallbackArtistName,
                artistBrowseId = fallbackArtistBrowseId,
                year = Regex("""\b(19|20)\d{2}\b""").find(playlist.subtitle)?.value.orEmpty(),
                subtitle = playlist.subtitle,
                artworkUrl = playlist.artUrl,
                isAlbum = true,
            )
        } else null
        _state.update {
            it.copy(
                openPlaylist = playlist,
                openAlbumPage = initialAlbum,
                openLocalPlaylist = null,
                openPlaylistTracks = emptyList(),
                openPlaylistLoading = true,
            )
        }
        viewModelScope.launch {
            val page = YouTubeMusicClient.fetchAlbumOrPlaylistPage(
                playlistId = playlist.playlistId,
                authHeaders = auth.authHeaders(),
                fallbackTitle = playlist.title,
                fallbackArtworkUrl = playlist.artUrl,
                fallbackArtistName = fallbackArtistName,
                fallbackArtistBrowseId = fallbackArtistBrowseId,
                fallbackSubtitle = playlist.subtitle,
            )
            _state.update { cur ->
                if (cur.openPlaylist?.playlistId == playlist.playlistId) {
                    cur.copy(
                        openPlaylist = cur.openPlaylist.copy(
                            title = page.title.ifBlank { cur.openPlaylist.title },
                            artUrl = page.artworkUrl.ifBlank { cur.openPlaylist.artUrl },
                            subtitle = page.subtitle.ifBlank { cur.openPlaylist.subtitle },
                        ),
                        openAlbumPage = if (page.isAlbum) page else null,
                        openPlaylistTracks = page.tracks,
                        openPlaylistLoading = false,
                    )
                } else cur
            }
        }
    }

    fun closeOnlinePlaylist() {
        _state.update { it.copy(openPlaylist = null, openAlbumPage = null, openPlaylistTracks = emptyList(), openPlaylistLoading = false) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun playTracks(
        tracks: List<Track>,
        startIndex: Int,
        preserveAutomix: Boolean = false,
        startPositionMs: Long = 0L,
        pushCurrentToHistory: Boolean = true,
        explicitHistory: List<Track>? = null,
    ) {
        if (tracks.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        val target = tracks[safeIndex]
        val curState = _state.value
        val nextHistory = explicitHistory ?: if (pushCurrentToHistory) {
            QueueLogic.onStartManualTrack(curState.playedHistory, curState.currentTrack, target)
        } else {
            curState.playedHistory
        }
        pendingRestorePositionMs = 0L
        pendingRestoreTrackKey = ""
        if (shouldRouteThroughOnlinePlayer(target)) {
            if (!target.preferVideo && settingsStore.settings.value.preferLocalLosslessMatch) {
                val localMatch = com.mochy.android.lossless.LosslessSourceResolver.findBestLocalMatch(target, curState.tracks)
                if (localMatch != null) {
                    Log.i(TAG, "LosslessMatch HIT source=local online=\"${target.title}\" -> local=\"${localMatch.title}\"")
                    playTracks(
                        tracks.toMutableList().apply { set(safeIndex, localMatch) },
                        safeIndex,
                        preserveAutomix,
                        safeStartPos,
                        pushCurrentToHistory = false,
                        explicitHistory = nextHistory,
                    )
                    return
                }
            }
            playOnlineTrack(target, tracks, safeIndex, safeStartPos, explicitHistory = nextHistory)
            return
        }
        if (target.losslessSource == com.mochy.android.lossless.LosslessSourceKind.OPENSUBSONIC.name &&
            target.losslessItemId.isNotBlank()
        ) {
            activeScrobbledSongId = ""
            val sid = target.losslessItemId
            viewModelScope.launch { subsonicSource.scrobble(sid, submission = false) }
        }
        if (FormatBadge.isLossless(target.mimeType, target.filePath) && target.sampleRateHz > 0) {
            com.mochy.android.playback.UsbDacMixerHelper.applyIfSupported(
                getApplication(),
                target.sampleRateHz,
                target.bitsPerSample,
            )
        }
        userSelectedAudioOnlyTrackId = 0L
        officialAudioToken++
        officialAudioJob?.cancel()
        officialAudioJob = null
        VideoPlaybackBridge.clearVideo()
        tracks.forEach { trackById[it.id.toString()] = it }

        val c = controller
        if (c == null) {
            pendingPlayRequest = PendingPlayRequest(
                tracks,
                safeIndex,
                preserveAutomix,
                safeStartPos,
                pushCurrentToHistory = false,
                explicitHistory = nextHistory,
            )
            _state.update {
                it.copy(
                    queue = tracks,
                    queueIndex = safeIndex,
                    playedHistory = nextHistory,
                    currentTrack = target,
                )
            }
            PlaybackTransportBridge.notifyCommandsChanged()
            return
        }

        val hasOnlineInQueue = tracks.any { it.isOnline && it.uriString.isEmpty() && it.losslessSource.isEmpty() }
        val items = if (hasOnlineInQueue) {
            listOf(buildMediaItem(target))
        } else {
            tracks.map(::buildMediaItem)
        }
        val exoStartIndex = if (hasOnlineInQueue) 0 else safeIndex

        dismissError()
        awaitingReadyAfterResolve = false
        _positionMs.value = safeStartPos
        recovery.resetForNewTrack()
        recovery.noteValidPosition(safeStartPos)
        val switchingTrack = trackKey(target) != lastActivatedKey
        _state.update {
            it.copy(
                queue = tracks,
                queueIndex = safeIndex,
                playedHistory = nextHistory,
                durationMs = target.durationMs,
                isEnded = false,
                isResolvingStream = false,
                lyrics = if (switchingTrack) null else it.lyrics,
                lyricsLoading = if (switchingTrack) true else it.lyricsLoading,
                lyricsMessage = if (switchingTrack) "" else it.lyricsMessage,
                lyricOffsetMs = if (switchingTrack) 0L else it.lyricOffsetMs,
            )
        }
        c.setMediaItems(items, exoStartIndex, safeStartPos)
        c.prepare()
        c.play()
        PlaybackTransportBridge.notifyCommandsChanged()
        activateTrackMetadata(target)
        Log.i(TAG, "playLocal title=\"${target.title}\" startMs=$safeStartPos durMs=${target.durationMs} history=${nextHistory.size}")
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun playOnlineTrack(
        track: Track,
        contextList: List<Track> = listOf(track),
        indexInList: Int = 0,
        startPositionMs: Long = 0L,
        explicitHistory: List<Track>? = null,
    ) {
        dismissError()
        officialAudioToken++
        officialAudioJob?.cancel()
        officialAudioJob = null
        pendingRestorePositionMs = 0L
        pendingRestoreTrackKey = ""
        if (!_state.value.settings.upNextAutoplay) {
            automixJob?.cancel()
            automixJob = null
        }
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        val safeIndex = indexInList.coerceIn(0, contextList.lastIndex.coerceAtLeast(0))
        val cachedOfficial = if (shouldAttemptOfficialAudioSwap(track)) YouTubeMusicClient.getCachedOfficialAudioTrack(track) else null
        val immediateTrack = cachedOfficial ?: track
        val immediateQueue = if (cachedOfficial != null && safeIndex in contextList.indices) {
            contextList.toMutableList().apply { set(safeIndex, cachedOfficial) }
        } else {
            contextList
        }
        val curState = _state.value
        val nextHistory = explicitHistory ?: QueueLogic.onStartManualTrack(
            curState.playedHistory,
            curState.currentTrack,
            immediateTrack,
        )
        // Immediately stop previous song and reset timestamp/lyrics atomically so old song state
        // never flashes under the loading spinner while the new stream resolves.
        val newVideoGen = ++videoGeneration
        videoRetryCount = 0
        userSelectedAudioOnlyTrackId = 0L
        lastCachedSwitchOption = null
        cachedSwitchRetriedFresh = false
        lastVideoAudioStream = null
        lastWorkingVideoSpec = null
        if (track.preferVideo) {
            // Reserve the rounded 16:9 video slot IMMEDIATELY on frame 0 (no 6s square cover hang!).
            VideoPlaybackBridge.prepareLoadingVideoSlot(track.id, newVideoGen, 16f / 9f)
        } else {
            VideoPlaybackBridge.clearVideo()
        }
        if (!(track.preferVideo && VideoPlaybackBridge.stopAndClearDirect())) {
            controller?.stop()
            controller?.clearMediaItems()
        }
        _positionMs.value = safeStartPos
        _state.update {
            it.copy(
                currentTrack = immediateTrack,
                queue = immediateQueue,
                queueIndex = safeIndex,
                playedHistory = nextHistory,
                durationMs = immediateTrack.durationMs,
                isPlaying = false,
                isPlayIntended = true,
                isResolvingStream = true,
                isEnded = false,
                lyrics = null,
                lyricsLoading = true,
                lyricsMessage = "",
                lyricOffsetMs = 0L,
            )
        }
        PlaybackTransportBridge.notifyCommandsChanged()
        lastTrackTapAtMs = android.os.SystemClock.elapsedRealtime()
        lastPreloadHitAtMs = 0L
        if (track.preferVideo) {
            preloader.cancelAndInvalidate("video-track-start")
            activateTrackMetadata(track)
            val token = officialAudioToken
            val capHeight = VideoStreamSelector.getNetworkVideoCapHeight(getApplication())
            officialAudioJob = viewModelScope.launch {
                val source = VideoStreamSelector.resolveVideoSource(track.ytVideoId, maxHeight = capHeight)
                if (token != officialAudioToken || newVideoGen != videoGeneration || isCleared) return@launch
                if (source != null) {
                    val cacheHit = when (source) {
                        is ResolvedVideoSource.Hls -> source.cacheHit
                        is ResolvedVideoSource.Progressive -> source.cacheHit
                    }
                    Log.i(
                        "MochyStream",
                        "video-launch vid=${track.ytVideoId} preferVideo=${track.preferVideo} cacheHit=$cacheHit gen=$newVideoGen mode=${if (source is ResolvedVideoSource.Hls) "hls" else "progressive"}",
                    )
                    val started = startResolvedVideoSource(
                        track = track,
                        source = source,
                        gen = newVideoGen,
                        isAuto = true,
                        selectedHeight = null,
                        maxCapHeight = capHeight,
                        startPosMs = safeStartPos,
                        playWhenReady = true,
                    )
                    if (started) {
                        PlaybackTransportBridge.notifyCommandsChanged()
                        return@launch
                    }
                }
                showTransientError("Video unavailable — playing audio.")
                VideoPlaybackBridge.clearVideo()
                recovery.resolveAndPlay(track, safeStartPos)
            }
            return
        }
        // Non-video audio tracks: check configured OpenSubsonic server before falling back to online stream.
        val subsonicCfg = losslessSettingsStore.settings.value.subsonic
        if (!track.preferVideo && track.losslessSource.isEmpty() && subsonicCfg.isConfigured) {
            val token = officialAudioToken
            officialAudioJob = viewModelScope.launch {
                val res = losslessResolver.resolve(track, curState.tracks)
                if (token != officialAudioToken || isCleared) return@launch
                if (res is com.mochy.android.lossless.LosslessResolution.RemoteMatch) {
                    val losslessTrack = res.losslessTrack.toTrack().copy(
                        uriString = res.stream.url,
                        artUrl = res.losslessTrack.artUrl.ifBlank { track.artUrl },
                    )
                    Log.i(
                        "MochyLossless",
                        "swap source=opensubsonic vid=${track.ytVideoId} bits=${losslessTrack.bitsPerSample} sr=${losslessTrack.sampleRateHz}",
                    )
                    val updatedQueue = if (safeIndex in contextList.indices) {
                        contextList.toMutableList().apply { set(safeIndex, losslessTrack) }
                    } else {
                        listOf(losslessTrack)
                    }
                    playTracks(
                        updatedQueue,
                        safeIndex.coerceIn(0, updatedQueue.lastIndex),
                        preserveAutomix = true,
                        startPositionMs = safeStartPos,
                        pushCurrentToHistory = false,
                        explicitHistory = nextHistory,
                    )
                    return@launch
                }
                proceedWithOnlineAudio(track, immediateTrack, safeStartPos, cachedOfficial)
            }
            return
        }
        proceedWithOnlineAudio(track, immediateTrack, safeStartPos, cachedOfficial)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun proceedWithOnlineAudio(
        track: Track,
        immediateTrack: Track,
        safeStartPos: Long,
        cachedOfficial: Track?,
    ) {
        if (cachedOfficial != null) {
            Log.i(
                "MochyStream",
                "officialAudioSwap source=cache oldVid=${track.ytVideoId} newVid=${cachedOfficial.ytVideoId} mvt=${track.musicVideoType} -> ${cachedOfficial.musicVideoType} durMs=${cachedOfficial.durationMs}",
            )
        } else if (shouldAttemptOfficialAudioSwap(track) && YouTubeMusicClient.isNonOfficialVideoType(track.musicVideoType)) {
            preloader.cancelAndInvalidate("official-audio-resolve")
            val token = officialAudioToken
            val tResolve = android.os.SystemClock.elapsedRealtime()
            officialAudioJob = viewModelScope.launch {
                val resolvedTrack = YouTubeMusicClient.resolveOfficialAudioTrack(track, auth.authHeaders())
                if (token != officialAudioToken || isCleared) return@launch
                if (resolvedTrack.ytVideoId != track.ytVideoId) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - tResolve
                    Log.i(
                        "MochyStream",
                        "officialAudioSwap source=search oldVid=${track.ytVideoId} newVid=${resolvedTrack.ytVideoId} mvt=${track.musicVideoType} -> ${resolvedTrack.musicVideoType} durMs=${resolvedTrack.durationMs} elapsedMs=$elapsed",
                    )
                    _state.update { cur ->
                        val updatedQueue = if (cur.queueIndex in cur.queue.indices && cur.queue[cur.queueIndex].id == track.id) {
                            cur.queue.toMutableList().apply { set(cur.queueIndex, resolvedTrack) }
                        } else {
                            cur.queue
                        }
                        cur.copy(
                            currentTrack = resolvedTrack,
                            queue = updatedQueue,
                            durationMs = resolvedTrack.durationMs,
                        )
                    }
                }
                val preloaded = if (safeStartPos == 0L) preloader.consumeIfReady(resolvedTrack) else null
                if (preloaded != null) {
                    lastPreloadHitAtMs = lastTrackTapAtMs
                    val preloadAgeMs = (System.currentTimeMillis() - preloaded.preloadedAtMs).coerceAtLeast(0L)
                    val artCached = ArtworkLoader.getMemoryCached(resolvedTrack.artUrl) != null
                    Log.i(
                        "MochyStream",
                        "resolveSource=preload-hit vid=${resolvedTrack.ytVideoId} client=${preloaded.stream.client} itag=${preloaded.stream.itag} preloadAgeMs=$preloadAgeMs headBytes=${preloaded.headBytes} artCached=$artCached origSource=${preloaded.resolveSource}",
                    )
                    activateTrackMetadata(resolvedTrack)
                    recovery.startPreloadedStream(resolvedTrack, preloaded.stream, safeStartPos)
                } else {
                    activateTrackMetadata(resolvedTrack)
                    recovery.resolveAndPlay(resolvedTrack, safeStartPos)
                }
            }
            return
        }
        val preloaded = if (safeStartPos == 0L) preloader.consumeIfReady(immediateTrack) else null
        if (preloaded != null) {
            lastPreloadHitAtMs = lastTrackTapAtMs
            val preloadAgeMs = (System.currentTimeMillis() - preloaded.preloadedAtMs).coerceAtLeast(0L)
            val artCached = ArtworkLoader.getMemoryCached(immediateTrack.artUrl) != null
            Log.i(
                "MochyStream",
                "resolveSource=preload-hit vid=${immediateTrack.ytVideoId} client=${preloaded.stream.client} itag=${preloaded.stream.itag} preloadAgeMs=$preloadAgeMs headBytes=${preloaded.headBytes} artCached=$artCached origSource=${preloaded.resolveSource}",
            )
            activateTrackMetadata(immediateTrack)
            recovery.startPreloadedStream(immediateTrack, preloaded.stream, safeStartPos)
        } else {
            preloader.cancelAndInvalidate("track-start")
            activateTrackMetadata(immediateTrack)
            recovery.resolveAndPlay(immediateTrack, safeStartPos)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun startResolvedStream(track: Track, stream: ResolvedStream, resumePositionMs: Long = 0L) {
        val safePos = resumePositionMs.coerceAtLeast(0L)
        val resolved = track.copy(
            uriString = stream.url,
            mimeType = stream.mimeType,
            bitrateBps = stream.bitrateBps,
            durationMs = if (track.durationMs > 0L) track.durationMs else stream.durationMs,
            isOnline = true,
        )
        trackById[resolved.id.toString()] = resolved
        val c = controller ?: run {
            awaitingReadyAfterResolve = false
            _state.update { it.copy(isResolvingStream = false) }
            showTransientError("Playback service unavailable.")
            return
        }
        val item = buildMediaItem(resolved)
        _positionMs.value = safePos
        awaitingReadyAfterResolve = true
        lastPrepareAtMs = android.os.SystemClock.elapsedRealtime()
        // Keep loading spinner active until ExoPlayer reaches STATE_READY (eliminates premature flip + silent gap).
        _state.update { it.copy(currentTrack = resolved, durationMs = resolved.durationMs, isResolvingStream = true, isEnded = false) }
        // Ensure any previously active video surface is cleared when starting/recovering audio-only playback.
        lastVideoAudioStream = null
        lastWorkingVideoSpec = null
        lastCachedSwitchOption = null
        cachedSwitchRetriedFresh = false
        VideoPlaybackBridge.setSwitchingQuality(false)
        VideoPlaybackBridge.clearVideo()
        c.setMediaItem(item, safePos)
        c.prepare()
        c.play()
        PlaybackTransportBridge.notifyCommandsChanged()
        Log.i(TAG, "playOnline vid=${resolved.ytVideoId} title=\"${resolved.title}\" mime=${resolved.mimeType} kbps=${resolved.bitrateBps / 1000} startMs=$safePos durMs=${resolved.durationMs}")
        Log.i("MochyStream", "prepare vid=${resolved.ytVideoId} client=${stream.client} itag=${stream.itag} kbps=${resolved.bitrateBps / 1000} startMs=$safePos durMs=${resolved.durationMs}")
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun startResolvedVideoSource(
        track: Track,
        source: ResolvedVideoSource,
        gen: Long,
        isAuto: Boolean,
        selectedHeight: Int?,
        maxCapHeight: Int,
        startPosMs: Long,
        playWhenReady: Boolean,
    ): Boolean {
        return when (source) {
            is ResolvedVideoSource.Hls -> {
                val hls = source.hls
                val resolvedTrack = track.copy(
                    uriString = hls.masterUrl,
                    mimeType = "audio/mp4",
                    bitrateBps = hls.audioBitrateBps,
                    durationMs = if (track.durationMs > 0L) track.durationMs else hls.durationMs,
                    isOnline = true,
                    preferVideo = true,
                )
                trackById[resolvedTrack.id.toString()] = resolvedTrack
                awaitingReadyAfterResolve = true
                lastPrepareAtMs = android.os.SystemClock.elapsedRealtime()
                _positionMs.value = startPosMs
                _state.update {
                    it.copy(
                        currentTrack = resolvedTrack,
                        durationMs = resolvedTrack.durationMs,
                        isEnded = false,
                    )
                }
                VideoPlaybackBridge.playHlsVideo(
                    VideoHlsStreamSpec(
                        trackId = resolvedTrack.id,
                        generation = gen,
                        displayMediaItem = buildMediaItem(resolvedTrack),
                        masterUrl = hls.masterUrl,
                        userAgent = hls.userAgent,
                        resolutionLabel = hls.initialResolutionLabel,
                        availableHeights = hls.availableHeights,
                        isAutoQuality = isAuto,
                        selectedQualityHeight = selectedHeight,
                        maxCapHeight = maxCapHeight,
                        aspectRatio = hls.aspectRatio,
                        audioBitrateBps = hls.audioBitrateBps,
                        startPositionMs = startPosMs,
                        playWhenReady = playWhenReady,
                    ),
                )
            }
            is ResolvedVideoSource.Progressive -> {
                val pair = source.pair
                val resolvedTrack = track.copy(
                    uriString = pair.audio.url,
                    mimeType = pair.audio.mimeType,
                    bitrateBps = pair.audio.bitrateBps,
                    durationMs = if (track.durationMs > 0L) track.durationMs else pair.audio.durationMs,
                    isOnline = true,
                    preferVideo = true,
                )
                trackById[resolvedTrack.id.toString()] = resolvedTrack
                awaitingReadyAfterResolve = true
                lastPrepareAtMs = android.os.SystemClock.elapsedRealtime()
                _positionMs.value = startPosMs
                _state.update {
                    it.copy(
                        currentTrack = resolvedTrack,
                        durationMs = resolvedTrack.durationMs,
                        isEnded = false,
                    )
                }
                lastVideoAudioStream = pair.audio
                val spec = VideoStreamSpec(
                    trackId = resolvedTrack.id,
                    generation = gen,
                    displayMediaItem = buildMediaItem(resolvedTrack),
                    videoUrl = pair.video.url,
                    videoUserAgent = pair.video.userAgent,
                    videoItag = pair.video.itag,
                    audioUrl = pair.audio.url,
                    audioUserAgent = pair.audio.userAgent,
                    resolutionLabel = pair.resolutionLabel,
                    availableHeights = pair.availableHeights,
                    isAutoQuality = isAuto,
                    selectedQualityHeight = selectedHeight,
                    width = pair.video.width,
                    height = pair.video.height,
                    aspectRatio = pair.aspectRatio,
                    startPositionMs = startPosMs,
                    playWhenReady = playWhenReady,
                )
                lastWorkingVideoSpec = spec
                VideoPlaybackBridge.playMergedVideo(spec)
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun selectVideoQuality(option: VideoQualityOption) {
        val curTrack = _state.value.currentTrack ?: return
        if (!curTrack.isOnline || curTrack.ytVideoId.isBlank()) return
        val tSwitch = android.os.SystemClock.elapsedRealtime()
        val bridgePos = VideoPlaybackBridge.livePositionMs()
        val savedPosMs = maxOf(
            controller?.currentPosition ?: 0L,
            if (bridgePos >= 0L) bridgePos else 0L,
            _positionMs.value,
        ).coerceAtLeast(0L)
        val wasPlaying = _state.value.isPlayIntended || _state.value.isPlaying
        val vState = VideoPlaybackBridge.state.value
        val fromItag = vState.activeVideoItag

        if (option.isAudioOnly) {
            userSelectedAudioOnlyTrackId = curTrack.id
            videoQualityTimeoutJob?.cancel()
            officialAudioToken++
            officialAudioJob?.cancel()
            officialAudioJob = null
            lastVideoAudioStream = null
            lastWorkingVideoSpec = null
            val audioTrack = curTrack.copy(preferVideo = false)
            trackById[audioTrack.id.toString()] = audioTrack
            VideoPlaybackBridge.setSwitchingQuality(false)
            VideoPlaybackBridge.clearVideo()
            _positionMs.value = savedPosMs
            _state.update {
                it.copy(
                    currentTrack = audioTrack,
                    isResolvingStream = true,
                    isEnded = false,
                )
            }
            Log.i(
                "MochyStream",
                "videoQualitySwitchMs=${android.os.SystemClock.elapsedRealtime() - tSwitch} cacheHit=false fromItag=$fromItag toItag=audio target=AudioOnly pos=$savedPosMs->$savedPosMs",
            )
            recovery.resolveAndPlay(audioTrack, savedPosMs)
            return
        }

        // Fast instant path for active HLS stream (< 5 ms via TrackSelectionParameters, zero teardown/audio drop!).
        val capHeight = VideoStreamSelector.getNetworkVideoCapHeight(getApplication())
        val preferredHeight = if (option.isAuto) null else option.height
        if (vState.isVideoActive && vState.isHlsStream && curTrack.preferVideo) {
            lastCachedSwitchOption = option
            val ok = VideoPlaybackBridge.applyHlsQualitySelection(
                isAuto = option.isAuto,
                selectedHeight = preferredHeight,
                maxCapHeight = capHeight,
                targetLabel = option.label,
            )
            if (ok) {
                val toItag = preferredHeight ?: capHeight
                videoQualityTimeoutJob?.cancel()
                videoQualityTimeoutJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(5_000L)
                    if (VideoPlaybackBridge.state.value.isSwitchingQuality) {
                        VideoPlaybackBridge.setSwitchingQuality(false)
                    }
                }
                Log.i(
                    "MochyStream",
                    "videoQualitySwitchMs=${android.os.SystemClock.elapsedRealtime() - tSwitch} cacheHit=true mode=hls fromItag=$fromItag toItag=$toItag target=${option.label} pos=$savedPosMs->$savedPosMs",
                )
                return
            }
        }

        // Re-selecting a video quality after Audio only restores the rounded 16:9 slot immediately.
        userSelectedAudioOnlyTrackId = 0L
        val gen = ++videoGeneration
        videoRetryCount = 0
        val token = ++officialAudioToken
        officialAudioJob?.cancel()
        videoQualityTimeoutJob?.cancel()
        lastCachedSwitchOption = option
        cachedSwitchRetriedFresh = false
        VideoPlaybackBridge.setSwitchingQuality(true, option.label)
        videoQualityTimeoutJob = viewModelScope.launch {
            kotlinx.coroutines.delay(10_000L)
            if (VideoPlaybackBridge.state.value.isSwitchingQuality) {
                VideoPlaybackBridge.setSwitchingQuality(false)
            }
        }
        val prevSpec = lastWorkingVideoSpec
        officialAudioJob = viewModelScope.launch {
            val source = VideoStreamSelector.resolveVideoSource(
                videoId = curTrack.ytVideoId,
                maxHeight = capHeight,
                preferredHeight = preferredHeight,
                activeAudioOverride = lastVideoAudioStream,
            )
            if (token != officialAudioToken || gen != videoGeneration || isCleared) return@launch
            if (source == null) {
                VideoPlaybackBridge.setSwitchingQuality(false)
                videoQualityTimeoutJob?.cancel()
                if (prevSpec != null) {
                    showTransientError("Requested quality unavailable — keeping ${prevSpec.resolutionLabel}.")
                } else {
                    showTransientError("Requested quality unavailable.")
                }
                return@launch
            }
            val latestBridgePos = VideoPlaybackBridge.livePositionMs()
            val resumePos = if (latestBridgePos >= 0L) latestBridgePos else savedPosMs
            val cacheHit = when (source) {
                is ResolvedVideoSource.Hls -> source.cacheHit
                is ResolvedVideoSource.Progressive -> source.cacheHit
            }
            val toItag = when (source) {
                is ResolvedVideoSource.Hls -> preferredHeight ?: capHeight
                is ResolvedVideoSource.Progressive -> source.pair.video.itag
            }
            startResolvedVideoSource(
                track = curTrack.copy(preferVideo = true),
                source = source,
                gen = gen,
                isAuto = option.isAuto,
                selectedHeight = preferredHeight,
                maxCapHeight = capHeight,
                startPosMs = resumePos,
                playWhenReady = wasPlaying,
            )
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - tSwitch
            Log.i(
                "MochyStream",
                "videoQualitySwitchMs=$elapsedMs cacheHit=$cacheHit fromItag=$fromItag toItag=$toItag target=${option.label} pos=$savedPosMs->$resumePos",
            )
            PlaybackTransportBridge.notifyCommandsChanged()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun retryVideoStreamFresh(
        curTrack: Track,
        option: VideoQualityOption?,
        savedPosMs: Long,
        wasPlaying: Boolean,
        gen: Long,
    ) {
        val capHeight = VideoStreamSelector.getNetworkVideoCapHeight(getApplication())
        val isAuto = option?.isAuto ?: true
        val preferredHeight = if (option == null || option.isAuto) null else option.height
        val token = ++officialAudioToken
        officialAudioJob?.cancel()
        officialAudioJob = viewModelScope.launch {
            val fresh = VideoStreamSelector.resolveVideoSource(
                videoId = curTrack.ytVideoId,
                maxHeight = capHeight,
                preferredHeight = preferredHeight,
                activeAudioOverride = lastVideoAudioStream,
                forceRefresh = true,
            )
            if (token != officialAudioToken || gen != videoGeneration || isCleared) return@launch
            if (fresh == null) {
                VideoPlaybackBridge.setSwitchingQuality(false)
                videoQualityTimeoutJob?.cancel()
                showTransientError("Video stream unavailable — playing audio.")
                VideoPlaybackBridge.clearVideo()
                recovery.resolveAndPlay(curTrack.copy(preferVideo = false), savedPosMs)
                return@launch
            }
            startResolvedVideoSource(
                track = curTrack.copy(preferVideo = true),
                source = fresh,
                gen = gen,
                isAuto = isAuto,
                selectedHeight = preferredHeight,
                maxCapHeight = capHeight,
                startPosMs = savedPosMs,
                playWhenReady = wasPlaying,
            )
            PlaybackTransportBridge.notifyCommandsChanged()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun playPause() {
        val c = controller
        val videoActive = VideoPlaybackBridge.state.value.isVideoActive
        if (c == null) {
            if (videoActive) VideoPlaybackBridge.togglePlayPauseDirect()
            return
        }
        if (c.currentMediaItem == null) {
            // Never reload an active video from 0:00 if MediaController reconnects mid-rotation.
            if (videoActive && VideoPlaybackBridge.togglePlayPauseDirect()) {
                return
            }
            val cur = _state.value
            val restorePos = if (pendingRestorePositionMs > 0L && pendingRestoreTrackKey == trackKey(cur.currentTrack)) {
                pendingRestorePositionMs
            } else {
                0L
            }
            pendingRestorePositionMs = 0L
            pendingRestoreTrackKey = ""
            if (cur.queue.isNotEmpty() && cur.queueIndex in cur.queue.indices) {
                playTracks(cur.queue, cur.queueIndex, startPositionMs = restorePos)
            } else {
                cur.currentTrack?.let { playTracks(listOf(it), 0, startPositionMs = restorePos) }
            }
            return
        }
        if (c.playbackState == Player.STATE_ENDED) {
            c.seekTo(0L)
            c.play()
        } else if (c.playWhenReady) {
            c.pause()
        } else {
            c.play()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        pendingRestorePositionMs = 0L
        pendingRestoreTrackKey = ""
        recovery.lastValidPositionMs = clamped
        val c = controller
        if (c == null) {
            if (VideoPlaybackBridge.seekDirect(clamped)) {
                _positionMs.value = clamped
                _state.update { it.copy(isEnded = false) }
            }
            return
        }
        c.seekTo(clamped)
        _positionMs.value = clamped
        _state.update { it.copy(isEnded = false) }
    }

    fun next() {
        val cur = _state.value
        val c = controller ?: return
        val upcoming = cur.queue.drop((cur.queueIndex + 1).coerceAtLeast(0))
        val automixFallback = if (cur.settings.upNextAutoplay) cur.automixTracks.firstOrNull() else null
        val step = QueueLogic.stepNext(
            state = PlaybackHistoryState(
                currentTrack = cur.currentTrack,
                playedHistory = cur.playedHistory,
                upcomingQueue = upcoming,
            ),
            automixFallback = automixFallback,
        )
        when (step) {
            StepNextResult.None -> Unit
            is StepNextResult.PlayTrack -> {
                if (step.usedAutomixFallback) {
                    advanceAutomix(cur, step.target, step.state.playedHistory, "Next(Automix)")
                } else {
                    val nextIdx = cur.queueIndex + 1
                    val canSeekLocal = isLocalQueueSynced(c, cur) &&
                        nextIdx in cur.queue.indices &&
                        QueueLogic.stableTrackKey(cur.queue[nextIdx]) == QueueLogic.stableTrackKey(step.target)
                    if (canSeekLocal) {
                        _state.update { it.copy(queueIndex = nextIdx, playedHistory = step.state.playedHistory) }
                        c.seekTo(nextIdx, 0L)
                        PlaybackTransportBridge.notifyCommandsChanged()
                        refreshPreloadAfterReady("next-local")
                        Log.i(TAG, "Next(Local) -> \"${step.target.title}\" (history=${step.state.playedHistory.size})")
                    } else {
                        val (uiQ, uiIdx) = QueueLogic.toUiQueueAndIndex(step.target, step.state.upcomingQueue)
                        Log.i(TAG, "Next(HistoryQueue) -> \"${step.target.title}\" (history=${step.state.playedHistory.size} upcoming=${step.state.upcomingQueue.size})")
                        playTracks(
                            uiQ,
                            uiIdx,
                            preserveAutomix = true,
                            startPositionMs = 0L,
                            pushCurrentToHistory = false,
                            explicitHistory = step.state.playedHistory,
                        )
                    }
                }
            }
        }
    }

    fun previous() {
        val cur = _state.value
        val c = controller ?: return
        val effectivePosMs = if (c.currentMediaItem != null) c.currentPosition.coerceAtLeast(0L) else _positionMs.value
        val upcoming = cur.queue.drop((cur.queueIndex + 1).coerceAtLeast(0))
        val step = QueueLogic.stepPrevious(
            state = PlaybackHistoryState(
                currentTrack = cur.currentTrack,
                playedHistory = cur.playedHistory,
                upcomingQueue = upcoming,
            ),
            positionMs = effectivePosMs,
        )
        when (step) {
            StepPreviousResult.RestartCurrent -> {
                Log.i(TAG, "Previous(Restart) posMs=$effectivePosMs history=${cur.playedHistory.size}")
                c.seekTo(0L)
                _positionMs.value = 0L
                _state.update { it.copy(isEnded = false) }
            }
            is StepPreviousResult.PlayTrack -> {
                val prevIdx = cur.queueIndex - 1
                val canSeekLocal = isLocalQueueSynced(c, cur) &&
                    prevIdx in cur.queue.indices &&
                    QueueLogic.stableTrackKey(cur.queue[prevIdx]) == QueueLogic.stableTrackKey(step.target)
                if (canSeekLocal) {
                    _state.update { it.copy(queueIndex = prevIdx, playedHistory = step.state.playedHistory) }
                    c.seekTo(prevIdx, 0L)
                    PlaybackTransportBridge.notifyCommandsChanged()
                    refreshPreloadAfterReady("prev-local")
                    Log.i(TAG, "Previous(Local) -> \"${step.target.title}\" (history=${step.state.playedHistory.size})")
                } else {
                    val (uiQ, uiIdx) = QueueLogic.toUiQueueAndIndex(step.target, step.state.upcomingQueue)
                    Log.i(TAG, "Previous(History) -> \"${step.target.title}\" (history=${step.state.playedHistory.size} upcoming=${step.state.upcomingQueue.size})")
                    playTracks(
                        uiQ,
                        uiIdx,
                        preserveAutomix = true,
                        startPositionMs = 0L,
                        pushCurrentToHistory = false,
                        explicitHistory = step.state.playedHistory,
                    )
                }
            }
        }
    }

    fun toggleShuffle() {
        val next = !_state.value.shuffleEnabled
        controller?.shuffleModeEnabled = next
        _state.update { it.copy(shuffleEnabled = next) }
        refreshPreloadAfterReady("shuffle-toggle")
    }

    fun cycleRepeatMode() {
        val next = _state.value.repeatMode.next()
        controller?.repeatMode = when (next) {
            RepeatModeState.OFF -> Player.REPEAT_MODE_OFF
            RepeatModeState.ALL -> Player.REPEAT_MODE_ALL
            RepeatModeState.ONE -> Player.REPEAT_MODE_ONE
        }
        _state.update { it.copy(repeatMode = next) }
        refreshPreloadAfterReady("repeat-toggle")
    }

    fun updateLosslessSettings(transform: (com.mochy.android.lossless.LosslessSettings) -> com.mochy.android.lossless.LosslessSettings) {
        losslessSettingsStore.updateToggles(transform)
    }

    fun saveSubsonicConfig(config: com.mochy.android.lossless.OpenSubsonicConfig) {
        if (config.serverUrl.isBlank()) {
            _state.update { it.copy(subsonicStatusOk = false, subsonicStatusMessage = "Enter a server URL.") }
            return
        }
        if (!com.mochy.android.lossless.LosslessSettingsStore.isServerUrlAllowed(config.serverUrl, config.allowInsecureHttp)) {
            _state.update {
                it.copy(
                    subsonicStatusOk = false,
                    subsonicStatusMessage = "HTTPS required (or enable 'Allow insecure HTTP' for LAN/VPN only).",
                )
            }
            return
        }
        losslessSettingsStore.saveSubsonicConfig(config)
        _state.update { it.copy(subsonicStatusOk = true, subsonicStatusMessage = "Server settings saved securely.") }
    }

    fun testSubsonicConfig(config: com.mochy.android.lossless.OpenSubsonicConfig) {
        viewModelScope.launch {
            _state.update { it.copy(subsonicTesting = true, subsonicStatusMessage = "") }
            val status = subsonicSource.testConnection(config)
            _state.update {
                it.copy(
                    subsonicTesting = false,
                    subsonicStatusOk = status.ok,
                    subsonicStatusMessage = status.message,
                )
            }
        }
    }

    fun clearSubsonicConfig() {
        losslessSettingsStore.clearSubsonicConfig()
        _state.update {
            it.copy(
                subsonicStatusOk = false,
                subsonicStatusMessage = "",
                subsonicSearchResults = emptyList(),
                losslessSearchMode = if (it.losslessSearchMode == "subsonic") "youtube" else it.losslessSearchMode,
            )
        }
    }

    fun setLosslessSearchMode(mode: String) {
        _state.update { it.copy(losslessSearchMode = mode) }
        val q = _state.value.searchQuery.trim()
        if (mode != "youtube" && q.length >= 2) {
            searchLosslessMode(q, mode)
        }
    }

    fun searchLosslessMode(query: String, mode: String = _state.value.losslessSearchMode) {
        val q = query.trim()
        losslessSearchJob?.cancel()
        if (q.length < 2) {
            _state.update {
                it.copy(
                    archiveSearchResults = if (mode == "archive") emptyList() else it.archiveSearchResults,
                    archiveSearchLoading = false,
                    subsonicSearchResults = if (mode == "subsonic") emptyList() else it.subsonicSearchResults,
                    subsonicSearchLoading = false,
                )
            }
            return
        }
        losslessSearchJob = viewModelScope.launch {
            delay(320L)
            if (mode == "archive") {
                _state.update { it.copy(archiveSearchLoading = true) }
                val items = archiveSource.search(q, limit = 30).map { it.toTrack() }
                if (_state.value.searchQuery.trim() == q && _state.value.losslessSearchMode == "archive") {
                    _state.update { it.copy(archiveSearchResults = items, archiveSearchLoading = false) }
                }
            } else if (mode == "subsonic") {
                _state.update { it.copy(subsonicSearchLoading = true) }
                val items = subsonicSource.search(q, limit = 30).map { it.toTrack() }
                if (_state.value.searchQuery.trim() == q && _state.value.losslessSearchMode == "subsonic") {
                    _state.update { it.copy(subsonicSearchResults = items, subsonicSearchLoading = false) }
                }
            }
        }
    }

    fun playArchiveOrLosslessTrack(tracks: List<Track>, index: Int) {
        val chosen = tracks.getOrNull(index) ?: return
        if (chosen.losslessSource == com.mochy.android.lossless.LosslessSourceKind.INTERNET_ARCHIVE.name &&
            chosen.uriString.isBlank()
        ) {
            viewModelScope.launch {
                _state.update { it.copy(isResolvingStream = true) }
                val files = archiveSource.fetchItemFlacTracks(chosen.losslessItemId).map { it.toTrack() }
                _state.update { it.copy(isResolvingStream = false) }
                if (files.isNotEmpty()) {
                    playTracks(files, 0)
                } else {
                    showTransientError("No downloadable FLAC files found in this Archive item.")
                }
            }
            return
        }
        playTracks(tracks, index)
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
        val mode = _state.value.losslessSearchMode
        if (mode != "youtube") {
            searchLosslessMode(query, mode)
        }
    }

    fun refetchLyrics() {
        val track = _state.value.currentTrack ?: return
        lyricsCoordinator.refetch(track)
    }

    private fun activateTrackMetadata(track: Track) {
        val key = trackKey(track)
        val sameTrack = key.isNotEmpty() && key == lastActivatedKey
        lastActivatedKey = key
        val instantArt = if (track.isOnline) ArtworkLoader.getMemoryCached(track.artUrl) else null

        _state.update {
            it.copy(
                currentTrack = track,
                artwork = if (sameTrack) (instantArt ?: it.artwork) else instantArt,
                durationMs = if (track.durationMs > 0L) track.durationMs else it.durationMs,
                lyrics = if (sameTrack) it.lyrics else null,
                lyricsLoading = if (sameTrack) it.lyricsLoading else true,
                lyricsMessage = if (sameTrack) it.lyricsMessage else "",
            )
        }
        if (instantArt != null && !sameTrack) {
            viewModelScope.launch {
                val instantPalette = withContext(Dispatchers.Default) { ArtworkPaletteExtractor.extract(instantArt) }
                _state.update { cur ->
                    if (trackKey(cur.currentTrack) == key) cur.copy(palette = instantPalette) else cur
                }
            }
        }
        if (!sameTrack) {
            viewModelScope.launch(Dispatchers.IO) {
                val savedOffset = lyricsCoordinator.loadSavedOffset(track)
                db.recordPlay(track)
                val hist = db.getHistory(40)
                _state.update { cur ->
                    if (trackKey(cur.currentTrack) == key) cur.copy(lyricOffsetMs = savedOffset, history = hist)
                    else cur.copy(history = hist)
                }
            }
            if (_state.value.settings.upNextAutoplay) {
                refillAutomixIfNeeded(track)
            }
        }
        if (sameTrack && (_state.value.lyrics != null || _state.value.lyricsLoading)) {
            return
        }

        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            val enriched = if (track.isOnline) track else MediaScanner.enrichTrackFormat(getApplication(), track)
            if (!track.isOnline || trackById[enriched.id.toString()]?.uriString.isNullOrEmpty()) {
                trackById[enriched.id.toString()] = enriched
            }
            val art = if (track.isOnline) ArtworkLoader.load(track.artUrl) else MediaScanner.loadArtwork(getApplication(), enriched)
            val palette = withContext(Dispatchers.Default) { ArtworkPaletteExtractor.extract(art) }
            Log.i(TAG, "Palette extracted colors=${palette.meshColors.size} mono=${palette.isMonochrome}")
            _state.update { cur ->
                if (trackKey(cur.currentTrack) == key) {
                    val live = cur.currentTrack
                    // Never clobber resolved stream fields (uriString/bitrateBps/mimeType) when preload-hit finishes first.
                    val mergedTrack = if (track.isOnline && live != null && (live.bitrateBps > 0 || live.uriString.isNotEmpty())) {
                        live
                    } else {
                        enriched
                    }
                    cur.copy(currentTrack = mergedTrack, artwork = art, palette = palette, onlineCacheBytes = ArtworkLoader.cacheSizeBytes())
                } else cur
            }
        }

        lyricsCoordinator.fetchFor(track, bypassCache = false)
    }

    override fun onCleared() {
        isCleared = true
        progressJob?.cancel()
        enrichJob?.cancel()
        lyricsCoordinator.cancel()
        recovery.cancel()
        recovery.clearUrlCache()
        preloader.cancelAndInvalidate("onCleared")
        searchJob?.cancel()
        searchTabJobs.values.forEach { it.cancel() }
        searchTabJobs.clear()
        officialAudioToken++
        officialAudioJob?.cancel()
        automixJob?.cancel()
        errorClearJob?.cancel()
        PlaybackTransportBridge.unregister(transportCallbacks)
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        synchronized(dbCloseLock) {
            db.close()
        }
        super.onCleared()
    }

    companion object {
        private const val TAG = "Mochy"
        const val EXTRA_PREFER_VIDEO = "preferVideo"

        internal fun trackPrefersVideo(item: MediaItem): Boolean =
            item.mediaMetadata.extras?.getBoolean(EXTRA_PREFER_VIDEO, false) == true

        /**
         * Ensures online tracks with `preferVideo = true` always re-enter the video-aware launcher
         * on Previous, Next, History, or Queue revisits even when `uriString` was already resolved.
         */
        internal fun shouldRouteThroughOnlinePlayer(track: Track): Boolean =
            track.isOnline && track.losslessSource.isEmpty() && track.ytVideoId.isNotEmpty() && (track.uriString.isEmpty() || track.preferVideo)

        /** Audio-only tracks may swap to studio audio; explicit music videos must never swap. */
        internal fun shouldAttemptOfficialAudioSwap(track: Track): Boolean =
            !track.preferVideo && track.losslessSource.isEmpty()
    }
}

internal data class SearchCacheKey(
    val normalizedQuery: String,
    val category: SearchCategory,
) {
    companion object {
        fun of(query: String, category: SearchCategory): SearchCacheKey =
            SearchCacheKey(query.trim().lowercase(java.util.Locale.US), category)
    }
}

internal fun isSearchResponseCurrent(
    latestToken: Long,
    responseToken: Long,
    currentQuery: String,
    requestQuery: String,
    currentCategory: SearchCategory,
    requestCategory: SearchCategory,
): Boolean = latestToken == responseToken &&
    currentQuery.trim().equals(requestQuery.trim(), ignoreCase = true) &&
    currentCategory == requestCategory
