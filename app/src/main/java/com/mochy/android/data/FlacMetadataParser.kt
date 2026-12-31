package com.mochy.android.data

import java.io.InputStream
import java.nio.charset.StandardCharsets

data class FlacMetadata(
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val totalSamples: Long,
    val durationMs: Long,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val year: Int = 0,
    val isrc: String = "",
)

/**
 * Pure-Kotlin streaming FLAC metadata parser reading `STREAMINFO` (type 0) and
 * `VORBIS_COMMENT` (type 4) directly from an [InputStream] without decoding audio frames.
 */
object FlacMetadataParser {
    private const val MAX_BLOCK_BYTES = 2 * 1024 * 1024
    private const val MAX_METADATA_BLOCKS = 32
    private const val BLOCK_TYPE_STREAMINFO = 0
    private const val BLOCK_TYPE_VORBIS_COMMENT = 4

    /**
     * Parses a raw FLAC `STREAMINFO` header (starting with `"fLaC"` magic) to extract
     * `(sampleRateHz, bitsPerSample)`.
     */
    fun parseStreamInfoHeader(header: ByteArray): Pair<Int, Int>? {
        if (header.size < 26) return null
        if (!hasFlacMagic(header)) return null
        val blockType = header[4].toInt() and 0x7F
        if (blockType != BLOCK_TYPE_STREAMINFO) return null
        val b18 = header[18].toInt() and 0xFF
        val b19 = header[19].toInt() and 0xFF
        val b20 = header[20].toInt() and 0xFF
        val b21 = header[21].toInt() and 0xFF
        val sr = (b18 shl 12) or (b19 shl 4) or (b20 ushr 4)
        val bps = (((b20 and 0x01) shl 4) or (b21 ushr 4)) + 1
        return if (sr > 0 && bps in 4..32) sr to bps else null
    }

    /**
     * Parses `STREAMINFO` and `VORBIS_COMMENT` blocks from [input] safely with bounded reads.
     * Returns `null` if the stream does not begin with a valid `"fLaC"` magic and `STREAMINFO`.
     */
    fun parse(input: InputStream): FlacMetadata? {
        val magic = readExact(input, 4) ?: return null
        if (!hasFlacMagic(magic)) return null

        var sampleRateHz = 0
        var channels = 0
        var bitsPerSample = 0
        var totalSamples = 0L
        var sawStreamInfo = false

        var title = ""
        var artist = ""
        var album = ""
        var albumArtist = ""
        var year = 0
        var isrc = ""

        var isLast = false
        var blocksRead = 0
        while (!isLast && blocksRead < MAX_METADATA_BLOCKS) {
            val blockHeader = readExact(input, 4) ?: break
            blocksRead++
            isLast = (blockHeader[0].toInt() and 0x80) != 0
            val blockType = blockHeader[0].toInt() and 0x7F
            val length = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                ((blockHeader[2].toInt() and 0xFF) shl 8) or
                (blockHeader[3].toInt() and 0xFF)
            if (length < 0 || length > MAX_BLOCK_BYTES) return null

            when (blockType) {
                BLOCK_TYPE_STREAMINFO -> {
                    if (length < 34) return null
                    val data = readExact(input, length) ?: return null
                    val b10 = data[10].toInt() and 0xFF
                    val b11 = data[11].toInt() and 0xFF
                    val b12 = data[12].toInt() and 0xFF
                    val b13 = data[13].toInt() and 0xFF
                    sampleRateHz = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
                    channels = ((b12 ushr 1) and 0x07) + 1
                    bitsPerSample = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
                    totalSamples = ((data[13].toLong() and 0x0F) shl 32) or
                        ((data[14].toLong() and 0xFF) shl 24) or
                        ((data[15].toLong() and 0xFF) shl 16) or
                        ((data[16].toLong() and 0xFF) shl 8) or
                        (data[17].toLong() and 0xFF)
                    if (sampleRateHz <= 0 || bitsPerSample !in 4..32 || channels !in 1..8) {
                        return null
                    }
                    sawStreamInfo = true
                }
                BLOCK_TYPE_VORBIS_COMMENT -> {
                    val data = readExact(input, length) ?: break
                    val comments = parseVorbisComment(data)
                    title = comments["TITLE"].orEmpty()
                    artist = comments["ARTIST"].orEmpty()
                    album = comments["ALBUM"].orEmpty()
                    albumArtist = comments["ALBUMARTIST"].orEmpty()
                    isrc = comments["ISRC"].orEmpty().trim()
                    val dateRaw = comments["DATE"] ?: comments["YEAR"] ?: ""
                    year = Regex("""\b(19|20)\d{2}\b""").find(dateRaw)?.value?.toIntOrNull() ?: 0
                }
                else -> {
                    if (!skipExact(input, length.toLong())) break
                }
            }
        }

        if (!sawStreamInfo) return null
        val durationMs = if (totalSamples > 0L && sampleRateHz > 0) {
            (totalSamples * 1000L) / sampleRateHz.toLong()
        } else {
            0L
        }
        return FlacMetadata(
            sampleRateHz = sampleRateHz,
            channels = channels,
            bitsPerSample = bitsPerSample,
            totalSamples = totalSamples,
            durationMs = durationMs,
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            year = year,
            isrc = isrc,
        )
    }

    internal fun parseVorbisComment(block: ByteArray): Map<String, String> {
        val out = linkedMapOf<String, String>()
        var offset = 0
        val vendorLen = readU32LE(block, offset) ?: return out
        offset += 4
        if (vendorLen < 0 || vendorLen > block.size - offset) return out
        offset += vendorLen.toInt()
        val count = readU32LE(block, offset) ?: return out
        offset += 4
        val safeCount = count.coerceAtMost(256L).toInt()
        for (i in 0 until safeCount) {
            val len = readU32LE(block, offset) ?: break
            offset += 4
            if (len < 0 || len > block.size - offset) break
            val entry = String(block, offset, len.toInt(), StandardCharsets.UTF_8)
            offset += len.toInt()
            val eq = entry.indexOf('=')
            if (eq > 0) {
                val key = entry.substring(0, eq).trim().uppercase(java.util.Locale.US)
                val value = entry.substring(eq + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty() && !out.containsKey(key)) {
                    out[key] = value
                }
            }
        }
        return out
    }

    private fun hasFlacMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 'f'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() &&
            bytes[3] == 'C'.code.toByte()

    private fun readU32LE(bytes: ByteArray, offset: Int): Long? {
        if (offset < 0 || offset + 4 > bytes.size) return null
        return (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray? {
        if (count == 0) return ByteArray(0)
        val buf = ByteArray(count)
        var total = 0
        while (total < count) {
            val n = input.read(buf, total, count - total)
            if (n <= 0) return null
            total += n
        }
        return buf
    }

    private fun skipExact(input: InputStream, count: Long): Boolean {
        var remaining = count
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val b = input.read()
                if (b < 0) return false
                remaining--
            }
        }
        return true
    }
}
