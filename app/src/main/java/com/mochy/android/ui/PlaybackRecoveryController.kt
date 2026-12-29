package com.mochy.android.ui

import android.util.Log
import com.mochy.android.data.Track
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.ResolvedStream
import com.mochy.android.online.StreamRecovery
import com.mochy.android.online.YouTubeMusicClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coordinates online stream resolution, candidate tracking, and mid-stream error recovery
 * without downgrading quality to sub-80 kbps backups unless explicitly enabled.
 */
internal class PlaybackRecoveryController(
    private val scope: CoroutineScope,
    private val trackKeyOf: (Track?) -> String,
    private val currentTrackKey: () -> String,
    private val allowLowBandwidthFallback: () -> Boolean,
    private val onResolvingChanged: (Boolean) -> Unit,
    private val onStartResolvedStream: (Track, ResolvedStream, Long) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var streamJob: Job? = null
    private var streamCandidates: List<ResolvedStream> = emptyList()
    private var streamAttemptIndex: Int = 0
    private var streamRetryCount: Int = 0
    private var recoveredAtPosMs: Long = -1L
    var lastValidPositionMs: Long = 0L

    fun resetForNewTrack() {
        streamJob?.cancel()
        streamCandidates = emptyList()
        streamAttemptIndex = 0
        streamRetryCount = 0
        recoveredAtPosMs = -1L
        lastValidPositionMs = 0L
    }

    fun noteValidPosition(positionMs: Long) {
        if (positionMs > 0L) {
            lastValidPositionMs = positionMs
            if (streamRetryCount > 0 && recoveredAtPosMs >= 0L && positionMs - recoveredAtPosMs >= 15_000L) {
                Log.i(TAG, "[stream-guard] healthy playback +15s; reset retryCount=$streamRetryCount -> 0")
                streamRetryCount = 0
                recoveredAtPosMs = -1L
            }
        }
    }

    fun shouldRecoverPrematureEnd(reportedPosMs: Long, track: Track?): Boolean {
        if (track == null) return false
        val savedPos = StreamRecovery.computeRecoveryPositionMs(
            reportedPosMs = reportedPosMs,
            lastValidPosMs = lastValidPositionMs,
            durationMs = track.durationMs,
        )
        return StreamRecovery.shouldRecoverPrematureEnd(
            positionMs = savedPos,
            durationMs = track.durationMs,
            isOnline = track.isOnline,
            retryCount = streamRetryCount,
        )
    }

    fun resolveAndPlay(track: Track, startPositionMs: Long = 0L) {
        resetForNewTrack()
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        if (safeStartPos > 0L) {
            lastValidPositionMs = safeStartPos
        }
        val allowLowBw = allowLowBandwidthFallback()
        val expectedKey = trackKeyOf(track)
        val t0 = android.os.SystemClock.elapsedRealtime()
        streamJob = scope.launch {
            val primaryRaw = NewPipeStreamResolver.resolveAudioStreams(track.ytVideoId)
            val primary = StreamRecovery.selectUsableStreams(primaryRaw, allowLowBw)
            val candidates = if (primary.isNotEmpty()) {
                primary
            } else {
                StreamRecovery.selectUsableStreams(
                    YouTubeMusicClient.resolveVerifiedAudioStreams(track.ytVideoId),
                    allowLowBw,
                )
            }
            if (currentTrackKey() != expectedKey) return@launch
            if (candidates.isEmpty()) {
                Log.w("MochyStream", "resolve reason=initial vid=${track.ytVideoId} result=empty elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}")
                onResolvingChanged(false)
                onError("No high-quality stream found for \"${track.title}\".")
                return@launch
            }
            streamCandidates = candidates
            streamAttemptIndex = 0
            val chosen = candidates.first()
            Log.i(
                "MochyStream",
                "resolve reason=initial vid=${track.ytVideoId} client=${chosen.client} itag=${chosen.itag} kbps=${chosen.bitrateBps / 1000} elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}",
            )
            onStartResolvedStream(track, chosen, safeStartPos)
        }
    }

    fun recoverOnlineStreamAtPosition(
        curTrack: Track,
        reason: String,
        reportedPosMs: Long,
    ): Boolean {
        val savedPos = StreamRecovery.computeRecoveryPositionMs(
            reportedPosMs = reportedPosMs,
            lastValidPosMs = lastValidPositionMs,
            durationMs = curTrack.durationMs,
        )
        if (streamRetryCount >= StreamRecovery.MAX_STREAM_RETRIES) {
            Log.w(TAG, "[stream-guard] exhausted vid=${curTrack.ytVideoId} savedPosMs=$savedPos reason=$reason")
            return false
        }
        streamRetryCount++
        val attempt = streamRetryCount
        val allowLowBw = allowLowBandwidthFallback()
        val expectedKey = trackKeyOf(curTrack)
        Log.w("MochyStream", "resolve reason=error-recovery trigger=$reason vid=${curTrack.ytVideoId} savedPosMs=$savedPos attempt=$attempt/${StreamRecovery.MAX_STREAM_RETRIES}")

        streamJob?.cancel()
        val t0 = android.os.SystemClock.elapsedRealtime()
        streamJob = scope.launch {
            onResolvingChanged(true)
            // Always re-resolve fresh peak-quality URLs first instead of stepping down to low-bitrate backups.
            val freshPrimary = NewPipeStreamResolver.resolveAudioStreams(curTrack.ytVideoId)
            val freshList = if (StreamRecovery.selectUsableStreams(freshPrimary, allowLowBw).isNotEmpty()) {
                freshPrimary
            } else {
                YouTubeMusicClient.resolveVerifiedAudioStreams(curTrack.ytVideoId)
            }
            if (currentTrackKey() != expectedKey) return@launch

            val freshChosen = StreamRecovery.pickRecoveryStream(freshList, curTrack.mimeType, allowLowBw)
            if (freshChosen != null) {
                streamCandidates = StreamRecovery.selectUsableStreams(freshList, allowLowBw)
                streamAttemptIndex = streamCandidates.indexOf(freshChosen).coerceAtLeast(0)
                recoveredAtPosMs = savedPos
                Log.i(
                    "MochyStream",
                    "recovered source=fresh vid=${curTrack.ytVideoId} client=${freshChosen.client} itag=${freshChosen.itag} prevKbps=${curTrack.bitrateBps / 1000} newKbps=${freshChosen.bitrateBps / 1000} savedPosMs=$savedPos elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}",
                )
                onStartResolvedStream(curTrack, freshChosen, savedPos)
                return@launch
            }

            // Otherwise step only to another verified >= 80 kbps candidate — never collapse to 30-52 kbps.
            val usableRemaining = StreamRecovery.selectUsableStreams(
                streamCandidates.drop(streamAttemptIndex + 1),
                allowLowBw,
            )
            val backup = usableRemaining.firstOrNull()
            if (backup != null) {
                streamAttemptIndex = streamCandidates.indexOf(backup).coerceAtLeast(streamAttemptIndex + 1)
                recoveredAtPosMs = savedPos
                Log.i(
                    "MochyStream",
                    "recovered source=backup vid=${curTrack.ytVideoId} client=${backup.client} itag=${backup.itag} prevKbps=${curTrack.bitrateBps / 1000} newKbps=${backup.bitrateBps / 1000} savedPosMs=$savedPos elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}",
                )
                onStartResolvedStream(curTrack, backup, savedPos)
                return@launch
            }

            onResolvingChanged(false)
            onError("Stream interrupted at ${savedPos / 1000}s ($reason) without downgrading quality.")
        }
        return true
    }

    fun cancel() {
        streamJob?.cancel()
    }

    companion object {
        private const val TAG = "Mochy"
    }
}
