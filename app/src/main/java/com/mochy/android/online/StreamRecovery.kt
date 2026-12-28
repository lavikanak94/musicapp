package com.mochy.android.online

object StreamRecovery {
    const val MIN_USABLE_BITRATE_BPS = 80_000
    const val MAX_STREAM_RETRIES = 3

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
}
