package com.mochy.android.online

object StreamRecovery {
    const val MIN_USABLE_BITRATE_BPS = 80_000
    const val MAX_STREAM_RETRIES = 3
    const val ONE_MIB_BYTES = 1_048_576L
    const val DEFAULT_PROBE_SLICE_BYTES = 1_048_576L
    const val MOBILE_PROBE_SLICE_BYTES = 524_288L
    private val CLEN_REGEX = Regex("""[?&]clen=(\d+)""")
    private val ITAG_REGEX = Regex("""[?&]itag=(\d+)""")

    /**
     * Filters out sub-usable (< 80 kbps) low-bandwidth streams unless the caller explicitly allows
     * low-bandwidth fallback and no usable >= 80 kbps stream exists.
     */
    fun selectUsableStreams(
        candidates: List<ResolvedStream>,
        allowLowBandwidthFallback: Boolean = false,
    ): List<ResolvedStream> {
        if (candidates.isEmpty()) return emptyList()
        val highQuality = candidates.filter { it.bitrateBps == 0 || it.bitrateBps >= MIN_USABLE_BITRATE_BPS }
        if (highQuality.isNotEmpty()) return highQuality
        return if (allowLowBandwidthFallback) candidates else emptyList()
    }

    /**
     * Picks the best re-resolved stream while keeping peak non-DRC codec preference (>= 80 kbps).
     */
    fun pickRecoveryStream(
        fresh: List<ResolvedStream>,
        preferredMime: String,
        allowLowBandwidthFallback: Boolean = false,
    ): ResolvedStream? {
        val usable = selectUsableStreams(fresh, allowLowBandwidthFallback)
        if (usable.isEmpty()) return null
        val wantOpus = preferredMime.contains("opus", ignoreCase = true) ||
            preferredMime.contains("webm", ignoreCase = true)
        val sameCodec = if (wantOpus) {
            usable.firstOrNull { it.mimeType.contains("opus", ignoreCase = true) || it.mimeType.contains("webm", ignoreCase = true) }
        } else {
            usable.firstOrNull { it.mimeType.contains("mp4", ignoreCase = true) || it.mimeType.contains("m4a", ignoreCase = true) }
        }
        return sameCodec ?: usable.firstOrNull()
    }

    fun computeRecoveryPositionMs(
        reportedPosMs: Long,
        lastValidPosMs: Long,
        durationMs: Long,
    ): Long {
        val best = maxOf(reportedPosMs.coerceAtLeast(0L), lastValidPosMs.coerceAtLeast(0L))
        return if (durationMs > 2_000L) best.coerceAtMost(durationMs - 1_000L) else best
    }

    fun shouldRecoverPrematureEnd(
        positionMs: Long,
        durationMs: Long,
        isOnline: Boolean,
        retryCount: Int,
    ): Boolean {
        if (!isOnline || retryCount >= MAX_STREAM_RETRIES) return false
        if (durationMs <= 20_000L) return false
        return positionMs in 1_000L until (durationMs - 6_000L)
    }

    /** Expired/forbidden/missing stream URLs must fail fast to URL refresh instead of burning retries. */
    fun shouldFailFastOnHttpStatus(responseCode: Int): Boolean =
        responseCode == 403 || responseCode == 404 || responseCode == 410

    /** Fast transient retry backoff (400 ms, 1000 ms); returns -1L when retries are exhausted. */
    fun transientRetryDelayMs(errorCount: Int, maxRetries: Int = 2): Long = when {
        errorCount <= 0 -> 400L
        errorCount == 1 && maxRetries >= 1 -> 400L
        errorCount == 2 && maxRetries >= 2 -> 1_000L
        else -> -1L
    }

    /** Prefers real VBR average bitrate (> 0); falls back to peak bitrate only when average is missing/0. */
    fun resolveStreamBitrateBps(averageBitrateBps: Int, peakBitrateBps: Int): Int = when {
        averageBitrateBps > 0 -> averageBitrateBps
        peakBitrateBps > 0 -> peakBitrateBps
        else -> 0
    }

    /**
     * Prevents ExoPlayer's container peak `Format.bitrate` from overwriting a known VBR `averageBitrate`
     * (e.g., `138 kbps` flipping to `160 kbps`), while still updating when `averageBitrate` is real
     * or when no bitrate was previously known.
     */
    fun shouldOverwriteBitrateBps(
        currentBps: Int,
        trackFormatAvgBps: Int,
        trackFormatPeakBps: Int,
    ): Int = when {
        trackFormatAvgBps > 0 -> trackFormatAvgBps
        currentBps <= 0 && trackFormatPeakBps > 0 -> trackFormatPeakBps
        else -> currentBps
    }

