package com.mochy.android.online

object StreamRecovery {
    const val MIN_USABLE_BITRATE_BPS = 80_000
    const val MAX_STREAM_RETRIES = 3
    const val ONE_MIB_BYTES = 1_048_576L
    private val CLEN_REGEX = Regex("""[?&]clen=(\d+)""")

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

    /**
     * Returns a lightweight 1-byte Range header probing just past the 1 MiB cutoff (`1,048,576` bytes)
     * when [contentLengthBytes] exceeds [thresholdBytes]; returns `null` otherwise (no invalid 416 range).
     */
    fun buildPastThresholdProbeRange(
        contentLengthBytes: Long,
        thresholdBytes: Long = ONE_MIB_BYTES,
    ): String? {
        if (contentLengthBytes <= thresholdBytes) return null
        return "bytes=$thresholdBytes-$thresholdBytes"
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
}
