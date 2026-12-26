package com.mochy.android.ui

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.palette.graphics.Palette
import com.google.common.util.concurrent.ListenableFuture
import com.mochy.android.data.MediaScanner
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LrclibClient
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.playback.MochyPlaybackService
import com.mochy.android.playback.PreviousAction
import com.mochy.android.playback.QueueLogic
import com.mochy.android.playback.RepeatModeState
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

data class PaletteStops(
    val top: Color = Color(0xFF1F2233),
    val mid: Color = Color(0xFF141621),
    val bottom: Color = Color(0xFF0A0B10),
    val accent: Color = Color(0xFFFA2D48),
)

data class MochyUiState(
    val tracks: List<Track> = emptyList(),
    val queue: List<Track> = emptyList(),
    val currentTrack: Track? = null,
    val artwork: Bitmap? = null,
    val palette: PaletteStops = PaletteStops(),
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
    val searchQuery: String = "",
    val statusError: String = "",
)

class MochyViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(MochyUiState())
    val state: StateFlow<MochyUiState> = _state.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var enrichJob: Job? = null
    private var lyricsJob: Job? = null
    private var pendingAutoPlayTrack: Track? = null
    private val trackById = mutableMapOf<String, Track>()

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

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            val track = trackById[id] ?: return
            activateTrackMetadata(track)
        }
    }

    init {
        connectController()
        startProgressTicker()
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
                delay(200L)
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

    fun playTracks(tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        tracks.forEach { trackById[it.id.toString()] = it }
        val target = tracks[safeIndex]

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

        _state.update { it.copy(queue = tracks, isEnded = false, statusError = "") }
        c.setMediaItems(items, safeIndex, 0L)
        c.prepare()
        c.play()
        activateTrackMetadata(target)
        Log.i(TAG, "playTracks title=\"${target.title}\" durMs=${target.durationMs} count=${tracks.size}")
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
        if (action == PreviousAction.RESTART_CURRENT) {
            c.seekTo(0L)
        } else {
            c.seekToPreviousMediaItem()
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

    fun refetchLyrics() {
        val track = _state.value.currentTrack ?: return
        fetchLyricsFor(track)
    }

    private fun activateTrackMetadata(track: Track) {
        _state.update {
            it.copy(
                currentTrack = track,
                durationMs = track.durationMs,
                positionMs = controller?.currentPosition ?: 0L,
                lyrics = null,
                lyricsMessage = "",
            )
        }

        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            val enriched = MediaScanner.enrichTrackFormat(getApplication(), track)
            trackById[enriched.id.toString()] = enriched
            val art = MediaScanner.loadArtwork(getApplication(), enriched)
            val stops = extractPalette(art)
            _state.update { cur ->
                if (cur.currentTrack?.id == enriched.id) {
                    cur.copy(currentTrack = enriched, artwork = art, palette = stops)
                } else {
                    cur
                }
            }
        }

        fetchLyricsFor(track)
    }

    private fun fetchLyricsFor(track: Track) {
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _state.update { it.copy(lyricsLoading = true, lyricsMessage = "") }
            val result = LrclibClient.fetchLyrics(track)
            _state.update { cur ->
                if (cur.currentTrack?.id != track.id) return@update cur
                if (result != null) {
                    cur.copy(lyrics = result, lyricsLoading = false, lyricsMessage = "")
                } else {
                    cur.copy(
                        lyrics = null,
                        lyricsLoading = false,
                        lyricsMessage = "No synced lyrics found on LRCLIB.",
                    )
                }
            }
        }
    }

    private suspend fun extractPalette(bitmap: Bitmap?): PaletteStops = withContext(Dispatchers.Default) {
        if (bitmap == null) return@withContext PaletteStops()
        val palette = Palette.from(bitmap).maximumColorCount(12).generate()
        val vibrant = palette.vibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb ?: 0xFF282D45.toInt()
        val muted = palette.darkMutedSwatch?.rgb ?: palette.mutedSwatch?.rgb ?: 0xFF141621.toInt()
        PaletteStops(
            top = darken(Color(vibrant), 0.56f),
            mid = darken(Color(muted), 0.42f),
            bottom = Color(0xFF0A0B10),
            accent = Color(vibrant),
        )
    }

    private fun darken(color: Color, factor: Float): Color {
        return Color(
            red = (color.red * factor).coerceIn(0f, 1f),
            green = (color.green * factor).coerceIn(0f, 1f),
            blue = (color.blue * factor).coerceIn(0f, 1f),
            alpha = 1f,
        )
    }

    override fun onCleared() {
        progressJob?.cancel()
        enrichJob?.cancel()
        lyricsJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onCleared()
    }

    companion object {
        private const val TAG = "Mochy"
    }
}
