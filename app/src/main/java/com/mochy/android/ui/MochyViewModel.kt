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
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LyricsRepository
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.OnlinePlaylist
import com.mochy.android.online.OnlineShelf
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.online.YouTubeMusicClient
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
    // Signed-in YouTube Music state
    val ytSignedIn: Boolean = false,
    val ytAccountName: String = "",
    val ytAuthBusy: Boolean = false,
    val ytPlaylists: List<OnlinePlaylist> = emptyList(),
    val ytHomeShelves: List<OnlineShelf> = emptyList(),
    val ytHomeLoading: Boolean = false,
    val ytSearchResults: List<Track> = emptyList(),
    val ytSearchLoading: Boolean = false,
    val openPlaylist: OnlinePlaylist? = null,
    val openPlaylistTracks: List<Track> = emptyList(),
    val openPlaylistLoading: Boolean = false,
    val isResolvingStream: Boolean = false,
)

class MochyViewModel(application: Application) : AndroidViewModel(application) {
    private val auth = YouTubeAuthManager(application)

    private val _state = MutableStateFlow(MochyUiState(ytSignedIn = auth.isSignedIn()))
    val state: StateFlow<MochyUiState> = _state.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var enrichJob: Job? = null
    private var lyricsJob: Job? = null
    private var streamJob: Job? = null
    private var pendingAutoPlayTrack: Track? = null
    private val trackById = mutableMapOf<String, Track>()
    private val lyricOffsets = mutableMapOf<String, Long>()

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
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error: ${error.errorCodeName} ${error.message}")
            _state.update { it.copy(statusError = "Playback error: ${error.errorCodeName}") }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            val track = trackById[id] ?: return
            activateTrackMetadata(track)
        }
    }

    init {
        connectController()
        startProgressTicker()
        refreshYouTube(verifyAccount = auth.isSignedIn())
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
                        _state.update { it.copy(statusError = "Playback service unavailable: ${e.message}") }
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
                    val dur = c.duration.takeIf { it > 0L } ?: _state.value.currentTrack?.durationMs ?: 0L
                    _state.update {
                        it.copy(
                            positionMs = c.currentPosition.coerceAtLeast(0L),
                            durationMs = dur,
                            isPlaying = c.isPlaying,
                        )
                    }
                }
                delay(if (_state.value.isPlaying) 48L else 250L)
            }
        }
    }

    fun scanLibrary() {
        if (_state.value.isScanning) return
        _state.update { it.copy(isScanning = true, statusError = "") }
        viewModelScope.launch {
            val found = runCatching { MediaScanner.scanDeviceAudio(getApplication()) }
                .getOrElse { e ->
                    Log.e(TAG, "MediaStore scan failed", e)
                    _state.update { it.copy(statusError = "Couldn't scan audio: ${e.message}") }
                    emptyList()
                }
            found.forEach { trackById[it.id.toString()] = it }
            _state.update { it.copy(tracks = found, isScanning = false) }
            Log.i(TAG, "Scanned ${found.size} local audio tracks")
        }
    }

    fun openAndPlayUri(uri: Uri) {
        viewModelScope.launch {
            val track = MediaScanner.loadTrackFromUri(getApplication(), uri)
            if (track == null) {
                _state.update { it.copy(statusError = "Could not open selected audio file.") }
                return@launch
            }
            trackById[track.id.toString()] = track
            val existing = _state.value.tracks
            val updated = if (existing.any { it.uriString == track.uriString }) existing else listOf(track) + existing
            _state.update { it.copy(tracks = updated, statusError = "") }
            playTracks(listOf(track), 0)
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
                ytPlaylists = emptyList(),
                openPlaylist = null,
                openPlaylistTracks = emptyList(),
            )
        }
        Log.i(TAG, "Signed out of YouTube Music")
        refreshYouTube(verifyAccount = false)
    }

    fun refreshYouTube(verifyAccount: Boolean = auth.isSignedIn()) {
        viewModelScope.launch {
            _state.update { it.copy(ytHomeLoading = true, ytAuthBusy = verifyAccount) }
            val headers = auth.authHeaders()
            if (verifyAccount && headers.isNotEmpty()) {
                val info = YouTubeMusicClient.fetchAccountMenu(headers)
                _state.update {
                    it.copy(ytSignedIn = info.signedIn, ytAccountName = info.name, ytAuthBusy = false)
                }
                Log.i(TAG, "YT account menu signedIn=${info.signedIn} hasName=${info.name.isNotEmpty()}")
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
        if (q.length < 2) {
            _state.update { it.copy(ytSearchResults = emptyList(), ytSearchLoading = false) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(ytSearchLoading = true) }
            val results = YouTubeMusicClient.searchSongs(q, auth.authHeaders())
            Log.i(TAG, "YT search len=${q.length} results=${results.size}")
            if (_state.value.searchQuery.trim() == q) {
                _state.update { it.copy(ytSearchResults = results, ytSearchLoading = false) }
            }
        }
    }

    fun openOnlinePlaylist(playlist: OnlinePlaylist) {
        _state.update { it.copy(openPlaylist = playlist, openPlaylistTracks = emptyList(), openPlaylistLoading = true) }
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
            playOnlineTrack(target, tracks)
            return
        }
        tracks.forEach { trackById[it.id.toString()] = it }

        val c = controller
        if (c == null) {
            pendingAutoPlayTrack = target
            _state.update { it.copy(queue = tracks, currentTrack = target) }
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

        _state.update { it.copy(queue = tracks, isEnded = false, isResolvingStream = false, statusError = "") }
        c.setMediaItems(items, safeIndex, 0L)
        c.prepare()
        c.play()
        activateTrackMetadata(target)
        Log.i(TAG, "playLocal title=\"${target.title}\" durMs=${target.durationMs}")
    }

    fun playOnlineTrack(track: Track, contextList: List<Track> = listOf(track)) {
        streamJob?.cancel()
        _state.update {
            it.copy(
                currentTrack = track,
                queue = contextList,
                isResolvingStream = true,
                isEnded = false,
                statusError = "",
            )
        }
        activateTrackMetadata(track)
        streamJob = viewModelScope.launch {
            val stream = NewPipeStreamResolver.resolveAudioStream(track.ytVideoId)
                ?: YouTubeMusicClient.resolveAudioStream(track.ytVideoId)
            if (stream == null) {
                Log.w(TAG, "Failed to resolve audio stream vid=${track.ytVideoId}")
                _state.update {
                    it.copy(
                        isResolvingStream = false,
                        statusError = "Couldn't resolve audio stream for \"${track.title}\".",
                    )
                }
                return@launch
            }
            val resolved = track.copy(
                uriString = stream.url,
                mimeType = stream.mimeType,
                bitrateBps = stream.bitrateBps,
                durationMs = if (track.durationMs > 0L) track.durationMs else stream.durationMs,
                isOnline = true,
            )
            trackById[resolved.id.toString()] = resolved
            val c = controller ?: run {
                _state.update { it.copy(isResolvingStream = false, statusError = "Playback service unavailable.") }
                return@launch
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
                    statusError = "",
                )
            }
            c.setMediaItem(item)
            c.prepare()
            c.play()
            Log.i(TAG, "playOnline vid=${resolved.ytVideoId} title=\"${resolved.title}\" mime=${resolved.mimeType} kbps=${resolved.bitrateBps / 1000} durMs=${resolved.durationMs}")
        }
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
        val c = controller ?: return
        if (c.hasNextMediaItem()) c.seekToNextMediaItem()
    }

    fun previous() {
        val c = controller ?: return
        val action = QueueLogic.onPreviousPressed(c.currentPosition, c.hasPreviousMediaItem())
        if (action == PreviousAction.RESTART_CURRENT) c.seekTo(0L) else c.seekToPreviousMediaItem()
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
        lyricOffsets[track.id.toString()] = next
        _state.update { it.copy(lyricOffsetMs = next) }
    }

    fun resetLyricOffset() {
        val track = _state.value.currentTrack ?: return
        lyricOffsets[track.id.toString()] = 0L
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
        val savedOffset = lyricOffsets[track.id.toString()] ?: 0L
        _state.update {
            it.copy(
                currentTrack = track,
                durationMs = if (track.durationMs > 0L) track.durationMs else it.durationMs,
                positionMs = controller?.currentPosition ?: 0L,
                lyrics = if (sameTrack) it.lyrics else null,
                lyricsMessage = if (sameTrack) it.lyricsMessage else "",
                lyricOffsetMs = savedOffset,
            )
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
                    cur.copy(currentTrack = enriched, artwork = art, palette = palette)
                } else cur
            }
        }

        fetchLyricsFor(track, bypassCache = false)
    }

    private fun fetchLyricsFor(track: Track, bypassCache: Boolean) {
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _state.update { it.copy(lyricsLoading = true, lyricsMessage = "") }
            val result = LyricsRepository.fetchBestLyrics(track, bypassCache = bypassCache)
            _state.update { cur ->
                if (cur.currentTrack?.id != track.id) return@update cur
                if (result != null) {
                    cur.copy(lyrics = result, lyricsLoading = false, lyricsMessage = "")
                } else {
                    cur.copy(
                        lyrics = null,
                        lyricsLoading = false,
                        lyricsMessage = "No synced lyrics found across providers.",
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
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onCleared()
    }

    companion object {
        private const val TAG = "Mochy"
    }
}
