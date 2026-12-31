package com.mochy.android.lossless

import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.online.LocalTrackMatcher
import kotlin.math.abs

sealed interface LosslessResolution {
    data class LocalMatch(val track: Track) : LosslessResolution
    data class RemoteMatch(val losslessTrack: LosslessTrack, val stream: LosslessStream) : LosslessResolution
    data object None : LosslessResolution
}

/**
 * Resolves the highest-priority $0 lossless audio source for non-video tracks:
 * 1) Local device `.flac` / lossless file (offline, zero bandwidth)
 * 2) Configured OpenSubsonic server (skipped when metered & `wifiOnlyLossless = true`)
 * 3) Existing online stream (Internet Archive never auto-swaps unless explicitly opted in)
 *
 * Strictly returns [LosslessResolution.None] when `track.preferVideo == true`.
 */
class LosslessSourceResolver(
    private val subsonicSource: OpenSubsonicSource?,
    private val preferLocalLossless: () -> Boolean,
    private val wifiOnlyLossless: () -> Boolean,
    private val isMeteredConnection: () -> Boolean,
) {
    suspend fun resolve(target: Track, localLibrary: List<Track>): LosslessResolution {
        if (target.preferVideo || !target.isOnline) return LosslessResolution.None
        if (target.losslessSource.isNotEmpty()) return LosslessResolution.None

        // 1) Local device lossless match (offline, $0 bandwidth).
        if (preferLocalLossless()) {
            val local = findBestLocalMatch(target, localLibrary)
            if (local != null) return LosslessResolution.LocalMatch(local)
        }

        // 2) Configured OpenSubsonic server (respects Wi-Fi-only guardrail).
        if (subsonicSource != null && (!wifiOnlyLossless() || !isMeteredConnection())) {
            val query = "${target.title} ${target.artist.substringBefore(" • ").substringBefore(",")}".trim()
            if (query.length >= 2) {
                val candidates = subsonicSource.search(query, limit = 10)
                val best = pickBestSubsonicMatch(target, candidates)
                if (best != null) {
                    val stream = subsonicSource.resolveStream(best)
                    if (stream != null) {
                        return LosslessResolution.RemoteMatch(best, stream)
                    }
                }
            }
        }

        return LosslessResolution.None
    }

    companion object {
        const val STRICT_DURATION_TOLERANCE_MS = 2_000L

        fun findBestLocalMatch(online: Track, localLibrary: List<Track>): Track? {
            if (online.preferVideo || !online.isOnline || localLibrary.isEmpty()) return null
            if (online.isrc.isNotBlank()) {
                val exactIsrc = localLibrary.firstOrNull { local ->
                    !local.isOnline &&
                        local.uriString.isNotBlank() &&
                        local.isrc.equals(online.isrc, ignoreCase = true)
                }
                if (exactIsrc != null) return exactIsrc
            }
            return LocalTrackMatcher.findBestLocalMatch(online, localLibrary)
        }

        /**
         * Matches an online track against OpenSubsonic candidates:
         * exact `isrc` match always wins; otherwise requires exact normalized title,
         * matching artist, and duration within ±2000 ms (preferring lossless/hi-res).
         */
        fun pickBestSubsonicMatch(target: Track, candidates: List<LosslessTrack>): LosslessTrack? {
            if (target.preferVideo || candidates.isEmpty()) return null
            if (target.isrc.isNotBlank()) {
                val isrcMatches = candidates.filter { it.isrc.equals(target.isrc, ignoreCase = true) }
                if (isrcMatches.isNotEmpty()) {
                    return isrcMatches.maxByOrNull(::losslessScore)
                }
            }
            val normTitle = LocalTrackMatcher.normalize(target.title)
            val normArtist = LocalTrackMatcher.normalize(target.artist.substringBefore(" • ").substringBefore(","))
            if (normTitle.length < 2 || normArtist.isEmpty()) return null

            val eligible = candidates.filter { c ->
                val cTitle = LocalTrackMatcher.normalize(c.title)
                val cArtist = LocalTrackMatcher.normalize(c.artist)
                val titleMatch = cTitle == normTitle
                val artistMatch = cArtist.isNotEmpty() && (cArtist.contains(normArtist) || normArtist.contains(cArtist))
                val durMatch = target.durationMs <= 0L || c.durationMs <= 0L ||
                    abs(target.durationMs - c.durationMs) <= STRICT_DURATION_TOLERANCE_MS
                titleMatch && artistMatch && durMatch
            }
            return eligible.maxByOrNull(::losslessScore)
        }

        private fun losslessScore(t: LosslessTrack): Int {
            var score = 0
            if (FormatBadge.isLossless(t.mimeType, t.sourceId)) score += 100
            if (t.bitDepth >= 24) score += 40
            if (t.sampleRateHz > 48_000) score += 30
            if (t.sampleRateHz >= 44_100) score += 10
            return score
        }
    }
}
