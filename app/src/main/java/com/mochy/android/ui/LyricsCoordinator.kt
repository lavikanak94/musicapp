package com.mochy.android.ui

import android.util.Log
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LyricsRepository
import com.mochy.android.lyrics.ParsedLyrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coordinates lyrics fetching, cache clearing, and per-track timing offset persistence
 * with automatic cancellation and generationId staleness guards across track switches.
 */
internal class LyricsCoordinator(
    private val scope: CoroutineScope,
    private val trackKeyOf: (Track?) -> String,
    private val currentTrackKey: () -> String,
    private val allowOnline: () -> Boolean,
    private val onLoading: () -> Unit,
    private val onLoaded: (expectedKey: String, result: ParsedLyrics?) -> Unit,
    private val onOffsetUpdated: (expectedKey: String, offsetMs: Long) -> Unit,
) {
    private var lyricsJob: Job? = null
    private var generationId: Long = 0L

    fun fetchFor(track: Track, bypassCache: Boolean = false) {
        val key = trackKeyOf(track)
        val gen = ++generationId
        lyricsJob?.cancel()
        lyricsJob = scope.launch {
            onLoading()
            val result = LyricsRepository.fetchBestLyrics(
                track = track,
                bypassCache = bypassCache,
                allowOnline = allowOnline(),
                logSource = "active",
            )
            if (LyricsRepository.shouldPublishLyricsResult(key, currentTrackKey(), gen, generationId)) {
                onLoaded(key, result)
            } else {
                Log.i("MochyLyrics", "source=active vid=${track.ytVideoId} droppedStale=true")
            }
        }
    }

    fun adjustOffset(track: Track, currentOffsetMs: Long, deltaMs: Long): Long {
        val next = (currentOffsetMs + deltaMs).coerceIn(-10_000L, 10_000L)
        scope.launch(Dispatchers.IO) { LyricsRepository.saveOffset(track, next) }
        onOffsetUpdated(trackKeyOf(track), next)
        return next
    }

    fun resetOffset(track: Track) {
        scope.launch(Dispatchers.IO) { LyricsRepository.saveOffset(track, 0L) }
        onOffsetUpdated(trackKeyOf(track), 0L)
    }

    fun refetch(track: Track) {
        LyricsRepository.clearCacheFor(track)
        fetchFor(track, bypassCache = true)
    }

    fun clearAllCache(currentTrack: Track?) {
        LyricsRepository.clearAllCache()
        currentTrack?.let { fetchFor(it, bypassCache = true) }
    }

    fun loadSavedOffset(track: Track): Long = LyricsRepository.getSavedOffset(track)

    fun cancel() {
        generationId++
        lyricsJob?.cancel()
    }
}
