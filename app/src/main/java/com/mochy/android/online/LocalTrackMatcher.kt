package com.mochy.android.online

import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import kotlin.math.abs

/**
 * Android port of /home/lavi/Musicapp/src/online/LocalTrackMatcher.cpp.
 * Matches an online YouTube Music track against scanned local lossless FLAC/ALAC/WAV masters
 * so Mochy plays the true lossless file on disk whenever available.
 */
object LocalTrackMatcher {
    private val stripRegex = Regex(
        """[\(\[\{](?:(?:feat\.?|ft\.?|featuring)\b[^\)\]\}]*|official\s*(?:music\s*)?video|official\s*audio|lyric(?:s)?\s*video|visualizer|audio|hd|4k|remaster(?:ed)?(?:\s*\d{4})?|explicit|clean)[\)\]\}]""",
        RegexOption.IGNORE_CASE,
    )
    private val featRegex = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
    private val nonWordRegex = Regex("""[^a-z0-9\s]""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun normalize(raw: String): String {
        var s = raw.lowercase().trim()
        s = stripRegex.replace(s, " ")
        s = featRegex.replace(s, "")
        s = s.replace("&", " and ")
        s = nonWordRegex.replace(s, " ")
        return multiSpaceRegex.replace(s, " ").trim()
    }

    fun findBestLocalMatch(online: Track, localLibrary: List<Track>): Track? {
        if (!online.isOnline || localLibrary.isEmpty()) return null
        val targetTitle = normalize(online.title)
        if (targetTitle.length < 2) return null
        val targetArtist = normalize(online.artist.substringBefore(" • ").substringBefore(","))
        if (targetArtist.isEmpty()) return null

        var best: Track? = null
        var bestScore = Int.MIN_VALUE

        for (local in localLibrary) {
            if (local.isOnline || local.uriString.isBlank()) continue
            val localTitle = normalize(local.title)
            if (localTitle.isEmpty()) continue
            val titleExact = localTitle == targetTitle
            val titleContains = !titleExact &&
                targetTitle.length >= 4 && localTitle.length >= 4 &&
                (localTitle.contains(targetTitle) || targetTitle.contains(localTitle))
            if (!titleExact && !titleContains) continue

            val localArtist = normalize(local.artist)
            val artistOk = localArtist.isNotEmpty() &&
                (localArtist.contains(targetArtist) || targetArtist.contains(localArtist))
            if (!artistOk) continue

            if (online.durationMs > 0L && local.durationMs > 0L) {
                val diffMs = abs(online.durationMs - local.durationMs)
                if (diffMs > 4_000L) continue
            }

            var score = 0
            score += if (titleExact) 100 else 55
            score += 50
            if (FormatBadge.isLossless(local.mimeType, local.filePath)) score += 60
            if (local.bitsPerSample >= 24) score += 20
            if (online.durationMs > 0L && local.durationMs > 0L) {
                val diffSec = (abs(online.durationMs - local.durationMs) / 1000L).toInt()
                score -= diffSec * 5
            }
            if (score > bestScore) {
                bestScore = score
                best = local
            }
        }
        return best?.takeIf { bestScore >= 140 }
    }
}
