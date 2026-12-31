package com.mochy.android.lossless

import com.mochy.android.data.Track

enum class LosslessSourceKind {
    LOCAL_FILE,
    OPENSUBSONIC,
    INTERNET_ARCHIVE,
}

data class LosslessTrack(
    val sourceKind: LosslessSourceKind,
    val sourceId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val mimeType: String = "audio/flac",
    val bitDepth: Int = 0,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 2,
    val bitrateBps: Int = 0,
    val sizeBytes: Long = 0L,
    val year: Int = 0,
    val isrc: String = "",
    val coverArtId: String = "",
    val artUrl: String = "",
    val streamUrl: String = "",
) {
    /** Converts into a playable [Track] preserving hi-res metadata and source URI. */
    fun toTrack(idSeed: Long = ("${sourceKind.name}:$sourceId").hashCode().toLong() and 0x7FFF_FFFFL): Track = Track(
        id = if (idSeed == 0L) 1L else idSeed,
        uriString = streamUrl,
        title = title,
        artist = artist.ifBlank { "Unknown Artist" },
        album = album,
        durationMs = durationMs,
        mimeType = mimeType.ifBlank { "audio/flac" },
        sizeBytes = sizeBytes,
        bitrateBps = bitrateBps,
        sampleRateHz = sampleRateHz,
        bitsPerSample = bitDepth,
        filePath = if (mimeType.contains("flac", ignoreCase = true) || streamUrl.endsWith(".flac", ignoreCase = true)) {
            "$sourceId.flac"
        } else {
            sourceId
        },
        ytVideoId = when (sourceKind) {
            LosslessSourceKind.OPENSUBSONIC -> "subsonic:$sourceId"
            LosslessSourceKind.INTERNET_ARCHIVE -> "archive:$sourceId"
            LosslessSourceKind.LOCAL_FILE -> ""
        },
        artUrl = artUrl,
        isOnline = sourceKind != LosslessSourceKind.LOCAL_FILE,
        year = year,
        isrc = isrc,
        losslessSource = sourceKind.name,
        losslessItemId = sourceId,
    )
}

data class LosslessStream(
    val url: String,
    val mimeType: String,
    val bitDepth: Int = 0,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 2,
    val bitrateBps: Int = 0,
    val durationMs: Long = 0L,
    val sourceKind: LosslessSourceKind,
    val sourceId: String,
)

data class LosslessLyrics(
    val plainText: String = "",
    val syncedLrc: String = "",
    val provider: String = "",
)

data class LosslessServerStatus(
    val ok: Boolean,
    val message: String,
    val serverVersion: String = "",
    val username: String = "",
    val extensions: List<String> = emptyList(),
    val errorCode: Int = 0,
)

/**
 * Pluggable interface for $0 lossless audio sources (self-hosted OpenSubsonic servers,
 * public-domain/open-licensed Internet Archive collections, etc.).
 */
interface LosslessAudioSource {
    val kind: LosslessSourceKind
    val displayName: String

    suspend fun search(query: String, limit: Int = 30): List<LosslessTrack>
    suspend fun resolveStream(track: LosslessTrack): LosslessStream?
    suspend fun getLyrics(track: LosslessTrack): LosslessLyrics? = null
}