    /** Computes bounded HTTP Range slice length safely for chunked googlevideo streaming. */
    fun computeChunkSliceLength(curPos: Long, endPos: Long, maxChunkBytes: Long): Long {
        if (maxChunkBytes <= 0L) return 0L
        return if (endPos > 0L) {
            (endPos - curPos).coerceIn(0L, maxChunkBytes)
        } else {
            maxChunkBytes
        }
    }

    /** Keeps the resolving spinner visible until ExoPlayer actually hits `STATE_READY` (no silent gap). */
    fun shouldClearResolvingOnReady(awaitingReady: Boolean, isStateReady: Boolean): Boolean =
        awaitingReady && isStateReady

    /** Extracts `clen=<bytes>` query parameter from a googlevideo stream URL, or -1L if absent. */
    fun extractContentLengthFromUrl(url: String): Long =
        CLEN_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L } ?: -1L

    /** Extracts `itag=<num>` query parameter from a googlevideo stream URL, or empty string if absent. */
    fun extractItagFromUrl(url: String): String =
        ITAG_REGEX.find(url)?.groupValues?.getOrNull(1).orEmpty()

    /**
     * Returns a Range header strictly past the 1 MiB cutoff (`1,048,576` bytes) matching the actual
     * slice length ExoPlayer requests (1 MiB progressive / 512 KiB mobile, capped to `clen - 1`).
     * Avoids 1-byte probe false positives where YouTube returns 206 for `bytes=1048576-1048576`
     * while rejecting multi-KiB slices crossing/past 1 MiB with HTTP 403.
     * Returns `null` when [contentLengthBytes] <= [thresholdBytes] (no invalid 416 range).
     */
    fun buildPastThresholdProbeRange(
        contentLengthBytes: Long,
        thresholdBytes: Long = ONE_MIB_BYTES,
        maxProbeSliceBytes: Long = DEFAULT_PROBE_SLICE_BYTES,
    ): String? {
        if (contentLengthBytes <= thresholdBytes) return null
        val safeSlice = maxProbeSliceBytes.coerceAtLeast(1L)
        val endByte = minOf(contentLengthBytes - 1L, thresholdBytes + safeSlice - 1L)
        return "bytes=$thresholdBytes-$endByte"
    }

    /**
     * Accepts a candidate stream only when byte-0 succeeded (`200`/`206`) AND (when checked)
     * the past-1-MiB probe explicitly returned HTTP `206` (rejects `403`/`404`/`410`/`416`/`200`/error).
     */
    fun isProbeRangePlayable(byte0Code: Int, pastThresholdCode: Int?): Boolean {
        if (byte0Code != 200 && byte0Code != 206) return false
        if (pastThresholdCode != null && pastThresholdCode != 206) return false
        return true
    }

    /**
     * Bounded retry policy for transient probe HTTP 403 responses (e.g., `NewPipe/VISIONOS` returning
     * 403 on first pass then 206 immediately afterward): retries at most [maxRetries] time(s).
     */
    fun shouldRetryTransientProbe403(
        attempt: Int,
        probeCodes: List<Int>,
        maxRetries: Int = 1,
    ): Boolean = attempt < maxRetries && probeCodes.any { it == 403 }

    /** Stops candidate probing immediately once a preferred candidate passes both byte-0 and 1 MiB checks. */
    fun isVerifiedProbeCode(code: Int): Boolean = code == 200 || code == 206

    /**
     * On NewPipe responses where the top-ranked candidate returns HTTP 403, all sibling URLs from the
     * same response typically share the same transient 403; fail fast to the single bounded retry.
     */
    fun shouldFailFastSiblingProbesOn403(candidateIndex: Int, probeCode: Int): Boolean =
        candidateIndex == 0 && probeCode == 403

    /** Pure short-circuit helper: evaluates candidates in order and stops on the first verified one. */
    fun selectFirstVerifiedIndex(
        candidateCodes: List<Int>,
        failFastFirst403: Boolean = false,
    ): Pair<Int, Int> {
        var probed = 0
        for (i in candidateCodes.indices) {
            probed++
            val code = candidateCodes[i]
            if (isVerifiedProbeCode(code)) return i to probed
            if (failFastFirst403 && shouldFailFastSiblingProbesOn403(i, code)) return -1 to probed
        }
        return -1 to probed
    }

    /**
     * Guard for concurrent past-1-MiB checks running while playback starts:
     * triggers a proactive swap only when the exact generation & URL are still active,
     * the status is 403/404/410, and the client has not already been proactively swapped
     * for this videoId (prevents infinite loops and stale-track disruption).
     */
    fun shouldTriggerProactive403Recovery(
        activeGeneration: Long,
        probeGeneration: Long,
        activeUrl: String,
        probeUrl: String,
        httpCode: Int,
        clientKey: String,
        alreadySwappedClients: Set<String>,
    ): Boolean {
        if (activeGeneration != probeGeneration) return false
        if (activeUrl.isBlank() || activeUrl != probeUrl) return false
        if (!shouldFailFastOnHttpStatus(httpCode)) return false
        val normalized = clientKey.trim().uppercase()
        if (normalized.isNotEmpty() && alreadySwappedClients.any { it.trim().uppercase() == normalized }) {
            return false
        }
        return true
    }

    /** Stable `(CLIENT, itag)` key used to avoid re-probing or looping on a failed format in one recovery pass. */
    fun clientItagKey(client: String, itag: Int): String = "${client.trim().uppercase()}:$itag"

    /**
     * Filters out exact URLs and `(client, itag)` pairs already rejected with 403/404/410
     * during the current recovery pass so broken backups (e.g. unprobed itag=140) never loop.
     */
    fun filterNonFailedCandidates(
        candidates: List<ResolvedStream>,
        failedUrls: Set<String>,
        failedClientItags: Set<String>,
    ): List<ResolvedStream> {
        if (candidates.isEmpty()) return emptyList()
        return candidates.filterNot { s ->
            s.url in failedUrls || clientItagKey(s.client, s.itag) in failedClientItags
        }
    }

    /**
     * Pure gate deciding whether a candidate backup stream passes the mandatory past-1-MiB check
     * before `prepare()` is allowed: short streams (`clen <= 1 MiB`) pass without a range call;
     * streams `> 1 MiB` must explicitly return HTTP `206`.
     */
    fun isRecoveryCandidateVerified(contentLengthBytes: Long, pastThresholdProbeCode: Int?): Boolean {
        if (buildPastThresholdProbeRange(contentLengthBytes) == null) return true
        return pastThresholdProbeCode == 206
    }

    /** Tracks whether a client's negative `LOGIN_REQUIRED` cache entry is still active. */
    fun isNegativeCacheActive(cachedUntilMs: Long, nowMs: Long): Boolean = cachedUntilMs > nowMs
}

