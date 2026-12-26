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
import com.mochy.android.online.AccountProfile
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.LocalTrackMatcher
import com.mochy.android.online.NewPipeStreamResolver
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

data class MochyUiState(
    val tracks: List<Track> = emptyList(),
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    val currentTrack: Track? = null,
    val artwork: Bitmap? = null,
    val palette: MosaicPalette = MosaicPalette(),
    val isPlaying: Boolean = false,
    val isScanning: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val lyrics: ParsedLyrics? = null,
    val lyricsLoading: Boolean = false,
    val lyricsMessage: String = "",
    val lyricOffsetMs: Long = 0L,
    val searchQuery: String = "",
    val statusError: String = "",
    // Persistence state
    val likedTracks: List<Track> = emptyList(),
    val likedKeys: Set<String> = emptySet(),
    val savedPlaylists: List<SavedPlaylist> = emptyList(),
    val history: List<Track> = emptyList(),
    val recentSearches: List<RecentSearchEntry> = emptyList(),
    val settings: MochySettings = MochySettings(),
    val onlineCacheBytes: Long = 0L,
    val openLocalPlaylist: SavedPlaylist? = null,
    val openLocalPlaylistTracks: List<Track> = emptyList(),
    // Signed-in YouTube Music state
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

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var enrichJob: Job? = null
    private var lyricsJob: Job? = null
    private var streamJob: Job? = null
    private var searchJob: Job? = null
    private var errorClearJob: Job? = null
    private var pendingAutoPlayTrack: Track? = null
    private val trackById = mutableMapOf<String, Track>()
    private var streamCandidates: List<ResolvedStream> = emptyList()
    private var streamAttemptIndex: Int = 0
    private var lastQueueSaveMs: Long = 0L

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            val c = controller
            Log.i(TAG, "isPlaying=$isPlaying pos=${c?.currentPosition ?: 0} dur=${c?.duration ?: 0}")
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ended = playbackState == Player.STATE_ENDED
            _state.update { it.copy(isEnded = ended) }
            val label = when (playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> playbackState.toString()
            }
            Log.i(TAG, "playbackState=$label pos=${controller?.currentPosition ?: 0} dur=${controller?.duration ?: 0}")
            if (ended) {
                val cur = _state.value
                // Advance to next track in online-backed queue cleanly if available.
                val nextIdx = cur.queueIndex + 1
                if (cur.repeatMode == RepeatModeState.ONE && cur.currentTrack != null) {
                    controller?.seekTo(0L)
                    controller?.play()
                } else if (cur.currentTrack?.isOnline == true && nextIdx in cur.queue.indices) {
                    playTracks(cur.queue, nextIdx)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error: ${error.errorCodeName} ${error.message}")
            val curTrack = _state.value.currentTrack
            // Auto-retry next verified audio stream candidate on HTTP 403 / IO failures (max 3 candidates).
            if (curTrack != null && curTrack.isOnline && streamAttemptIndex + 1 < streamCandidates.size) {
                streamAttemptIndex++
                val nextStream = streamCandidates[streamAttemptIndex]
                Log.w(TAG, "Retrying backup stream #${streamAttemptIndex + 1}/${streamCandidates.size} mime=${nextStream.mimeType} kbps=${nextStream.bitrateBps / 1000}")
                startResolvedStream(curTrack, nextStream)
                return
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
            _state.update { cur ->
                cur.copy(
                    likedTracks = likes,
                    likedKeys = likes.map { MochyDatabase.trackKey(it) }.toSet(),
                    savedPlaylists = pls,
                    history = hist,
                    recentSearches = recents,
                    onlineCacheBytes = cacheBytes,
                    queue = if (cur.queue.isEmpty() && savedQueue != null) savedQueue.first else cur.queue,
                    queueIndex = if (cur.currentTrack == null && savedQueue != null) savedQueue.second else cur.queueIndex,
                    currentTrack = cur.currentTrack ?: restoredTrack,
                    artwork = cur.artwork ?: restoredArt,
                    palette = if (cur.currentTrack == null && restoredPalette != null) restoredPalette else cur.palette,
                    positionMs = if (cur.currentTrack == null && savedQueue != null) savedQueue.third else cur.positionMs,
                )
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
                        val pending = pendingAutoPlayTrack
                        if (pending != null) {
                            pendingAutoPlayTrack = null
                            playTracks(listOf(pending), 0)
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

    // 50 ms ticker gives silky 20 Hz word-sweep progression for live lyrics!
    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            while (isActive) {
                val c = controller
                if (c != null && c.currentMediaItem != null) {
                    val pos = c.currentPosition.coerceAtLeast(0L)
                    val dur = c.duration.takeIf { it > 0L } ?: _state.value.currentTrack?.durationMs ?: 0L
                    _state.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            isPlaying = c.isPlaying,
                        )
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastQueueSaveMs > 6_000L && _state.value.queue.isNotEmpty()) {
                        lastQueueSaveMs = now
                        val q = _state.value.queue
                        val idx = _state.value.queueIndex.coerceAtLeast(0)
                        viewModelScope.launch(Dispatchers.IO) { db.saveQueueState(q, idx, pos) }
                    }
                }
                delay(if (_state.value.isPlaying) 48L else 250L)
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
        settingsStore.update(transform)
        val cur = settingsStore.settings.value
        if (cur.includeVoiceNotes != prevInclude) scanLibrary()
        if (cur.onlineDiscoveryEnabled && !prevOnline) refreshYouTube(verifyAccount = auth.isSignedIn())
    }

    fun selectAccountProfile(index: Int) {
        settingsStore.update { it.copy(activeAccountIndex = index) }
        val profile = _state.value.ytAccounts.getOrNull(index)
        if (profile != null) {
            _state.update { it.copy(ytAccountName = profile.name, ytAccountHandle = profile.handle) }
        }
    }

    fun clearOnlineArtworkCache() {
        ArtworkLoader.clearCache()
        _state.update { it.copy(onlineCacheBytes = 0L) }
    }

    fun clearAllLyricsCache() {
        LyricsRepository.clearAllCache()
        _state.value.currentTrack?.let { fetchLyricsFor(it, bypassCache = true) }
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

    fun deleteLocalPlaylist(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            db.deletePlaylist(id)
            _state.update {
                it.copy(
                    savedPlaylists = db.getPlaylists(),
                    openLocalPlaylist = if (it.openLocalPlaylist?.id == id) null else it.openLocalPlaylist,
                )
            }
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

    fun addNextInQueue(track: Track) {
        _state.update { cur ->
            val q = cur.queue.toMutableList()
            val insertAt = (cur.queueIndex + 1).coerceIn(0, q.size)
            q.add(insertAt, track)
            cur.copy(queue = q)
        }
    }

    fun addToEndOfQueue(track: Track) {
        _state.update { cur -> cur.copy(queue = cur.queue + track) }
    }

    fun removeFromQueue(index: Int) {
        _state.update { cur ->
            if (index !in cur.queue.indices) return@update cur
            val q = cur.queue.toMutableList().apply { removeAt(index) }
            val newIdx = when {
                q.isEmpty() -> -1
                index < cur.queueIndex -> cur.queueIndex - 1
                else -> cur.queueIndex.coerceAtMost(q.lastIndex)
            }
            cur.copy(queue = q, queueIndex = newIdx)
        }
    }

    fun clearQueue() {
        controller?.stop()
        controller?.clearMediaItems()
        _state.update { it.copy(queue = emptyList(), queueIndex = -1, currentTrack = null, isPlaying = false, positionMs = 0L) }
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
                _state.update {
                    it.copy(
                        ytSignedIn = info.signedIn,
                        ytAccountName = info.name,
                        ytAccountHandle = info.handle,
                        ytAccounts = profiles,
                        ytAuthBusy = false,
                    )
                }
                Log.i(TAG, "YT account menu signedIn=${info.signedIn} hasName=${info.name.isNotEmpty()} profiles=${profiles.size}")
                if (info.signedIn) {
                    val pls = YouTubeMusicClient.fetchLibraryPlaylists(headers)
                    Log.i(TAG, "YT library playlists count=${pls.size}")
                    _state.update { it.copy(ytPlaylists = pls) }
                } else {
                    _state.update { it.copy(ytPlaylists = emptyList()) }
                }
            } else {
                _state.update { it.copy(ytAuthBusy = false) }
            }
            val shelves = YouTubeMusicClient.fetchHomeShelves(auth.authHeaders())
            Log.i(TAG, "YT home shelves count=${shelves.size}")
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
            delay(280L)
            _state.update { it.copy(ytSearchLoading = true) }
            val results = YouTubeMusicClient.searchSongs(q, auth.authHeaders())
            Log.i(TAG, "YT search len=${q.length} results=${results.size}")
            if (_state.value.searchQuery.trim() == q) {
                _state.update { it.copy(ytSearchResults = results, ytSearchLoading = false) }
                if (results.isNotEmpty()) {
                    recordRecentSearch(q, results.first().title, results.first().artUrl)
                }
            }
        }
    }

    fun openOnlinePlaylist(playlist: OnlinePlaylist) {
        _state.update {
            it.copy(
                openPlaylist = playlist,
                openLocalPlaylist = null,
                openPlaylistTracks = emptyList(),
                openPlaylistLoading = true,
            )
        }
        viewModelScope.launch {
            val tracks = YouTubeMusicClient.fetchPlaylistTracks(playlist.playlistId, auth.authHeaders())
            Log.i(TAG, "YT playlist opened id=${playlist.playlistId.take(6)} tracks=${tracks.size}")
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

    fun playTracks(tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val target = tracks[safeIndex]
        if (target.isOnline && target.ytVideoId.isNotEmpty() && target.uriString.isEmpty()) {
            // Prefer true local lossless master if enabled and matched!
            if (settingsStore.settings.value.preferLocalLosslessMatch) {
                val localMatch = LocalTrackMatcher.findBestLocalMatch(target, _state.value.tracks)
                if (localMatch != null) {
                    Log.i(TAG, "LocalTrackMatcher HIT online=\"${target.title}\" -> local=\"${localMatch.title}\" (${localMatch.mimeType})")
                    playTracks(tracks.toMutableList().apply { set(safeIndex, localMatch) }, safeIndex)
                    return
                }
            }
            playOnlineTrack(target, tracks, safeIndex)
            return
        }
        tracks.forEach { trackById[it.id.toString()] = it }

        val c = controller
        if (c == null) {
            pendingAutoPlayTrack = target
            _state.update { it.copy(queue = tracks, queueIndex = safeIndex, currentTrack = target) }
            return
        }

        val items = tracks.map { t ->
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
        }

        dismissError()
        _state.update {
            it.copy(
                queue = tracks,
                queueIndex = safeIndex,
                isEnded = false,
                isResolvingStream = false,
            )
        }
        c.setMediaItems(items, safeIndex, 0L)
        c.prepare()
        c.play()
        activateTrackMetadata(target)
        Log.i(TAG, "playLocal title=\"${target.title}\" durMs=${target.durationMs}")
    }

    fun playOnlineTrack(track: Track, contextList: List<Track> = listOf(track), indexInList: Int = 0) {
        streamJob?.cancel()
        streamCandidates = emptyList()
        streamAttemptIndex = 0
        dismissError()
        _state.update {
            it.copy(
                currentTrack = track,
                queue = contextList,
                queueIndex = indexInList.coerceIn(0, contextList.lastIndex.coerceAtLeast(0)),
                isResolvingStream = true,
                isEnded = false,
            )
        }
        activateTrackMetadata(track)
        streamJob = viewModelScope.launch {
            var candidates = NewPipeStreamResolver.resolveAudioStreams(track.ytVideoId)
            if (candidates.isEmpty()) {
                Log.w(TAG, "NewPipe returned 0 verified streams for vid=${track.ytVideoId}; probing anonymous fallback")
                candidates = YouTubeMusicClient.resolveVerifiedAudioStreams(track.ytVideoId)
            }
            if (candidates.isEmpty()) {
                Log.w(TAG, "No verified playable audio stream for vid=${track.ytVideoId}")
                _state.update { it.copy(isResolvingStream = false) }
                showTransientError("No playable stream found for \"${track.title}\".")
                return@launch
            }
            streamCandidates = candidates
            streamAttemptIndex = 0
            startResolvedStream(track, candidates.first())
        }
    }

    private fun startResolvedStream(track: Track, stream: ResolvedStream) {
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
        _state.update {
            it.copy(
                currentTrack = resolved,
                durationMs = resolved.durationMs,
                isResolvingStream = false,
            )
        }
        c.setMediaItem(item)
        c.prepare()
        c.play()
        Log.i(
            TAG,
            "playOnline vid=${resolved.ytVideoId} title=\"${resolved.title}\" mime=${resolved.mimeType} kbps=${resolved.bitrateBps / 1000} durMs=${resolved.durationMs} cand=${streamAttemptIndex + 1}/${streamCandidates.size}",
        )
    }

    fun playPause() {
        val c = controller ?: return
        if (c.playbackState == Player.STATE_ENDED) {
            c.seekTo(0L)
            c.play()
        } else if (c.isPlaying) {
            c.pause()
        } else {
            c.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val c = controller ?: return
        c.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L), isEnded = false) }
    }

    fun next() {
        val cur = _state.value
        val c = controller ?: return
        if (c.hasNextMediaItem()) {
            c.seekToNextMediaItem()
        } else if (cur.queueIndex + 1 in cur.queue.indices) {
            playTracks(cur.queue, cur.queueIndex + 1)
        }
    }

    fun previous() {
        val cur = _state.value
        val c = controller ?: return
        val action = QueueLogic.onPreviousPressed(c.currentPosition, c.hasPreviousMediaItem() || cur.queueIndex > 0)
        if (action == PreviousAction.RESTART_CURRENT) {
            c.seekTo(0L)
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
        val next = (_state.value.lyricOffsetMs + deltaMs).coerceIn(-10_000L, 10_000L)
        viewModelScope.launch(Dispatchers.IO) { LyricsRepository.saveOffset(track, next) }
        _state.update { it.copy(lyricOffsetMs = next) }
    }

    fun resetLyricOffset() {
        val track = _state.value.currentTrack ?: return
        viewModelScope.launch(Dispatchers.IO) { LyricsRepository.saveOffset(track, 0L) }
        _state.update { it.copy(lyricOffsetMs = 0L) }
    }

    fun refetchLyrics() {
        val track = _state.value.currentTrack ?: return
        LyricsRepository.clearCacheFor(track)
        fetchLyricsFor(track, bypassCache = true)
    }

    private fun activateTrackMetadata(track: Track) {
        val prevId = _state.value.currentTrack?.id
        val sameTrack = prevId == track.id
        val savedOffset = LyricsRepository.getSavedOffset(track)
        // Synchronous memory-cached art avoids waiting for IO -> instant palette crossfade from frame 1!
        val instantArt = if (track.isOnline) ArtworkLoader.getMemoryCached(track.artUrl) else null
        val instantPalette = instantArt?.let { ArtworkPaletteExtractor.extract(it) }

        _state.update {
            it.copy(
                currentTrack = track,
                artwork = instantArt ?: if (sameTrack) it.artwork else it.artwork,
                palette = instantPalette ?: it.palette,
                durationMs = if (track.durationMs > 0L) track.durationMs else it.durationMs,
                positionMs = controller?.currentPosition ?: 0L,
                lyrics = if (sameTrack) it.lyrics else null,
                lyricsMessage = if (sameTrack) it.lyricsMessage else "",
                lyricOffsetMs = savedOffset,
            )
        }
        if (!sameTrack) {
            viewModelScope.launch(Dispatchers.IO) {
                db.recordPlay(track)
                _state.update { it.copy(history = db.getHistory(40)) }
            }
        }
        if (sameTrack && (_state.value.lyrics != null || _state.value.lyricsLoading)) {
            return
        }

        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            val enriched = if (track.isOnline) track else MediaScanner.enrichTrackFormat(getApplication(), track)
            trackById[enriched.id.toString()] = enriched
            val art = if (track.isOnline) {
                ArtworkLoader.load(track.artUrl)
            } else {
                MediaScanner.loadArtwork(getApplication(), enriched)
            }
            val palette = withContext(Dispatchers.Default) { ArtworkPaletteExtractor.extract(art) }
            Log.i(TAG, "Palette extracted colors=${palette.meshColors.size} mono=${palette.isMonochrome}")
            _state.update { cur ->
                if (cur.currentTrack?.id == enriched.id) {
                    cur.copy(
                        currentTrack = enriched,
                        artwork = art,
                        palette = palette,
                        onlineCacheBytes = ArtworkLoader.cacheSizeBytes(),
                    )
                } else cur
            }
        }

        fetchLyricsFor(track, bypassCache = false)
    }

    private fun fetchLyricsFor(track: Track, bypassCache: Boolean) {
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _state.update { it.copy(lyricsLoading = true, lyricsMessage = "") }
            val result = LyricsRepository.fetchBestLyrics(
                track,
                bypassCache = bypassCache,
                allowOnline = settingsStore.settings.value.lyricsOnlineEnabled,
            )
            _state.update { cur ->
                if (cur.currentTrack?.id != track.id) return@update cur
                if (result != null) {
                    cur.copy(lyrics = result, lyricsLoading = false, lyricsMessage = "")
                } else {
                    cur.copy(
                        lyrics = null,
                        lyricsLoading = false,
                        lyricsMessage = "No lyrics for this song",
                    )
                }
            }
        }
    }

    override fun onCleared() {
        progressJob?.cancel()
        enrichJob?.cancel()
        lyricsJob?.cancel()
        streamJob?.cancel()
        searchJob?.cancel()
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
