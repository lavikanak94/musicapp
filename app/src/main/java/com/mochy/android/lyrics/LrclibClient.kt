package com.mochy.android.lyrics

import com.mochy.android.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

object LrclibClient {
    private const val USER_AGENT = "Mochy-Android/0.1.0 (+https://github.com/realidkroo/Mochy-Music)"
    private const val TIMEOUT_MS = 8_000

    suspend fun fetchLyrics(track: Track): ParsedLyrics? = withContext(Dispatchers.IO) {
        val title = track.title.trim()
        val artist = track.artist.takeIf { it != "Unknown Artist" }?.trim().orEmpty()
        if (title.isEmpty()) return@withContext null

        val durationSec = (track.durationMs / 1000L).coerceAtLeast(0L)
        val exact = queryGet(title, artist, track.album.takeIf { it != "Unknown Album" }.orEmpty(), durationSec)
        if (exact != null) return@withContext exact

        querySearch(title, artist, durationSec)
    }

    private fun queryGet(title: String, artist: String, album: String, durationSec: Long): ParsedLyrics? {
        val q = buildString {
            append("track_name=").append(enc(title))
            if (artist.isNotEmpty()) append("&artist_name=").append(enc(artist))
            if (album.isNotEmpty()) append("&album_name=").append(enc(album))
            if (durationSec > 0L) append("&duration=").append(durationSec)
        }
        val body = httpGet("https://lrclib.net/api/get?$q") ?: return null
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        return fromJsonObject(obj)
    }

    private fun querySearch(title: String, artist: String, durationSec: Long): ParsedLyrics? {
        val q = buildString {
            append("track_name=").append(enc(title))
            if (artist.isNotEmpty()) append("&artist_name=").append(enc(artist))
        }
        val body = httpGet("https://lrclib.net/api/search?$q") ?: return null
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return null
        var best: JSONObject? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val synced = obj.optString("syncedLyrics").trim()
            val plain = obj.optString("plainLyrics").trim()
            if (synced.isEmpty() && plain.isEmpty()) continue
            var score = if (synced.isNotEmpty()) 100 else 20
            val dur = obj.optDouble("duration", -1.0)
            if (durationSec > 0L && dur > 0.0) {
                val diff = abs(dur - durationSec)
                if (diff > 15.0) continue
                score -= diff.toInt()
            }
            if (score > bestScore) {
                bestScore = score
                best = obj
            }
        }
        return best?.let(::fromJsonObject)
    }

    private fun fromJsonObject(obj: JSONObject): ParsedLyrics? {
        val synced = obj.optString("syncedLyrics").trim()
        if (synced.isNotEmpty()) return LrcParser.parse(synced, source = "LRCLIB")
        val plain = obj.optString("plainLyrics").trim()
        if (plain.isNotEmpty()) return LrcParser.parse(plain, source = "LRCLIB")
        return null
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
