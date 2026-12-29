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
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.LocalTrackMatcher
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.online.OnlineShelf
import com.mochy.android.online.ResolvedStream
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.online.YouTubeMusicClient
import com.mochy.android.playback.AudioDspBridge
import com.mochy.android.playback.MochyPlaybackService
import com.mochy.android.playback.PreviousAction
import com.mochy.android.playback.QueueLogic
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.ui.theme.ArtworkPaletteExtractor
import com.mochy.android.ui.theme.MosaicPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val ytAccounts: List<AccountProfile> = emptyList(),
    val ytAuthBusy: Boolean = false,
    val ytPlaylists: List<OnlinePlaylist> = emptyList(),
    val ytHomeShelves: List<OnlineShelf> = emptyList(),
    val ytHomeLoading: Boolean = false,
    val ytSearchResults: List<Track> = emptyList(),
    val ytSearchLoading: Boolean = false,
    val selectedMoodFilter: String = "",
    val openPlaylist: OnlinePlaylist? = null,
    val openPlaylistTracks: List<Track> = emptyList(),
    val openPlaylistLoading: Boolean = false,
    val isResolvingStream: Boolean = false,
)

class MochyViewModel(application: Application) : AndroidViewModel(application) {
    private val auth = YouTubeAuthManager(application)
    private val db = MochyDatabase(application)
    private val settingsStore = SettingsStore(application)

