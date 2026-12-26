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
    suspend fun scanDeviceAudio(context: Context): List<Track> = withContext(Dispatchers.IO) {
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

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.MIME_TYPE} LIKE 'audio/%'"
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

                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                val rawTitle = cursor.getString(titleCol).orEmpty().trim()
                val rawArtist = cursor.getString(artistCol).orEmpty().trim()
                val rawAlbum = cursor.getString(albumCol).orEmpty().trim()
                val mime = cursor.getString(mimeCol).orEmpty().trim()
                val albumId = cursor.getLong(albumIdCol)
                val filePath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                val bitrate = if (bitrateCol >= 0) cursor.getInt(bitrateCol) else 0

                out += Track(
                    id = id,
                    uriString = uri.toString(),
                    title = rawTitle.ifEmpty { filePath.substringAfterLast('/').substringBeforeLast('.') },
                    artist = if (rawArtist.isEmpty() || rawArtist == "<unknown>") "Unknown Artist" else rawArtist,
                    album = if (rawAlbum.isEmpty() || rawAlbum == "<unknown>") "Unknown Album" else rawAlbum,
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
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                        fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                    ) {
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

        track.copy(
            sampleRateHz = sampleRate,
            bitsPerSample = bitsPerSample,
            bitrateBps = bitrate,
        )
    }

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

    suspend fun loadArtwork(context: Context, track: Track, maxDimPx: Int = 512): Bitmap? =
        withContext(Dispatchers.IO) {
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
                BitmapFactory.decodeByteArray(
                    art,
                    0,
                    art.size,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { mmr.release() }
            }
        }
}
