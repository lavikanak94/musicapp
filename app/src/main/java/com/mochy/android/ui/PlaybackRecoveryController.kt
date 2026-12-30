package com.mochy.android.ui

import android.util.Log
import com.mochy.android.data.Track
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.RecentResolvedUrlCache
import com.mochy.android.online.ResolvedStream
import com.mochy.android.online.StreamHeadersRegistry
import com.mochy.android.online.StreamRecovery
import com.mochy.android.online.YouTubeMusicClient
import com.mochy.android.playback.PreloadedHeadCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates online stream resolution, candidate tracking, concurrent past-1-MiB verification,
 * and mid-stream error recovery. Every candidate accepted during recovery/fallback MUST pass
 * the past-1-MiB HTTP 206 check (when clen > 1 MiB) before `prepare()`.
 */
internal class PlaybackRecoveryController(
    private val scope: CoroutineScope,
    private val trackKeyOf: (Track?) -> String,
    private val currentTrackKey: () -> String,
    private val allowLowBandwidthFallback: () -> Boolean,
    private val currentPositionMs: () -> Long = { 0L },
    private val onResolvingChanged: (Boolean) -> Unit,
    private val onStartResolvedStream: (Track, ResolvedStream, Long) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var streamJob: Job? = null
    private var asyncProbeJob: Job? = null
    private var generationId: Long = 0L
    private var activeStreamUrl: String = ""
    private var activeVideoId: String = ""
    private val recentUrlCache = RecentResolvedUrlCache()
    private val proactivelySwappedClientsByVid = mutableMapOf<String, MutableSet<String>>()
    private val failedUrlsByVid = mutableMapOf<String, MutableSet<String>>()
    private val failedClientItagsByVid = mutableMapOf<String, MutableSet<String>>()
    private var streamCandidates: List<ResolvedStream> = emptyList()
    private var streamAttemptIndex: Int = 0
    private var streamRetryCount: Int = 0
    private var recoveredAtPosMs: Long = -1L
    var lastValidPositionMs: Long = 0L

    fun currentGenerationId(): Long = generationId

    fun clearUrlCache() {
        recentUrlCache.clear()
    }

    fun resetForNewTrack() {
        generationId++
        streamJob?.cancel()
        asyncProbeJob?.cancel()
        streamJob = null
        asyncProbeJob = null
        activeStreamUrl = ""
        activeVideoId = ""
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
                failedUrlsByVid.remove(activeVideoId)
                failedClientItagsByVid.remove(activeVideoId)
                proactivelySwappedClientsByVid.remove(activeVideoId)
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

    internal fun clearFailedTrackingFor(videoId: String) {
        if (videoId.isBlank()) return
        failedUrlsByVid.remove(videoId)
        failedClientItagsByVid.remove(videoId)
        proactivelySwappedClientsByVid.remove(videoId)
    }

    internal fun evictRejectedStreamUrl(url: String) {
        if (url.isBlank()) return
        recentUrlCache.evictUrl(url)
        PreloadedHeadCache.evict(url)
    }

    /**
     * Starts an already past-1-MiB-verified preloaded stream immediately (zero resolve / probe wait).
     * Also records it in [recentUrlCache] so stepping back via `Previous` hits `url-cache-hit`.
     */
    fun startPreloadedStream(track: Track, stream: ResolvedStream, startPositionMs: Long = 0L) {
        resetForNewTrack()
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        if (safeStartPos > 0L) lastValidPositionMs = safeStartPos
        activeStreamUrl = stream.url
        activeVideoId = track.ytVideoId
        clearFailedTrackingFor(track.ytVideoId)
        streamCandidates = listOf(stream)
        streamAttemptIndex = 0
        recentUrlCache.put(track.ytVideoId, stream)
        onStartResolvedStream(track, stream, safeStartPos)
    }

    fun resolveAndPlay(track: Track, startPositionMs: Long = 0L) {
        resetForNewTrack()
        val gen = generationId
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        if (safeStartPos > 0L) {
            lastValidPositionMs = safeStartPos
        }
        val allowLowBw = allowLowBandwidthFallback()
        val expectedKey = trackKeyOf(track)
        val t0 = android.os.SystemClock.elapsedRealtime()
        activeVideoId = track.ytVideoId
        clearFailedTrackingFor(track.ytVideoId)

        // Lookup order: preload-hit (handled by caller) -> url-cache-hit -> direct-VISIONOS -> NewPipe fallback.
        val cached = recentUrlCache.get(track.ytVideoId)
        if (cached != null) {
            val stream = cached.stream
            val reg = NewPipeStreamResolver.resolveHeaders(stream.url)
            StreamHeadersRegistry.register(stream.url, reg)
            val cacheAgeMs = (System.currentTimeMillis() - cached.cachedAtMs).coerceAtLeast(0L)
            activeStreamUrl = stream.url
            streamCandidates = listOf(stream)
            streamAttemptIndex = 0
            Log.i(
                "MochyStream",
                "resolveSource=url-cache-hit vid=${track.ytVideoId} client=${stream.client} itag=${stream.itag} kbps=${stream.bitrateBps / 1000} cacheAgeMs=$cacheAgeMs clen=${cached.contentLength}",
            )
            onStartResolvedStream(track, stream, safeStartPos)
            launchConcurrentPast1MiBProbe(track, stream, gen, expectedKey, allowLowBw)
            return
        }

        streamJob = scope.launch {
            val meta = NewPipeStreamResolver.resolveAudioStreamsWithMeta(
                videoId = track.ytVideoId,
                excludedClients = emptySet(),
                verifyPast1MiB = false,
            )
            val candidates = StreamRecovery.selectUsableStreams(meta.streams, allowLowBw)
            if (gen != generationId || currentTrackKey() != expectedKey) return@launch
            if (candidates.isEmpty()) {
                Log.w("MochyStream", "resolve reason=initial vid=${track.ytVideoId} result=empty elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}")
                onResolvingChanged(false)
                onError("No high-quality stream found for \"${track.title}\".")
                return@launch
            }
            streamCandidates = candidates
            streamAttemptIndex = 0
            val chosen = candidates.first()
            activeStreamUrl = chosen.url
            recentUrlCache.put(track.ytVideoId, chosen)
            Log.i(
                "MochyStream",
                "resolve reason=initial vid=${track.ytVideoId} resolveSource=${meta.resolveSource} client=${chosen.client} itag=${chosen.itag} kbps=${chosen.bitrateBps / 1000} directMs=${meta.directMs} newPipeMs=${meta.newPipeMs} resolveTotalMs=${android.os.SystemClock.elapsedRealtime() - t0}",
            )
            onStartResolvedStream(track, chosen, safeStartPos)
            if (meta.resolveSource.startsWith("direct-")) {
                launchConcurrentPast1MiBProbe(track, chosen, gen, expectedKey, allowLowBw)
            }
        }
    }

    private suspend fun verifyCandidatePast1MiB(candidate: ResolvedStream, vid: String): Boolean {
        val clen = StreamRecovery.extractContentLengthFromUrl(candidate.url)
        if (StreamRecovery.buildPastThresholdProbeRange(clen) == null) return true
        val hdrs = NewPipeStreamResolver.resolveHeaders(candidate.url)
        val pastCode = withContext(Dispatchers.IO) {
            NewPipeStreamResolver.probePastThresholdOnly(candidate.url, hdrs)
        }
        val ok = StreamRecovery.isRecoveryCandidateVerified(clen, pastCode)
        Log.i(
            "MochyStream",
            "probe-verify vid=$vid client=${candidate.client} itag=${candidate.itag} probeOffset=${StreamRecovery.ONE_MIB_BYTES} probeCode=$pastCode ok=$ok clen=$clen",
        )
        if (!ok) {
            recentUrlCache.evictUrl(candidate.url)
            failedUrlsByVid.getOrPut(vid) { mutableSetOf() } += candidate.url
            failedClientItagsByVid.getOrPut(vid) { mutableSetOf() } += StreamRecovery.clientItagKey(candidate.client, candidate.itag)
        }
        return ok
    }

    private fun launchConcurrentPast1MiBProbe(
        track: Track,
        chosen: ResolvedStream,
        probeGen: Long,
        expectedKey: String,
        allowLowBw: Boolean,
    ) {
        val clen = StreamRecovery.extractContentLengthFromUrl(chosen.url)
        if (StreamRecovery.buildPastThresholdProbeRange(clen) == null) return
        val hdrs = NewPipeStreamResolver.resolveHeaders(chosen.url)
        val clientKey = chosen.client.ifEmpty { NewPipeStreamResolver.extractUrlClient(chosen.url) }.uppercase()
        asyncProbeJob?.cancel()
        asyncProbeJob = scope.launch {
            val tProbe = android.os.SystemClock.elapsedRealtime()
            val pastCode = withContext(Dispatchers.IO) {
                NewPipeStreamResolver.probePastThresholdOnly(chosen.url, hdrs)
            }
            val probeMs = android.os.SystemClock.elapsedRealtime() - tProbe
            if (probeGen != generationId || currentTrackKey() != expectedKey) return@launch
            Log.i(
                "MochyStream",
                "probe client=$clientKey vid=${track.ytVideoId} itag=${chosen.itag} probeOffset=${StreamRecovery.ONE_MIB_BYTES} probeCode=$pastCode concurrentProbeMs=$probeMs mode=async clen=$clen",
            )
            if (StreamRecovery.shouldFailFastOnHttpStatus(pastCode)) {
                evictRejectedStreamUrl(chosen.url)
            }
            val swappedSet = proactivelySwappedClientsByVid.getOrPut(track.ytVideoId) { mutableSetOf() }
            if (!StreamRecovery.shouldTriggerProactive403Recovery(
                    activeGeneration = generationId,
                    probeGeneration = probeGen,
                    activeUrl = activeStreamUrl,
                    probeUrl = chosen.url,
                    httpCode = pastCode,
                    clientKey = clientKey,
                    alreadySwappedClients = swappedSet,
                )
            ) {
                return@launch
            }
            if (clientKey.isNotEmpty()) swappedSet += clientKey
            failedUrlsByVid.getOrPut(track.ytVideoId) { mutableSetOf() } += chosen.url
            failedClientItagsByVid.getOrPut(track.ytVideoId) { mutableSetOf() } += StreamRecovery.clientItagKey(chosen.client, chosen.itag)
            val swapPos = StreamRecovery.computeRecoveryPositionMs(
                reportedPosMs = currentPositionMs(),
                lastValidPosMs = lastValidPositionMs,
                durationMs = track.durationMs,
            )
            Log.w(
                "MochyStream",
                "proactive-403-swap vid=${track.ytVideoId} client=$clientKey http=$pastCode posMs=$swapPos excluded=${swappedSet.joinToString(",")}",
            )
            val tSwap = android.os.SystemClock.elapsedRealtime()
            var replacementMeta = withContext(Dispatchers.IO) {
                NewPipeStreamResolver.resolveAudioStreamsWithMeta(
                    videoId = track.ytVideoId,
                    excludedClients = swappedSet.toSet(),
                    verifyPast1MiB = true,
                )
            }
            if (probeGen != generationId || currentTrackKey() != expectedKey) return@launch
            var replacement = StreamRecovery.pickRecoveryStream(replacementMeta.streams, chosen.mimeType, allowLowBw)
            // Per-URL 403 on VISIONOS can succeed on a fresh cpn + visitorData refresh — never permanently blacklist it.
            if (replacement == null) {
                YouTubeMusicClient.invalidateCachedVisitorData()
                delay(250L)
                if (probeGen != generationId || currentTrackKey() != expectedKey) return@launch
                Log.w("MochyStream", "proactive-403-swap retry-fresh vid=${track.ytVideoId} visitorDataInvalidated=true")
                replacementMeta = withContext(Dispatchers.IO) {
                    NewPipeStreamResolver.resolveAudioStreamsWithMeta(
                        videoId = track.ytVideoId,
                        excludedClients = emptySet(),
                        verifyPast1MiB = true,
                    )
                }
                if (probeGen != generationId || currentTrackKey() != expectedKey) return@launch
                val nonFailed = StreamRecovery.filterNonFailedCandidates(
                    replacementMeta.streams,
                    failedUrlsByVid[track.ytVideoId].orEmpty(),
                    emptySet(),
                )
                replacement = StreamRecovery.pickRecoveryStream(nonFailed, chosen.mimeType, allowLowBw)
            }
            if (replacement == null) {
                Log.w("MochyStream", "proactive-403-swap exhausted vid=${track.ytVideoId}")
                return@launch
            }
            val liveSwapPos = StreamRecovery.computeRecoveryPositionMs(
                reportedPosMs = currentPositionMs(),
                lastValidPosMs = lastValidPositionMs,
                durationMs = track.durationMs,
            )
            activeStreamUrl = replacement.url
            recentUrlCache.put(track.ytVideoId, replacement)
            streamCandidates = StreamRecovery.selectUsableStreams(replacementMeta.streams, allowLowBw)
            streamAttemptIndex = streamCandidates.indexOf(replacement).coerceAtLeast(0)
            recoveredAtPosMs = liveSwapPos
            Log.i(
                "MochyStream",
                "proactive-403-swapped vid=${track.ytVideoId} resolveSource=${replacementMeta.resolveSource} from=$clientKey to=${replacement.client} itag=${replacement.itag} prevKbps=${chosen.bitrateBps / 1000} newKbps=${replacement.bitrateBps / 1000} posMs=$liveSwapPos swapMs=${android.os.SystemClock.elapsedRealtime() - tSwap}",
            )
            onStartResolvedStream(track, replacement, liveSwapPos)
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
        val vid = curTrack.ytVideoId
        val gen = ++generationId
        asyncProbeJob?.cancel()
        asyncProbeJob = null

        val failedUrls = failedUrlsByVid.getOrPut(vid) { mutableSetOf() }
        val failedClientItags = failedClientItagsByVid.getOrPut(vid) { mutableSetOf() }
        if (activeStreamUrl.isNotBlank()) {
            failedUrls += activeStreamUrl
            recentUrlCache.evictUrl(activeStreamUrl)
        }
        if (curTrack.uriString.isNotBlank()) {
            failedUrls += curTrack.uriString
            recentUrlCache.evictUrl(curTrack.uriString)
        }
        recentUrlCache.evict(vid)
        streamCandidates.getOrNull(streamAttemptIndex)?.let {
            failedUrls += it.url
            failedClientItags += StreamRecovery.clientItagKey(it.client, it.itag)
        }
        Log.w(
            "MochyStream",
            "resolve reason=error-recovery trigger=$reason vid=$vid savedPosMs=$savedPos attempt=$attempt/${StreamRecovery.MAX_STREAM_RETRIES} failedUrls=${failedUrls.size}",
        )

        streamJob?.cancel()
        val t0 = android.os.SystemClock.elapsedRealtime()
        streamJob = scope.launch {
            onResolvingChanged(true)
            // Pass 1: fresh resolve across ALL direct clients (fresh cpn, never blacklisting VISIONOS) + NewPipe fallback.
            // Every accepted stream is verified past 1 MiB (HTTP 206) inside resolveAudioStreamsWithMeta.
            var freshMeta = NewPipeStreamResolver.resolveAudioStreamsWithMeta(
                videoId = vid,
                excludedClients = emptySet(),
                verifyPast1MiB = true,
            )
            if (gen != generationId || currentTrackKey() != expectedKey) return@launch
            var freshUsable = StreamRecovery.filterNonFailedCandidates(
                StreamRecovery.selectUsableStreams(freshMeta.streams, allowLowBw),
                failedUrls,
                emptySet(),
            )

            // Pass 2 (bounded once per recovery pass): invalidate visitorData on repeated 403 and retry fresh cpn.
            if (freshUsable.isEmpty()) {
                YouTubeMusicClient.invalidateCachedVisitorData()
                delay(300L)
                if (gen != generationId || currentTrackKey() != expectedKey) return@launch
                Log.w("MochyStream", "recovery retry-fresh vid=$vid attempt=$attempt visitorDataInvalidated=true")
                freshMeta = NewPipeStreamResolver.resolveAudioStreamsWithMeta(
                    videoId = vid,
                    excludedClients = emptySet(),
                    verifyPast1MiB = true,
                )
                if (gen != generationId || currentTrackKey() != expectedKey) return@launch
                freshUsable = StreamRecovery.filterNonFailedCandidates(
                    StreamRecovery.selectUsableStreams(freshMeta.streams, allowLowBw),
                    failedUrls,
                    emptySet(),
                )
            }

            val freshChosen = StreamRecovery.pickRecoveryStream(freshUsable, curTrack.mimeType, allowLowBw)
            if (freshChosen != null) {
                activeStreamUrl = freshChosen.url
                recentUrlCache.put(vid, freshChosen)
                streamCandidates = freshUsable
                streamAttemptIndex = freshUsable.indexOf(freshChosen).coerceAtLeast(0)
                recoveredAtPosMs = savedPos
                Log.i(
                    "MochyStream",
                    "recovered source=fresh resolveSource=${freshMeta.resolveSource} vid=$vid client=${freshChosen.client} itag=${freshChosen.itag} prevKbps=${curTrack.bitrateBps / 1000} newKbps=${freshChosen.bitrateBps / 1000} savedPosMs=$savedPos elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}",
                )
                onStartResolvedStream(curTrack, freshChosen, savedPos)
                return@launch
            }

            // Pass 3: only consider unfailed backup candidates that explicitly pass the past-1-MiB HTTP 206 probe.
            val candidateBackups = StreamRecovery.filterNonFailedCandidates(
                StreamRecovery.selectUsableStreams(streamCandidates.drop(streamAttemptIndex + 1), allowLowBw),
                failedUrls,
                failedClientItags,
            )
            for (backup in candidateBackups) {
                if (gen != generationId || currentTrackKey() != expectedKey) return@launch
                if (verifyCandidatePast1MiB(backup, vid)) {
                    activeStreamUrl = backup.url
                    recentUrlCache.put(vid, backup)
                    streamAttemptIndex = streamCandidates.indexOf(backup).coerceAtLeast(streamAttemptIndex + 1)
                    recoveredAtPosMs = savedPos
                    Log.i(
                        "MochyStream",
                        "recovered source=backup vid=$vid client=${backup.client} itag=${backup.itag} prevKbps=${curTrack.bitrateBps / 1000} newKbps=${backup.bitrateBps / 1000} savedPosMs=$savedPos elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}",
                    )
                    onStartResolvedStream(curTrack, backup, savedPos)
                    return@launch
                }
            }

            onResolvingChanged(false)
            onError("Unable to resume playback at ${savedPos / 1000}s ($reason).")
        }
        return true
    }

    fun cancel() {
        generationId++
        streamJob?.cancel()
        asyncProbeJob?.cancel()
        streamJob = null
        asyncProbeJob = null
    }

    companion object {
        private const val TAG = "Mochy"
    }
}
