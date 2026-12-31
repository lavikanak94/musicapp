package com.mochy.android.data

import java.util.Locale

data class Track(
    val id: Long,
    val uriString: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val mimeType: String,
    val sizeBytes: Long,
    val bitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val bitsPerSample: Int = 0,
    val albumId: Long = 0L,
    val filePath: String = "",
    val ytVideoId: String = "",
    val artUrl: String = "",
    val isOnline: Boolean = false,
    val albumArtist: String = "",
    val year: Int = 0,
    val matchedLocalPath: String = "",
    val artistBrowseId: String = "",
    val albumBrowseId: String = "",
    val musicVideoType: String = "",
    val preferVideo: Boolean = false,
    val isrc: String = "",
    val losslessSource: String = "",
    val losslessItemId: String = "",
)

object FormatBadge {
    fun codecLabel(mimeType: String, filePath: String = ""): String {
        val m = mimeType.lowercase(Locale.US)
        val ext = filePath.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            m.contains("flac") || ext == "flac" -> "FLAC"
            m.contains("alac") || ext == "alac" -> "ALAC"
            m.contains("wav") || m.contains("x-wav") || ext == "wav" -> "WAV"
            m.contains("opus") || m.contains("webm") || ext == "opus" || ext == "webm" -> "OPUS"
            m.contains("ogg") || m.contains("vorbis") || ext == "ogg" -> "OGG"
            m.contains("mp4") || m.contains("aac") || m.contains("m4a") || ext == "m4a" || ext == "aac" -> "AAC"
            m.contains("mpeg") || m.contains("mp3") || ext == "mp3" -> "MP3"
            else -> ext.uppercase(Locale.US).ifEmpty { "AUDIO" }
        }
    }

    fun isLossless(mimeType: String, filePath: String = ""): Boolean {
        val codec = codecLabel(mimeType, filePath)
        return codec == "FLAC" || codec == "ALAC" || codec == "WAV"
    }

    fun isHiResFlac(track: Track): Boolean =
        isLossless(track.mimeType, track.filePath) &&
            track.bitsPerSample >= 24 &&
            track.sampleRateHz > 48_000

    fun formatAudioBadge(track: Track): String {
        val codec = codecLabel(track.mimeType, track.filePath)
        val lossless = isLossless(track.mimeType, track.filePath)
        return if (lossless && (track.bitsPerSample > 0 || track.sampleRateHz > 0)) {
            val parts = mutableListOf(codec)
            val detail = mutableListOf<String>()
            if (track.bitsPerSample > 0) detail += "${track.bitsPerSample}-bit"
            if (track.sampleRateHz > 0) {
                val khz = track.sampleRateHz / 1000.0
                val khzText = if (khz % 1.0 == 0.0) {
                    String.format(Locale.US, "%.0f kHz", khz)
                } else {
                    String.format(Locale.US, "%.1f kHz", khz)
                }
                detail += khzText
            }
            if (detail.isNotEmpty()) parts += detail.joinToString(" / ")
            parts.joinToString(" • ")
        } else if (track.bitrateBps > 0) {
            val kbps = (track.bitrateBps / 1000).coerceAtLeast(1)
            "$codec • $kbps kbps"
        } else if (track.isOnline) {
            "Online • $codec"
        } else {
            codec
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L)) / 1000L
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", mins, secs)
    }

    fun formatRemaining(positionMs: Long, durationMs: Long): String {
        val rem = (durationMs - positionMs).coerceAtLeast(0L)
        return "-" + formatDuration(rem)
    }

    private val sourceLabelRegex = Regex("""\b(you\s*tube\s*music|yt\s*music)\b""", RegexOption.IGNORE_CASE)

    fun cleanDisplayLabel(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.split("•")
            .map { it.trim() }
            .filter { part ->
                part.isNotEmpty() && !sourceLabelRegex.matches(part)
            }
            .joinToString(" • ") { part ->
                part.replace(sourceLabelRegex, "")
                    .replace(Regex("""\s{2,}"""), " ")
                    .trim(' ', '-', '·', '•')
            }
            .split("•")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" • ")
    }

    fun cleanDisplayAlbum(raw: String?): String {
        val cleaned = cleanDisplayLabel(raw)
        return if (cleaned.equals("Unknown Album", ignoreCase = true)) "" else cleaned
    }

    fun formatTrackSubtitle(
        artist: String?,
        album: String? = null,
        extra: String? = null,
    ): String {
        val parts = mutableListOf<String>()
        val cleanArtist = cleanDisplayLabel(artist).takeUnless { it.equals("Unknown Artist", ignoreCase = true) }.orEmpty()
        val cleanAlbum = cleanDisplayAlbum(album)
        val cleanExtra = cleanDisplayLabel(extra)
        if (cleanArtist.isNotEmpty()) parts += cleanArtist
        if (cleanAlbum.isNotEmpty() && !cleanAlbum.equals(cleanArtist, ignoreCase = true)) parts += cleanAlbum
        if (cleanExtra.isNotEmpty() && parts.none { it.equals(cleanExtra, ignoreCase = true) }) parts += cleanExtra
        return parts.joinToString(" • ")
    }
}
