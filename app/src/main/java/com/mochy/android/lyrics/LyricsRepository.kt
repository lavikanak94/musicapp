package com.mochy.android.lyrics

import android.util.Log
import com.mochy.android.data.MochyDatabase
import com.mochy.android.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Parallel multi-provider lyrics racer matching /home/lavi/Musicapp/src/lyrics/LyricsService.cpp,
 * backed by SQLite lyrics_cache with 30-day hit TTL, 7-day miss TTL, and persistent per-track offset_ms.
 */
object LyricsRepository {
    private const val TAG = "Mochy"
    private const val USER_AGENT = "Mochy-Android/0.3.0 (+https://github.com/realidkroo/Mochy-Music)"
    private const val TIMEOUT_MS = 7_500
    private val memoryCache = mutableMapOf<String, ParsedLyrics>()
    @Volatile
    private var db: MochyDatabase? = null

    fun init(database: MochyDatabase) {
        db = database
    }

    fun getSavedOffset(track: Track): Long = db?.getLyricOffset(cacheKey(track)) ?: 0L

    fun saveOffset(track: Track, offsetMs: Long) {
        db?.saveLyricOffset(cacheKey(track), offsetMs)
    }

    fun clearCacheFor(track: Track) {
        val key = cacheKey(track)
        memoryCache.remove(key)
        db?.deleteLyricsCache(key)
    }

    fun clearAllCache() {
        memoryCache.clear()
        db?.clearAllLyricsCache()
    }

    private data class Candidate(
        val parsed: ParsedLyrics,
        val rawFormat: String,
        val rawPayload: String,
    )

    suspend fun fetchBestLyrics(
        track: Track,
        bypassCache: Boolean = false,
        allowOnline: Boolean = true,
    ): ParsedLyrics? = withContext(Dispatchers.IO) {
        val key = cacheKey(track)
        if (!bypassCache) {
            memoryCache[key]?.let { return@withContext it }
            db?.getLyricsCache(key)?.let { cached ->
                if (!cached.found) {
                    Log.i(TAG, "Lyrics 7-day miss cache hit for \"${track.title}\"")
                    return@withContext null
                }
                if (cached.lyrics != null && cached.lyrics.lines.isNotEmpty()) {
                    memoryCache[key] = cached.lyrics
                    Log.i(TAG, "Lyrics SQLite hit source=\"${cached.lyrics.source}\" lines=${cached.lyrics.lines.size}")
                    return@withContext cached.lyrics
                }
            }
        }
        if (!allowOnline) return@withContext null

        val title = track.title.trim()
        val artist = track.artist.takeIf { it != "Unknown Artist" }?.trim().orEmpty()
        val album = track.album.takeIf { it != "Unknown Album" }?.trim().orEmpty()
        val durSec = (track.durationMs / 1000L).coerceAtLeast(0L)
        if (title.isEmpty()) return@withContext null

        val candidates = coroutineScope {
            listOf(
                async { fetchBetterLyrics(title, artist, album, durSec) },
                async { fetchUnison("https://unison.betterlyrics.org/lyrics", title, artist, album, durSec) },
                async { fetchUnison("https://unison.boidu.dev/lyrics", title, artist, album, durSec) },
                async { fetchLyricsPlus("https://lyricsplus.binimum.org/v2/lyrics/get", title, artist, album, durSec) },
                async { fetchLyricsPlus("https://lyricsplus.prjktla.my.id/v2/lyrics/get", title, artist, album, durSec) },
                async { fetchBiniLyrics(title, artist, album, durSec) },
                async { fetchSimpMusic(track.ytVideoId, title, artist, durSec) },
                async { fetchLrclib(title, artist, album, durSec) },
            ).awaitAll().filterNotNull()
        }

        val best = candidates.maxByOrNull { rankScore(it.parsed) }
        if (best != null) {
            memoryCache[key] = best.parsed
            db?.saveLyricsCache(key, true, best.rawFormat, best.parsed.source, best.rawPayload)
            Log.i(
                TAG,
                "Lyrics winner=\"${best.parsed.source}\" rank=${rankScore(best.parsed)} wordSynced=${best.parsed.isWordSynced} synced=${best.parsed.isSynced} lines=${best.parsed.lines.size} candidates=${candidates.size}",
            )
            best.parsed
        } else {
            db?.saveLyricsCache(key, false, "", "", "")
            Log.i(TAG, "Lyrics not found for \"$title\" (saved 7-day miss cache)")
            null
        }
    }

