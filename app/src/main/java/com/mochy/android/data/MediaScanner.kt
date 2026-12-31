package com.mochy.android.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MediaScanner {
    private val nonMusicPathTokens = listOf(
        "/whatsapp/",
        "/voice notes/",
        "/voice_notes/",
        "/callrecordings/",
        "/call recordings/",
        "/call_rec/",
        "/recordings/",
        "/voicerecorder/",
        "/soundrecorder/",
        "/notifications/",
        "/ringtones/",
        "/alarms/",
        "/telegram audio/",
    )

    private val voiceTitleRegex = Regex("""^(\d+(\.\d+)?|\d{2}-\d{2}-\d{4}.*|aud-\d{8}-wa\d+.*|ptt-\d+.*|call_?rec.*)$""", RegexOption.IGNORE_CASE)

    /**
     * Pure unit-testable music filter: excludes WhatsApp voice notes, call recordings,
     * short untagged WAV clips (< 45 s), and generic numeric recording names unless opted in.
     */
    fun isMusicTrack(
        title: String,
        artist: String,
        durationMs: Long,
        mimeType: String,
        filePath: String,
        includeVoiceNotes: Boolean = false,
    ): Boolean {
        if (durationMs < 1_000L) return false
        if (includeVoiceNotes) return true

        val lowerPath = filePath.lowercase()
        if (nonMusicPathTokens.any { lowerPath.contains(it) }) return false
        val lowerTitle = title.trim().lowercase()
        val lowerArtist = artist.trim().lowercase()
        val isUnknownArtist = lowerArtist.isEmpty() || lowerArtist == "<unknown>" || lowerArtist == "unknown artist"
        val isWav = mimeType.lowercase().contains("wav") || lowerPath.endsWith(".wav")

        if (lowerTitle.contains("voiceover") || lowerTitle.contains("voice note") || lowerTitle.contains("recording")) {
            if (isUnknownArtist) return false
        }
        if (voiceTitleRegex.matches(lowerTitle) && isUnknownArtist) return false
        if (isWav && isUnknownArtist && durationMs < 45_000L) return false
        if (isUnknownArtist && durationMs < 30_000L && !lowerPath.contains("/music/")) return false
        return true
    }

    suspend fun scanDeviceAudio(
        context: Context,
        includeVoiceNotes: Boolean = false,
    ): List<Track> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Track>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DATA,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projection += MediaStore.Audio.Media.BITRATE
        }

        val selection = if (includeVoiceNotes) {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.MIME_TYPE} LIKE 'audio/%'"
        } else {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        }
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        context.contentResolver.query(
            collection,
            projection.toTypedArray(),
            selection,
            null,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
            val bitrateCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                cursor.getColumnIndex(MediaStore.Audio.Media.BITRATE)
            } else {
                -1
            }

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val duration = cursor.getLong(durCol)
                val size = cursor.getLong(sizeCol)
                if (duration < 1000L || size <= 0L) continue

                val filePath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                val rawTitle = cursor.getString(titleCol).orEmpty().trim()
                val title = rawTitle.ifEmpty { filePath.substringAfterLast('/').substringBeforeLast('.') }
                val rawArtist = cursor.getString(artistCol).orEmpty().trim()
                val artist = if (rawArtist.isEmpty() || rawArtist == "<unknown>") "Unknown Artist" else rawArtist
                val rawAlbum = cursor.getString(albumCol).orEmpty().trim()
                val album = if (rawAlbum.isEmpty() || rawAlbum == "<unknown>") "Unknown Album" else rawAlbum
                val mime = cursor.getString(mimeCol).orEmpty().trim()

                if (!isMusicTrack(title, artist, duration, mime, filePath, includeVoiceNotes)) {
                    continue
                }

                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                val albumId = cursor.getLong(albumIdCol)
                val bitrate = if (bitrateCol >= 0) cursor.getInt(bitrateCol) else 0

                out += Track(
                    id = id,
                    uriString = uri.toString(),
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = duration,
                    mimeType = mime,
                    sizeBytes = size,
                    bitrateBps = bitrate,
                    albumId = albumId,
                    filePath = filePath,
                )
            }
        }
        out
    }

    suspend fun enrichTrackFormat(context: Context, track: Track): Track = withContext(Dispatchers.IO) {
        val uri = Uri.parse(track.uriString)
        var sampleRate = track.sampleRateHz
        var bitsPerSample = track.bitsPerSample
        var bitrate = track.bitrateBps

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        bitrate = fmt.getInteger(MediaFormat.KEY_BIT_RATE)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        bitsPerSample = when (fmt.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                            android.media.AudioFormat.ENCODING_PCM_8BIT -> 8
                            android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                            android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                            android.media.AudioFormat.ENCODING_PCM_32BIT -> 32
                            android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                            else -> bitsPerSample
                        }
                    }
                    if (bitsPerSample == 0 && fmt.containsKey("bits-per-sample")) {
                        bitsPerSample = fmt.getInteger("bits-per-sample")
                    }
                    break
                }
            }
        } catch (_: Throwable) {
            // Leave metadata as-is if extractor cannot inspect this URI
        } finally {
            runCatching { extractor.release() }
        }

        // Fallback: parse raw FLAC STREAMINFO + VORBIS_COMMENT metadata blocks when MediaExtractor
        // omits bit depth, sample rate, or tags (prevents 24-bit / 96 kHz masters downgrading).
        val looksFlac = track.mimeType.contains("flac", ignoreCase = true) ||
            track.filePath.endsWith(".flac", ignoreCase = true)
        var enrichedTitle = track.title
        var enrichedArtist = track.artist
        var enrichedAlbum = track.album
        var enrichedAlbumArtist = track.albumArtist
        var enrichedYear = track.year
        var enrichedIsrc = track.isrc
        if (looksFlac && (bitsPerSample == 0 || sampleRate == 0 || enrichedIsrc.isEmpty())) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    FlacMetadataParser.parse(stream)?.let { meta ->
                        if (sampleRate == 0 && meta.sampleRateHz > 0) sampleRate = meta.sampleRateHz
                        if (bitsPerSample == 0 && meta.bitsPerSample > 0) bitsPerSample = meta.bitsPerSample
                        if (enrichedTitle.isBlank() && meta.title.isNotBlank()) enrichedTitle = meta.title
                        if ((enrichedArtist.isBlank() || enrichedArtist == "Unknown Artist") && meta.artist.isNotBlank()) enrichedArtist = meta.artist
                        if ((enrichedAlbum.isBlank() || enrichedAlbum == "Unknown Album") && meta.album.isNotBlank()) enrichedAlbum = meta.album
                        if (enrichedAlbumArtist.isBlank() && meta.albumArtist.isNotBlank()) enrichedAlbumArtist = meta.albumArtist
                        if (enrichedYear == 0 && meta.year > 0) enrichedYear = meta.year
                        if (enrichedIsrc.isBlank() && meta.isrc.isNotBlank()) enrichedIsrc = meta.isrc
                    }
                }
            }
        }

        track.copy(
            title = enrichedTitle,
            artist = enrichedArtist,
            album = enrichedAlbum,
            albumArtist = enrichedAlbumArtist,
            year = enrichedYear,
            isrc = enrichedIsrc,
            sampleRateHz = sampleRate,
            bitsPerSample = bitsPerSample,
            bitrateBps = bitrate,
        )
    }

    /**
     * Parses FLAC magic ("fLaC") + STREAMINFO block (type 0) to extract (sampleRateHz, bitsPerSample).
     */
    internal fun parseFlacStreamInfo(header: ByteArray): Pair<Int, Int>? =
        FlacMetadataParser.parseStreamInfoHeader(header)

    suspend fun loadTrackFromUri(context: Context, uri: Uri): Track? = withContext(Dispatchers.IO) {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, uri)
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
                ?: "Audio Track"
            val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: "Unknown Artist"
            val album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?: "Unknown Album"
            val duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val mime = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                ?: context.contentResolver.getType(uri).orEmpty()
            val bitrate = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
            val base = Track(
                id = uri.toString().hashCode().toLong(),
                uriString = uri.toString(),
                title = title,
                artist = artist,
                album = album,
                durationMs = duration,
                mimeType = mime,
                sizeBytes = 0L,
                bitrateBps = bitrate,
                filePath = uri.lastPathSegment.orEmpty(),
            )
            enrichTrackFormat(context, base)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private val artCache = object : android.util.LruCache<String, Bitmap>(20 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun getCachedArtwork(track: Track): Bitmap? = artCache.get(track.uriString)

    suspend fun loadArtwork(context: Context, track: Track, maxDimPx: Int = 512): Bitmap? {
        artCache.get(track.uriString)?.let { return it }
        return withContext(Dispatchers.IO) {
            val uri = Uri.parse(track.uriString)
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(context, uri)
                val art = mmr.embeddedPicture ?: return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(art, 0, art.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > maxDimPx * 2 || bounds.outHeight / sample > maxDimPx * 2) {
                    sample *= 2
                }
                val bmp = BitmapFactory.decodeByteArray(
                    art,
                    0,
                    art.size,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
                if (bmp != null) artCache.put(track.uriString, bmp)
                bmp
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { mmr.release() }
            }
        }
    }
}