    private val _state = MutableStateFlow(
        MochyUiState(
            ytSignedIn = auth.isSignedIn(),
            settings = settingsStore.settings.value,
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
    private var automixJob: Job? = null
    private var errorClearJob: Job? = null
    private data class PendingPlayRequest(
        val tracks: List<Track>,
        val startIndex: Int,
        val preserveAutomix: Boolean,
        val startPositionMs: Long,
    )

    private var pendingPlayRequest: PendingPlayRequest? = null
    private var pendingRestorePositionMs: Long = 0L
    private var pendingRestoreTrackKey: String = ""
    private val trackById = mutableMapOf<String, Track>()
    private var lastQueueSaveMs: Long = 0L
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
        onResolvingChanged = { resolving ->
            _state.update { it.copy(isResolvingStream = resolving, isEnded = if (resolving) false else it.isEnded) }
        },
        onStartResolvedStream = ::startResolvedStream,
        onError = ::showTransientError,
    )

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
            val c = controller
            val intended = c != null && c.playWhenReady &&
                playbackState != Player.STATE_ENDED &&
                playbackState != Player.STATE_IDLE
            _state.update { it.copy(isEnded = ended, isPlayIntended = intended) }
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
                    recovery.recoverOnlineStreamAtPosition(curTrack, reason = "PREMATURE_EOF", reportedPosMs = reported)
                } else {
                    handleTrackEnded()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error: ${error.errorCodeName} ${error.message}")
            val curTrack = _state.value.currentTrack
            if (curTrack != null && curTrack.isOnline) {
                val reported = controller?.currentPosition ?: 0L
                if (recovery.recoverOnlineStreamAtPosition(curTrack, reason = error.errorCodeName, reportedPosMs = reported)) {
                    return
                }
            }
            showTransientError("Playback failed (${error.errorCodeName.replace("ERROR_CODE_", "")}). Tap Retry or pick another track.")
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            val track = trackById[id] ?: return
            val idx = _state.value.queue.indexOfFirst { it.id == track.id }.takeIf { it >= 0 } ?: _state.value.queueIndex
            _state.update { it.copy(queueIndex = idx) }
            activateTrackMetadata(track)
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            val cur = _state.value.currentTrack ?: return
            for (group in tracks.groups) {
                if (!group.isSelected || group.type != androidx.media3.common.C.TRACK_TYPE_AUDIO) continue
                for (i in 0 until group.length) {
                    if (!group.isTrackSelected(i)) continue
                    val fmt = group.getTrackFormat(i)
                    val realBps = when {
                        fmt.averageBitrate > 0 -> fmt.averageBitrate
                        fmt.bitrate > 0 -> fmt.bitrate
                        else -> 0
                    }
                    val realHz = fmt.sampleRate.takeIf { it > 0 } ?: cur.sampleRateHz
                    val realMime = fmt.sampleMimeType?.takeIf { it.isNotEmpty() } ?: cur.mimeType
                    if (realBps > 0 && (cur.bitrateBps <= 0 || cur.isOnline)) {
                        val updated = cur.copy(
                            bitrateBps = if (realBps > 0) realBps else cur.bitrateBps,
                            sampleRateHz = realHz,
                            mimeType = realMime,
                        )
                        _state.update { stateNow ->
                            if (trackKey(stateNow.currentTrack) == trackKey(cur)) stateNow.copy(currentTrack = updated) else stateNow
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
        loadDbSnapshot()
        connectController()
        startProgressTicker()
        viewModelScope.launch {
            settingsStore.settings.collect { s ->
                _state.update { it.copy(settings = s, onlineCacheBytes = ArtworkLoader.cacheSizeBytes()) }
                AudioDspBridge.update(s.eqEnabled, s.eqPreset, s.loudnessBoostMb)
            }
        }
        if (settingsStore.settings.value.onlineDiscoveryEnabled) {
            refreshYouTube(verifyAccount = auth.isSignedIn())
        }
    }

    private fun handleTrackEnded() {
        val cur = _state.value
        if (cur.repeatMode == RepeatModeState.ONE && cur.currentTrack != null) {
            controller?.seekTo(0L)
            controller?.play()
            return
        }
        val nextUserIdx = cur.queueIndex + 1
        if (nextUserIdx in cur.queue.indices) {
            // User Queue ("Up Next") plays before Automix.
            if (cur.currentTrack?.isOnline == true || cur.queue[nextUserIdx].isOnline) {
                playTracks(cur.queue, nextUserIdx)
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

    private fun playNextFromAutomix() {
        val cur = _state.value
        if (cur.automixTracks.isEmpty()) return
        val nextTrack = cur.automixTracks.first()
        val remaining = cur.automixTracks.drop(1)
        _state.update { it.copy(automixTracks = remaining) }
        Log.i(TAG, "Automix (∞) advancing -> \"${nextTrack.title}\" (remaining=${remaining.size})")
        playTracks(listOf(nextTrack), 0, preserveAutomix = true)
        if (remaining.size < 3 && cur.settings.upNextAutoplay) {
            refillAutomixIfNeeded(nextTrack)
        }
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
            val currentKeys = (_state.value.queue.map { it.ytVideoId } + _state.value.currentTrack?.ytVideoId.orEmpty()).toSet()
            val merged = (_state.value.automixTracks + page.tracks)
                .distinctBy { it.ytVideoId }
                .filterNot { it.ytVideoId in currentKeys }
            _state.update { it.copy(automixTracks = merged, automixLoading = false) }
            Log.i(TAG, "Automix (∞) loaded=${page.tracks.size} total=${merged.size} seed=$vid")
        }
    }

    private fun loadDbSnapshot() {
        viewModelScope.launch(Dispatchers.IO) {
            val likes = db.getLikedTracks()
            val pls = db.getPlaylists()
            val hist = db.getHistory(40)
            val recents = db.getRecentSearches(12)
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
                            playTracks(pending.tracks, pending.startIndex, pending.preserveAutomix, pending.startPositionMs)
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
                    val cur = _state.value
                    if (cur.durationMs != dur || cur.isPlaying != c.isPlaying || cur.isPlayIntended != intended) {
                        _state.update { it.copy(durationMs = dur, isPlaying = c.isPlaying, isPlayIntended = intended) }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastQueueSaveMs > 6_000L && cur.queue.isNotEmpty()) {
                        lastQueueSaveMs = now
                        val q = cur.queue
                        val idx = cur.queueIndex.coerceAtLeast(0)
                        viewModelScope.launch(Dispatchers.IO) { db.saveQueueState(q, idx, pos) }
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
            val found = runCatching { MediaScanner.scanDeviceAudio(getApplication(), includeVoiceNotes = includeVoice) }
                .getOrElse { e ->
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
                    .build(),
            )
            .build()

    private fun isLocalQueueSynced(c: MediaController?, before: MochyUiState): Boolean {
        val curTrack = before.currentTrack ?: return false
        return c != null && !curTrack.isOnline && c.mediaItemCount == before.queue.size
    }

    // Play Next / Add to Queue places songs in User Queue ("Up Next"), ahead of Automix.
    fun addNextInQueue(track: Track) {
        val before = _state.value
        val insertAt = (before.queueIndex + 1).coerceIn(0, before.queue.size)
        trackById[track.id.toString()] = track
        _state.update { cur ->
            val q = cur.queue.toMutableList()
            val idx = (cur.queueIndex + 1).coerceIn(0, q.size)
            q.add(idx, track)
            cur.copy(queue = q)
        }
        val c = controller
        if (isLocalQueueSynced(c, before) &&
            !track.isOnline &&
            track.uriString.isNotEmpty() &&
            insertAt <= c!!.mediaItemCount
        ) {
            c.addMediaItem(insertAt, buildMediaItem(track))
        }
    }

    fun addToEndOfQueue(track: Track) {
        val before = _state.value
        trackById[track.id.toString()] = track
        _state.update { cur -> cur.copy(queue = cur.queue + track) }
        val c = controller
        if (isLocalQueueSynced(c, before) && !track.isOnline && track.uriString.isNotEmpty()) {
            c!!.addMediaItem(buildMediaItem(track))
        }
    }

    fun startAutomixFrom(track: Track) {
        automixSeedVideoId = ""
        automixContinuation = ""
        _state.update { it.copy(automixTracks = emptyList()) }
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

    fun removeRecentSearch(query: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.removeRecentSearch(query)
            _state.update { it.copy(recentSearches = db.getRecentSearches(12)) }
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch(Dispatchers.IO) {
            db.clearRecentSearches()
            _state.update { it.copy(recentSearches = emptyList()) }
        }
    }

    fun recordRecentSearch(query: String, title: String = "", artUrl: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            db.addRecentSearch(query, title, artUrl)
            _state.update { it.copy(recentSearches = db.getRecentSearches(12)) }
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
            _state.update { it.copy(ytHomeLoading = true, ytAuthBusy = verifyAccount) }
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
                _state.update {
                    it.copy(
                        ytSignedIn = info.signedIn,
                        ytAccountName = displayName,
                        ytAccountHandle = displayHandle,
                        ytAccounts = profiles,
                        ytAuthBusy = false,
                    )
                }
                val activeHeaders = auth.authHeaders()
                if (info.signedIn) {
                    val pls = YouTubeMusicClient.fetchLibraryPlaylists(activeHeaders)
                    _state.update { it.copy(ytPlaylists = pls) }
                } else {
                    _state.update { it.copy(ytPlaylists = emptyList()) }
                }
            } else {
                _state.update { it.copy(ytAuthBusy = false) }
            }
            val shelves = YouTubeMusicClient.fetchHomeShelves(auth.authHeaders())
            _state.update { it.copy(ytHomeShelves = shelves, ytHomeLoading = false) }
        }
    }

    fun searchYouTube(query: String) {
        val q = query.trim()
        _state.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (q.length < 2) {
            _state.update { it.copy(ytSearchResults = emptyList(), ytSearchLoading = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(260L)
            _state.update { it.copy(ytSearchLoading = true) }
            val results = YouTubeMusicClient.searchSongs(q, auth.authHeaders())
            Log.i(TAG, "YT search len=${q.length} results=${results.size}")
            if (_state.value.searchQuery.trim() == q) {
                _state.update { it.copy(ytSearchResults = results, ytSearchLoading = false) }
                if (results.isNotEmpty()) recordRecentSearch(q, results.first().title, results.first().artUrl)
            }
        }
    }

    fun openOnlinePlaylist(playlist: OnlinePlaylist) {
        _state.update {
            it.copy(openPlaylist = playlist, openLocalPlaylist = null, openPlaylistTracks = emptyList(), openPlaylistLoading = true)
        }
        viewModelScope.launch {
            val tracks = YouTubeMusicClient.fetchPlaylistTracks(playlist.playlistId, auth.authHeaders())
            _state.update { cur ->
                if (cur.openPlaylist?.playlistId == playlist.playlistId) {
                    cur.copy(openPlaylistTracks = tracks, openPlaylistLoading = false)
                } else cur
            }
        }
    }

    fun closeOnlinePlaylist() {
        _state.update { it.copy(openPlaylist = null, openPlaylistTracks = emptyList(), openPlaylistLoading = false) }
    }

    fun playTracks(
        tracks: List<Track>,
        startIndex: Int,
        preserveAutomix: Boolean = false,
        startPositionMs: Long = 0L,
    ) {
        if (tracks.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        val target = tracks[safeIndex]
        pendingRestorePositionMs = 0L
        pendingRestoreTrackKey = ""
        if (target.isOnline && target.ytVideoId.isNotEmpty() && target.uriString.isEmpty()) {
            if (settingsStore.settings.value.preferLocalLosslessMatch) {
                val localMatch = LocalTrackMatcher.findBestLocalMatch(target, _state.value.tracks)
                if (localMatch != null) {
                    Log.i(TAG, "LocalTrackMatcher HIT online=\"${target.title}\" -> local=\"${localMatch.title}\"")
                    playTracks(
                        tracks.toMutableList().apply { set(safeIndex, localMatch) },
                        safeIndex,
                        preserveAutomix,
                        safeStartPos,
                    )
                    return
                }
            }
            playOnlineTrack(target, tracks, safeIndex, safeStartPos)
            return
        }
        tracks.forEach { trackById[it.id.toString()] = it }

        val c = controller
        if (c == null) {
            pendingPlayRequest = PendingPlayRequest(tracks, safeIndex, preserveAutomix, safeStartPos)
            _state.update { it.copy(queue = tracks, queueIndex = safeIndex, currentTrack = target) }
            return
        }

        val items = tracks.map(::buildMediaItem)

        dismissError()
        _positionMs.value = safeStartPos
        recovery.resetForNewTrack()
        recovery.noteValidPosition(safeStartPos)
        val switchingTrack = trackKey(target) != lastActivatedKey
        _state.update {
            it.copy(
                queue = tracks,
                queueIndex = safeIndex,
                durationMs = target.durationMs,
                isEnded = false,
                isResolvingStream = false,
                lyrics = if (switchingTrack) null else it.lyrics,
                lyricsLoading = if (switchingTrack) true else it.lyricsLoading,
                lyricsMessage = if (switchingTrack) "" else it.lyricsMessage,
                lyricOffsetMs = if (switchingTrack) 0L else it.lyricOffsetMs,
            )
        }
        c.setMediaItems(items, safeIndex, safeStartPos)
        c.prepare()
        c.play()
        activateTrackMetadata(target)
        Log.i(TAG, "playLocal title=\"${target.title}\" startMs=$safeStartPos durMs=${target.durationMs}")
    }

    fun playOnlineTrack(
        track: Track,
        contextList: List<Track> = listOf(track),
        indexInList: Int = 0,
        startPositionMs: Long = 0L,
    ) {
        dismissError()
        pendingRestorePositionMs = 0L
        pendingRestoreTrackKey = ""
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        // Immediately stop previous song and reset timestamp/lyrics atomically so old song state
        // never flashes under "Resolving..." while NewPipe resolves the new stream.
        controller?.stop()
        controller?.clearMediaItems()
        _positionMs.value = safeStartPos
        _state.update {
            it.copy(
                currentTrack = track,
                queue = contextList,
                queueIndex = indexInList.coerceIn(0, contextList.lastIndex.coerceAtLeast(0)),
                durationMs = track.durationMs,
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
        activateTrackMetadata(track)
        recovery.resolveAndPlay(track, safeStartPos)
    }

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
            _state.update { it.copy(isResolvingStream = false) }
            showTransientError("Playback service unavailable.")
            return
        }
        val item = MediaItem.Builder()
            .setMediaId(resolved.id.toString())
            .setUri(Uri.parse(stream.url))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(resolved.title)
                    .setArtist(resolved.artist)
                    .setAlbumTitle(resolved.album)
                    .build(),
            )
            .build()
        _positionMs.value = safePos
        _state.update { it.copy(currentTrack = resolved, durationMs = resolved.durationMs, isResolvingStream = false, isEnded = false) }
        c.setMediaItem(item, safePos)
        c.prepare()
        c.play()
        Log.i(TAG, "playOnline vid=${resolved.ytVideoId} title=\"${resolved.title}\" mime=${resolved.mimeType} kbps=${resolved.bitrateBps / 1000} startMs=$safePos durMs=${resolved.durationMs}")
    }

    fun playPause() {
        val c = controller ?: return
        if (c.currentMediaItem == null) {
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

    fun seekTo(positionMs: Long) {
        val c = controller ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        pendingRestorePositionMs = 0L
        pendingRestoreTrackKey = ""
        recovery.lastValidPositionMs = clamped
        c.seekTo(clamped)
        _positionMs.value = clamped
        _state.update { it.copy(isEnded = false) }
    }

    fun next() {
        val cur = _state.value
        val c = controller ?: return
        if (c.hasNextMediaItem()) {
            c.seekToNextMediaItem()
        } else if (cur.queueIndex + 1 in cur.queue.indices) {
            playTracks(cur.queue, cur.queueIndex + 1)
        } else if (cur.settings.upNextAutoplay && cur.automixTracks.isNotEmpty()) {
            playNextFromAutomix()
        }
    }

    fun previous() {
        val cur = _state.value
        val c = controller ?: return
        val action = QueueLogic.onPreviousPressed(c.currentPosition, c.hasPreviousMediaItem() || cur.queueIndex > 0)
        if (action == PreviousAction.RESTART_CURRENT) {
            c.seekTo(0L)
            _positionMs.value = 0L
        } else if (c.hasPreviousMediaItem()) {
            c.seekToPreviousMediaItem()
        } else if (cur.queueIndex - 1 in cur.queue.indices) {
            playTracks(cur.queue, cur.queueIndex - 1)
        }
    }

    fun toggleShuffle() {
        val next = !_state.value.shuffleEnabled
        controller?.shuffleModeEnabled = next
        _state.update { it.copy(shuffleEnabled = next) }
    }

    fun cycleRepeatMode() {
        val next = _state.value.repeatMode.next()
        controller?.repeatMode = when (next) {
            RepeatModeState.OFF -> Player.REPEAT_MODE_OFF
            RepeatModeState.ALL -> Player.REPEAT_MODE_ALL
            RepeatModeState.ONE -> Player.REPEAT_MODE_ONE
        }
        _state.update { it.copy(repeatMode = next) }
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun adjustLyricOffset(deltaMs: Long) {
        val track = _state.value.currentTrack ?: return
        lyricsCoordinator.adjustOffset(track, _state.value.lyricOffsetMs, deltaMs)
    }

    fun resetLyricOffset() {
        val track = _state.value.currentTrack ?: return
        lyricsCoordinator.resetOffset(track)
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
            trackById[enriched.id.toString()] = enriched
            val art = if (track.isOnline) ArtworkLoader.load(track.artUrl) else MediaScanner.loadArtwork(getApplication(), enriched)
            val palette = withContext(Dispatchers.Default) { ArtworkPaletteExtractor.extract(art) }
            Log.i(TAG, "Palette extracted colors=${palette.meshColors.size} mono=${palette.isMonochrome}")
            _state.update { cur ->
                if (trackKey(cur.currentTrack) == key) {
                    cur.copy(currentTrack = enriched, artwork = art, palette = palette, onlineCacheBytes = ArtworkLoader.cacheSizeBytes())
                } else cur
            }
        }

        lyricsCoordinator.fetchFor(track, bypassCache = false)
    }

    override fun onCleared() {
        progressJob?.cancel()
        enrichJob?.cancel()
        lyricsCoordinator.cancel()
        recovery.cancel()
        searchJob?.cancel()
        automixJob?.cancel()
        errorClearJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        db.close()
        super.onCleared()
    }

    companion object {
        private const val TAG = "Mochy"
    }
}