    fun rankScore(parsed: ParsedLyrics): Int {
        var score = parsed.qualityScore
        if (parsed.lines.any { it.isDuetRight }) score += 250
        if (parsed.lines.any { it.backgroundWords.isNotEmpty() || it.backgroundText.isNotEmpty() }) score += 250
        if (parsed.source.contains("BetterLyrics", ignoreCase = true) || parsed.source.contains("Unison", ignoreCase = true)) {
            score += 120
        }
        return score
    }

    private fun fetchLyricsPlus(base: String, title: String, artist: String, album: String, durSec: Long): Candidate? {
        val q = buildString {
            append("title=").append(enc(title))
            if (artist.isNotEmpty()) append("&artist=").append(enc(artist))
            if (album.isNotEmpty()) append("&album=").append(enc(album))
            if (durSec > 0L) append("&duration=").append(durSec)
        }
        val body = httpGet("$base?$q") ?: return null
        val parsed = LrcParser.parseLyricsPlusJson(body, source = "LyricsPlus")
        return if (parsed.lines.isNotEmpty()) Candidate(parsed, "lyricsplus", body) else null
    }

    private fun fetchBetterLyrics(title: String, artist: String, album: String, durSec: Long): Candidate? {
        if (artist.isEmpty()) return null
        fun buildQ(withDur: Boolean) = buildString {
            append("s=").append(enc(title))
            append("&a=").append(enc(artist))
            if (album.isNotEmpty()) append("&al=").append(enc(album))
            if (withDur && durSec > 0L) append("&d=").append(durSec)
        }
        val q = buildQ(withDur = true)
        val body = httpGet("https://api.betterlyrics.org/getLyrics?$q")
            ?: httpGet("https://api.betterlyrics.org/ttml/getLyrics?$q")
            ?: (if (durSec > 0L) {
                val qNoDur = buildQ(withDur = false)
                httpGet("https://api.betterlyrics.org/getLyrics?$qNoDur")
                    ?: httpGet("https://api.betterlyrics.org/ttml/getLyrics?$qNoDur")
            } else null)
            ?: return null
        val trimmed = body.trim()
        val raw = if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val data = obj.optJSONObject("data")
            (data?.optString("ttml").orEmpty()
                .ifEmpty { data?.optString("lyrics").orEmpty() }
                .ifEmpty { obj.optString("ttml") }
                .ifEmpty { obj.optString("lyrics") })
                .trim()
        } else {
            trimmed
        }
        if (raw.isEmpty() || !raw.contains("<tt", ignoreCase = true)) return null
        val parsed = LrcParser.parseTtml(raw, source = "BetterLyrics • Apple")
        return if (parsed.lines.isNotEmpty()) Candidate(parsed, "raw", raw) else null
    }

    private fun fetchUnison(base: String, title: String, artist: String, album: String, durSec: Long): Candidate? {
        if (artist.isEmpty()) return null
        val q = buildString {
            append("song=").append(enc(title))
            append("&artist=").append(enc(artist))
            if (album.isNotEmpty()) append("&album=").append(enc(album))
            if (durSec > 0L) append("&duration=").append(durSec)
        }
        val body = httpGet("$base?$q") ?: return null
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val data = obj.optJSONObject("data")
        val ttml = (data?.optString("ttml").orEmpty()
            .ifEmpty { data?.optString("lyrics").orEmpty() }
            .ifEmpty { obj.optString("ttml") }
            .ifEmpty { obj.optString("lyrics") })
            .trim()
        if (ttml.isEmpty()) return null
        val parsed = LrcParser.parse(ttml, source = "Unison • Apple")
        return if (parsed.lines.isNotEmpty()) Candidate(parsed, "raw", ttml) else null
    }

    private fun fetchBiniLyrics(title: String, artist: String, album: String, durSec: Long): Candidate? {
        if (artist.isEmpty()) return null
        val q = buildString {
            append("track=").append(enc(title))
            append("&artist=").append(enc(artist))
            if (album.isNotEmpty()) append("&album=").append(enc(album))
            if (durSec > 0L) append("&duration=").append(durSec)
        }
        val body = httpGet("https://lyrics-api.binimum.org/?$q") ?: return null
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ttmlUrl = obj.optString("ttmlUrl").ifEmpty { obj.optString("url") }.trim()
        val xml = if (ttmlUrl.startsWith("http")) httpGet(ttmlUrl)?.trim().orEmpty() else obj.optString("ttml").trim()
        if (xml.isEmpty() || !xml.contains("<tt", ignoreCase = true)) return null
        val parsed = LrcParser.parseTtml(xml, source = "BiniLyrics • Apple")
        return if (parsed.lines.isNotEmpty()) Candidate(parsed, "raw", xml) else null
    }

    private fun fetchSimpMusic(videoId: String, title: String, artist: String, durSec: Long): Candidate? {
        val url = if (videoId.isNotEmpty()) {
            "https://api-lyrics.simpmusic.org/v1/$videoId"
        } else {
            "https://api-lyrics.simpmusic.org/v1/search?q=${enc("$title $artist".trim())}"
        }
        val body = httpGet(url) ?: return null
        val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val d = o.optInt("duration", 0)
            if (durSec > 0L && d > 0 && abs(d - durSec) > 15L) continue
            val rich = o.optString("richSyncLyrics").trim()
            if (rich.isNotEmpty()) {
                val p = LrcParser.parse(rich, source = "SimpMusic")
                if (p.lines.isNotEmpty()) return Candidate(p, "raw", rich)
            }
            val synced = o.optString("syncedLyrics").trim()
            if (synced.isNotEmpty()) {
                val p = LrcParser.parse(synced, source = "SimpMusic")
                if (p.lines.isNotEmpty()) return Candidate(p, "raw", synced)
            }
        }
        return null
    }

    private fun fetchLrclib(title: String, artist: String, album: String, durSec: Long): Candidate? {
        val q = buildString {
            append("track_name=").append(enc(title))
            if (artist.isNotEmpty()) append("&artist_name=").append(enc(artist))
            if (album.isNotEmpty()) append("&album_name=").append(enc(album))
            if (durSec > 0L) append("&duration=").append(durSec)
        }
        httpGet("https://lrclib.net/api/get?$q")?.let { body ->
            val obj = runCatching { JSONObject(body) }.getOrNull()
            if (obj != null) {
                val s = obj.optString("syncedLyrics").trim()
                if (s.isNotEmpty()) return Candidate(LrcParser.parse(s, source = "LRCLIB"), "raw", s)
                val p = obj.optString("plainLyrics").trim()
                if (p.isNotEmpty()) return Candidate(LrcParser.parse(p, source = "LRCLIB"), "raw", p)
            }
        }
        val searchBody = httpGet("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}") ?: return null
        val arr = runCatching { JSONArray(searchBody) }.getOrNull() ?: return null
        var best: JSONObject? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val synced = obj.optString("syncedLyrics").trim()
            val plain = obj.optString("plainLyrics").trim()
            if (synced.isEmpty() && plain.isEmpty()) continue
            var score = if (synced.isNotEmpty()) 100 else 20
            val dur = obj.optDouble("duration", -1.0)
            if (durSec > 0L && dur > 0.0) {
                val diff = abs(dur - durSec)
                if (diff > 15.0) continue
                score -= diff.toInt()
            }
            if (score > bestScore) {
                bestScore = score
                best = obj
            }
        }
        return best?.let {
            val s = it.optString("syncedLyrics").trim()
            if (s.isNotEmpty()) Candidate(LrcParser.parse(s, source = "LRCLIB"), "raw", s)
            else {
                val p = it.optString("plainLyrics").trim()
                Candidate(LrcParser.parse(p, source = "LRCLIB"), "raw", p)
            }
        }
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

    fun cacheKey(track: Track): String =
        "v3|${track.artist.lowercase()}|${track.title.lowercase()}|${track.durationMs / 1000L}"

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