/**
 * Bounded in-memory LRU cache (max 10 tracks, 2-hour TTL, zero disk persistence) storing
 * recently resolved online stream metadata so `Previous` / `JumpHistory` / replay start instantly
 * without re-calling `/youtubei/v1/player`. Headers live in [StreamHeadersRegistry] (cap 96).
 */
class RecentResolvedUrlCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    data class Entry(
        val videoId: String,
        val stream: ResolvedStream,
        val contentLength: Long,
        val cachedAtMs: Long,
    )

    private val map = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun put(videoId: String, stream: ResolvedStream, nowMs: Long = System.currentTimeMillis()) {
        if (videoId.isBlank() || stream.url.isBlank()) return
        val clen = StreamRecovery.extractContentLengthFromUrl(stream.url)
        map[videoId] = Entry(
            videoId = videoId,
            stream = stream,
            contentLength = clen,
            cachedAtMs = nowMs,
        )
    }

    @Synchronized
    fun get(videoId: String, nowMs: Long = System.currentTimeMillis()): Entry? {
        if (videoId.isBlank()) return null
        val entry = map[videoId] ?: return null
        if (nowMs - entry.cachedAtMs >= ttlMs) {
            map.remove(videoId)
            return null
        }
        return entry
    }

    @Synchronized
    fun evict(videoId: String) {
        if (videoId.isNotBlank()) map.remove(videoId)
    }

    @Synchronized
    fun evictUrl(url: String) {
        if (url.isBlank()) return
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.stream.url == url) {
                iter.remove()
            }
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size

    companion object {
        const val DEFAULT_MAX_ENTRIES = 10
        const val DEFAULT_TTL_MS = 2L * 60L * 60L * 1000L
    }
}
