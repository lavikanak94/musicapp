package com.mochy.android.lyrics

import android.util.Log
import com.mochy.android.data.MochyDatabase
import com.mochy.android.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Collections
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Parallel multi-provider lyrics fetcher backed by SQLite lyrics_cache
 * (30-day hit TTL, 7-day miss TTL, and per-track offset_ms).
 */
object LyricsRepository {
    private const val TAG = "Mochy"
    private const val LYRICS_LOG_TAG = "MochyLyrics"
    private const val USER_AGENT = "Mochy-Android/0.3.7 (+https://github.com/lavikanak94/musicapp)"
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 5_000
    internal const val UNBEATABLE_TTML_SCORE = 4_500
    private val diacriticsRegex = Regex("""\p{Mn}+""")
    private val nonWordRegex = Regex("""[^a-z0-9\s]""")
    private val multiSpaceRegex = Regex("""\s+""")
    internal const val MAX_UNISON_ETAGS = 200

    private data class UnisonEtagEntry(
        val etag: String,
        val cacheKey: String,
    )

    private sealed class HttpGetResult {
        data class Body(val text: String) : HttpGetResult()
        data object NotModified : HttpGetResult()
        data object Failed : HttpGetResult()
    }

    private val memoryCache = ConcurrentHashMap<String, ParsedLyrics>()
    private val unisonEtags: MutableMap<String, UnisonEtagEntry> = Collections.synchronizedMap(
        object : LinkedHashMap<String, UnisonEtagEntry>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, UnisonEtagEntry>?): Boolean =
                size > MAX_UNISON_ETAGS
        },
    )
    @Volatile
    private var simpBackoffUntilMs: Long = 0L
    @Volatile
    private var simpBackoffStepMs: Long = 60_000L
    @Volatile
    private var db: MochyDatabase? = null

    fun init(database: MochyDatabase) {
        db = database
    }

    private fun JSONObject.optNonNullString(key: String): String {
        if (isNull(key)) return ""
        val v = optString(key, "").trim()
        return if (v.equals("null", ignoreCase = true)) "" else v
    }

    private fun cleanQueryTitle(raw: String): String =
        raw.replace(Regex("""\s*[\(\[]\s*(?:feat\.?|ft\.?|official\s+(?:music\s+)?(?:video|audio|lyric\s*video)|lyrics?|audio|hd|4k|visualizer|explicit|clean)\b[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:feat\.?|ft\.?)\s+[^-\(|•]+$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun cleanQueryArtist(raw: String): String =
        raw.split(Regex("""\s*(?:,|&|\bfeat\.?\b|\bft\.?\b|×)\s*""", RegexOption.IGNORE_CASE))
            .firstOrNull()
            .orEmpty()
            .trim()

    internal fun resolveSavedOffset(
        candidates: List<String>,
        lookup: (String) -> Long?,
    ): Long {
        for (k in candidates) {
            if (!k.startsWith("v5|")) continue
            val v = lookup(k)
            if (v != null) return v
        }
        for (k in candidates) {
            if (k.startsWith("v5|")) continue
            val v = lookup(k)
            if (v != null && v != 0L) return v
        }
        return 0L
    }

    internal fun resolveUnisonEtagForRequest(
        storedEtag: String?,
        allowConditional: Boolean,
        hasUsableCachedPayload: Boolean,
    ): String? = if (allowConditional && hasUsableCachedPayload) storedEtag?.takeIf { it.isNotBlank() } else null

    internal fun clearUnisonEtagsForKeys(cacheKeys: Collection<String>) {
        if (cacheKeys.isEmpty()) return
        val keySet = cacheKeys.toSet()
        synchronized(unisonEtags) {
            val it = unisonEtags.entries.iterator()
            while (it.hasNext()) {
                if (it.next().value.cacheKey in keySet) it.remove()
            }
        }
    }

    internal fun putUnisonEtag(url: String, etag: String, cacheKey: String) {
        val clean = etag.trim()
        if (clean.isEmpty()) return
        synchronized(unisonEtags) {
            unisonEtags[url] = UnisonEtagEntry(clean, cacheKey)
        }
    }

    internal fun getUnisonEtag(url: String): String? = synchronized(unisonEtags) {
        unisonEtags[url]?.etag
    }

    internal fun unisonEtagCount(): Int = synchronized(unisonEtags) {
        unisonEtags.size
    }

    fun getSavedOffset(track: Track): Long {
        val database = db ?: return 0L
        return resolveSavedOffset(cacheKeyCandidates(track)) { database.getLyricOffsetOrNull(it) }
    }

    fun saveOffset(track: Track, offsetMs: Long) {
        val database = db ?: return
        val primary = cacheKey(track)
        database.saveLyricOffset(primary, offsetMs)
        for (alt in cacheKeyCandidates(track)) {
            if (alt != primary) {
                database.clearLyricOffsetIfExists(alt)
            }
        }
    }

    fun clearCacheFor(track: Track) {
        val keys = cacheKeyCandidates(track)
        clearUnisonEtagsForKeys(keys)
        for (k in keys) {
            memoryCache.remove(k)
            db?.deleteLyricsCache(k)
        }
    }

    fun clearAllCache() {
        memoryCache.clear()
        synchronized(unisonEtags) { unisonEtags.clear() }
        db?.clearAllLyricsCache()
    }

    /**
     * Pure deterministic gate: only short-circuit lower-tier providers once all TTML providers
     * have finished AND the best TTML candidate mathematically cannot be outranked by any
     * remaining provider (`LyricsPlus` max = 4460, `SimpMusic`/`LRCLIB` max = 3860).
     */
    internal fun canShortCircuitWithWinner(
        bestRank: Int,
        ttmlProvidersRemaining: Int,
    ): Boolean = ttmlProvidersRemaining <= 0 && bestRank >= UNBEATABLE_TTML_SCORE

    /** Pure helper deciding if a track's metadata is safe for background lyrics preload. */
    internal fun lyricsPreloadSkipReason(
        track: Track,
        allowOnline: Boolean,
        hasCachedEntry: Boolean = false,
    ): String? = when {
        !allowOnline -> "offline-setting"
        !track.isOnline -> "not-online"
        cleanQueryTitle(track.title).isBlank() -> "missing-title"
        cleanQueryArtist(track.artist.takeIf { it != "Unknown Artist" }.orEmpty()).isBlank() -> "missing-artist"
        track.durationMs <= 0L -> "missing-duration"
        hasCachedEntry -> "sqlite-hit"
        else -> null
    }

    /** Pure staleness check guarding UI publishing against late responses after track switches. */
    internal fun shouldPublishLyricsResult(
        expectedTrackKey: String,
        activeTrackKey: String,
        expectedGeneration: Long,
        activeGeneration: Long,
    ): Boolean = expectedGeneration == activeGeneration && expectedTrackKey.isNotEmpty() && expectedTrackKey == activeTrackKey

    /** Checks memory + SQLite cache (both usable hits and active 7-day miss markers) without network I/O. */
    fun hasFreshCacheEntry(track: Track): Boolean {
        val key = cacheKey(track)
        val keys = cacheKeyCandidates(track)
        for (k in keys) {
            if (memoryCache[k]?.let(::hasUsableLyrics) == true) return true
        }
        for (k in keys) {
            val cached = db?.getLyricsCache(k) ?: continue
            if (!cached.found && k == key) return true
            if (cached.found && hasUsableLyrics(cached.lyrics)) return true
        }
        return false
    }

    internal fun formatLabel(parsed: ParsedLyrics?): String = when {
        parsed == null || !hasUsableLyrics(parsed) -> "none"
        parsed.formatTag.equals("TTML", ignoreCase = true) -> "ttml"
        parsed.isSynced -> "lrc"
        else -> "plain"
    }

    private data class Candidate(
        val parsed: ParsedLyrics,
        val rawFormat: String,
        val rawPayload: String,
        val isNotModified: Boolean = false,
    )

    private data class ProviderOutcome(
        val name: String,
        val isTtmlTier: Boolean,
        val candidate: Candidate?,
    )

    suspend fun fetchBestLyrics(
        track: Track,
        bypassCache: Boolean = false,
        allowOnline: Boolean = true,
        logSource: String = "active",
    ): ParsedLyrics? = withContext(Dispatchers.IO) {
        val tTotalStart = android.os.SystemClock.elapsedRealtime()
        val key = cacheKey(track)
        val candidatesKeys = cacheKeyCandidates(track)
        if (!bypassCache) {
            for (k in candidatesKeys) {
                memoryCache[k]?.takeIf { hasUsableLyrics(it) }?.let {
                    if (k != key) memoryCache[key] = it
                    val totalMs = android.os.SystemClock.elapsedRealtime() - tTotalStart
                    Log.i(LYRICS_LOG_TAG, "source=$logSource vid=${track.ytVideoId} cacheHit=true tier=mem provider=\"${it.source}\" format=${formatLabel(it)} fetchMs=0 totalMs=$totalMs")
                    return@withContext it
                }
            }
            for (k in candidatesKeys) {
                db?.getLyricsCache(k)?.let { cached ->
                    if (!cached.found) {
                        if (k == key) {
                            val totalMs = android.os.SystemClock.elapsedRealtime() - tTotalStart
                            Log.i(TAG, "Lyrics 7-day miss cache hit for \"${track.title}\"")
                            Log.i(LYRICS_LOG_TAG, "source=$logSource vid=${track.ytVideoId} cacheHit=true tier=sqlite-miss provider=none format=none fetchMs=0 totalMs=$totalMs")
                            return@withContext null
                        }
                    } else if (hasUsableLyrics(cached.lyrics)) {
                        val validLyrics = cached.lyrics!!
                        memoryCache[key] = validLyrics
                        val totalMs = android.os.SystemClock.elapsedRealtime() - tTotalStart
                        Log.i(TAG, "Lyrics SQLite hit key=\"$k\" source=\"${validLyrics.source}\" lines=${validLyrics.lines.size}")
                        Log.i(LYRICS_LOG_TAG, "source=$logSource vid=${track.ytVideoId} cacheHit=true tier=sqlite provider=\"${validLyrics.source}\" format=${formatLabel(validLyrics)} fetchMs=0 totalMs=$totalMs")
                        return@withContext validLyrics
                    }
                }
            }
        }
        if (!allowOnline) {
            val totalMs = android.os.SystemClock.elapsedRealtime() - tTotalStart
            Log.i(LYRICS_LOG_TAG, "source=$logSource vid=${track.ytVideoId} cacheHit=false provider=none format=none fetchMs=0 totalMs=$totalMs preloadSkippedReason=offline-setting")
            return@withContext null
        }

        val title = cleanQueryTitle(track.title).ifEmpty { track.title.trim() }
        val artist = cleanQueryArtist(track.artist.takeIf { it != "Unknown Artist" }.orEmpty())
            .ifEmpty { track.artist.takeIf { it != "Unknown Artist" }?.trim().orEmpty() }
        val album = cleanQueryTitle(track.album.takeIf { it != "Unknown Album" }.orEmpty())
            .ifEmpty { track.album.takeIf { it != "Unknown Album" }?.trim().orEmpty() }
        val durSec = (track.durationMs / 1000L).coerceAtLeast(0L)
        if (title.isEmpty()) return@withContext null

        val tFetchStart = android.os.SystemClock.elapsedRealtime()
        var earlyCancelled = false
        val collected = mutableListOf<Candidate>()
        coroutineScope {
            val cachedUnisonFallback = if (!bypassCache) {
                candidatesKeys.firstNotNullOfOrNull { k -> memoryCache[k]?.takeIf { hasUsableLyrics(it) } }
            } else null
            // Query all 6 providers concurrently; mathematically short-circuit lower-tier providers
            // ONLY once every TTML provider has returned and an unbeatable TTML winner (>= 4500) is secured.
            val results = Channel<ProviderOutcome>(capacity = 6)
            val jobs = listOf(
                launch {
                    val c = fetchUnison("https://unison.betterlyrics.org/lyrics", title, artist, album, durSec, key, !bypassCache, cachedUnisonFallback)
                        ?: fetchUnison("https://unison.boidu.dev/lyrics", title, artist, album, durSec, key, !bypassCache, cachedUnisonFallback)
                    results.trySend(ProviderOutcome("Unison", isTtmlTier = true, candidate = c))
                },
                launch {
                    val c = fetchBetterLyrics(title, artist, album, durSec)
                    results.trySend(ProviderOutcome("BetterLyrics", isTtmlTier = true, candidate = c))
                },
                launch {
                    val c = fetchBiniLyrics(title, artist, album, durSec)
                    results.trySend(ProviderOutcome("BiniLyrics", isTtmlTier = true, candidate = c))
                },
                launch {
                    val c = fetchLyricsPlus("https://lyricsplus.binimum.org/v2/lyrics/get", title, artist, album, durSec)
                        ?: fetchLyricsPlus("https://lyricsplus.prjktla.my.id/v2/lyrics/get", title, artist, album, durSec)
                    results.trySend(ProviderOutcome("LyricsPlus", isTtmlTier = false, candidate = c))
                },
                launch {
                    val c = fetchSimpMusic(track.ytVideoId, title, artist, durSec)
                    results.trySend(ProviderOutcome("SimpMusic", isTtmlTier = false, candidate = c))
                },
                launch {
                    val c = fetchLrclib(title, artist, album, durSec)
                    results.trySend(ProviderOutcome("LRCLIB", isTtmlTier = false, candidate = c))
                },
            )
            var ttmlRemaining = 3
            var bestRank = 0
            try {
                repeat(jobs.size) {
                    val outcome = results.receive()
                    if (outcome.isTtmlTier) ttmlRemaining--
                    outcome.candidate?.let { cand ->
                        collected += cand
                        val r = rankScore(cand.parsed)
                        if (r > bestRank) bestRank = r
                    }
                    if (canShortCircuitWithWinner(bestRank, ttmlRemaining) && it < jobs.lastIndex) {
                        earlyCancelled = true
                        jobs.forEach { j -> j.cancel() }
                        return@coroutineScope
                    }
                }
            } finally {
                results.close()
            }
        }
        val fetchMs = android.os.SystemClock.elapsedRealtime() - tFetchStart
        val totalMs = android.os.SystemClock.elapsedRealtime() - tTotalStart

        val best = collected.maxByOrNull { rankScore(it.parsed) }
        if (best != null) {
            memoryCache[key] = best.parsed
            if (!best.isNotModified) {
                db?.saveLyricsCache(
                    cacheKey = key,
                    found = true,
                    rawFormat = best.rawFormat,
                    source = best.parsed.source,
                    rawPayload = best.rawPayload,
                    curator = best.parsed.curator,
                    unisonSongId = best.parsed.unisonSongId,
                    unisonCuratorId = best.parsed.unisonCuratorId,
                )
            }
            Log.i(
                TAG,
                "[lyrics] winner=\"${best.parsed.source}\" trackKey=\"$key\" rank=${rankScore(best.parsed)} wordSynced=${best.parsed.isWordSynced} synced=${best.parsed.isSynced} lines=${best.parsed.lines.size} writers=${best.parsed.songWriters.size} notModified=${best.isNotModified} hash=${best.rawPayload.hashCode()} candidates=${collected.size} earlyExit=$earlyCancelled",
            )
            Log.i(
                LYRICS_LOG_TAG,
                "source=$logSource vid=${track.ytVideoId} cacheHit=false provider=\"${best.parsed.source}\" format=${formatLabel(best.parsed)} rank=${rankScore(best.parsed)} earlyExit=$earlyCancelled fetchMs=$fetchMs totalMs=$totalMs",
            )
            best.parsed
        } else {
            db?.saveLyricsCache(key, false, "", "", "")
            Log.i(TAG, "[lyrics] not_found title=\"$title\" trackKey=\"$key\" (saved 7-day miss cache)")
            Log.i(
                LYRICS_LOG_TAG,
                "source=$logSource vid=${track.ytVideoId} cacheHit=false provider=none format=none earlyExit=false fetchMs=$fetchMs totalMs=$totalMs",
            )
            null
        }
    }

    fun rankScore(parsed: ParsedLyrics): Int {
        if (!hasUsableLyrics(parsed)) return 0
        if (!parsed.isSynced) return 100
        if (!parsed.isWordSynced) {
            var s = 600
            if (parsed.lines.any { it.backgroundText.isNotEmpty() || it.isBackground }) s += 80
            if (parsed.lines.any { it.isDuetRight }) s += 40
            return s
        }
        val isTtml = parsed.formatTag == "TTML"
        val isLp = parsed.source.contains("LyricsPlus", ignoreCase = true) || parsed.formatTag == "Word"
        val hasBg = parsed.lines.any { it.backgroundWords.isNotEmpty() || it.backgroundText.isNotEmpty() || it.isBackground }
        var score = when {
            isTtml && hasBg -> 4500
            isTtml -> 4000
            isLp -> 3800
            else -> 3200
        }
        if (hasBg && !isTtml) score += 280
        if (parsed.lines.any { it.isDuetRight }) score += 260
        if (parsed.songWriters.isNotEmpty()) score += 120
        if (parsed.isOfficialTtml) score += 450
        if (parsed.source.contains("Unison", ignoreCase = true)) {
            score += 220
            if (parsed.curator.isNotEmpty() || parsed.unisonSongId.isNotEmpty()) score += 40
        } else if (parsed.source.contains("BetterLyrics", ignoreCase = true)) {
            score += 180
        }
        return score
    }

    private suspend fun fetchLyricsPlus(base: String, title: String, artist: String, album: String, durSec: Long): Candidate? {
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

    private suspend fun fetchBetterLyrics(title: String, artist: String, album: String, durSec: Long): Candidate? {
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
            (data?.optNonNullString("ttml").orEmpty()
                .ifEmpty { data?.optNonNullString("lyrics").orEmpty() }
                .ifEmpty { obj.optNonNullString("ttml") }
                .ifEmpty { obj.optNonNullString("lyrics") })
        } else {
            trimmed
        }
        if (raw.isEmpty() || !raw.contains("<tt", ignoreCase = true)) return null
        val parsed = LrcParser.parseTtml(raw, source = "BetterLyrics • Apple")
        return if (hasUsableLyrics(parsed)) Candidate(parsed, "raw", raw) else null
    }

    private suspend fun fetchUnison(
        base: String,
        title: String,
        artist: String,
        album: String,
        durSec: Long,
        cacheKey: String,
        allowConditional304: Boolean,
        cachedFallback: ParsedLyrics?,
    ): Candidate? {
        if (artist.isEmpty()) return null
        val q = buildString {
            append("song=").append(enc(title))
            append("&artist=").append(enc(artist))
            if (album.isNotEmpty()) append("&album=").append(enc(album))
            if (durSec > 0L) append("&duration=").append(durSec)
        }
        val url = "$base?$q"
        val conditionalEtag = resolveUnisonEtagForRequest(
            storedEtag = getUnisonEtag(url),
            allowConditional = allowConditional304,
            hasUsableCachedPayload = cachedFallback != null && cachedFallback.lines.isNotEmpty(),
        )
        val body = when (val res = httpGetWithResult(url, ifNoneMatch = conditionalEtag, etagCacheKey = cacheKey)) {
            is HttpGetResult.Body -> res.text
            HttpGetResult.NotModified -> {
                if (cachedFallback != null && cachedFallback.lines.isNotEmpty()) {
                    return Candidate(cachedFallback, "raw", "", isNotModified = true)
                }
                return null
            }
            HttpGetResult.Failed -> return null
        }
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (obj.has("success") && !obj.optBoolean("success", true)) return null
        val data = obj.optJSONObject("data") ?: obj
        val ttml = data.optNonNullString("ttml")
            .ifEmpty { data.optNonNullString("lyrics") }
            .ifEmpty { obj.optNonNullString("ttml") }
            .ifEmpty { obj.optNonNullString("lyrics") }
        if (ttml.isEmpty()) return null
        val sub = data.optJSONObject("submitter")
        val curatorName = sub?.optNonNullString("displayName").orEmpty()
            .ifEmpty { sub?.optNonNullString("username").orEmpty() }
            .ifEmpty { data.optNonNullString("curator") }
        val curatorId = sub?.optNonNullString("keyId").orEmpty()
            .ifEmpty { sub?.optNonNullString("username").orEmpty() }
            .ifEmpty { curatorName }
        val songId = data.opt("id")?.toString()?.takeIf { it.isNotEmpty() && it != "null" }.orEmpty()
        val syncType = data.optNonNullString("syncType").lowercase()
        val fmt = data.optNonNullString("format").lowercase()
        val parsedBase = when {
            fmt == "ttml" || ttml.startsWith("<tt", ignoreCase = true) -> LrcParser.parseTtml(ttml, source = "Unison")
            syncType == "plain" || fmt == "plain" -> LrcParser.parse(ttml, source = "Unison").let {
                if (it.isSynced) it else it.copy(isSynced = false, isWordSynced = false, formatTag = "Text")
            }
            else -> LrcParser.parse(ttml, source = "Unison")
        }
        val parsed = parsedBase.copy(
            curator = curatorName,
            unisonSongId = songId,
            unisonCuratorId = curatorId,
        )
        return if (hasUsableLyrics(parsed)) Candidate(parsed, "raw", ttml) else null
    }

    private suspend fun fetchBiniLyrics(title: String, artist: String, album: String, durSec: Long): Candidate? {
        if (artist.isEmpty()) return null
        val q = buildString {
            append("track=").append(enc(title))
            append("&artist=").append(enc(artist))
            if (album.isNotEmpty()) append("&album=").append(enc(album))
            if (durSec > 0L) append("&duration=").append(durSec)
        }
        val body = httpGet("https://lyrics-api.binimum.org/?$q") ?: return null
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val results = obj.optJSONArray("results")
        var ttmlUrl = ""
        if (results != null) {
            for (i in 0 until results.length()) {
                val u = results.optJSONObject(i)?.optNonNullString("lyricsUrl").orEmpty()
                if (u.startsWith("https://")) {
                    ttmlUrl = u
                    break
                }
            }
        }
        if (ttmlUrl.isEmpty()) ttmlUrl = obj.optNonNullString("ttmlUrl").ifEmpty { obj.optNonNullString("url") }
        val xml = if (ttmlUrl.startsWith("http")) httpGet(ttmlUrl)?.trim().orEmpty() else obj.optNonNullString("ttml")
        if (xml.isEmpty() || !xml.contains("<tt", ignoreCase = true)) return null
        val parsed = LrcParser.parseTtml(xml, source = "BiniLyrics • Apple")
        return if (hasUsableLyrics(parsed)) Candidate(parsed, "raw", xml) else null
    }

    private suspend fun fetchSimpMusic(videoId: String, title: String, artist: String, durSec: Long): Candidate? {
        if (System.currentTimeMillis() < simpBackoffUntilMs) return null
        val url = if (videoId.isNotEmpty()) {
            "https://api-lyrics.simpmusic.org/v1/$videoId"
        } else {
            "https://api-lyrics.simpmusic.org/v1/search?q=${enc("$title $artist".trim())}"
        }
        val body = httpGet(url, isSimpMusic = true) ?: return null
        val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val d = o.optInt("duration", 0)
            if (durSec > 0L && d > 0 && abs(d - durSec) > 15L) continue
            val rich = o.optNonNullString("richSyncLyrics")
            if (rich.isNotEmpty()) {
                val p = LrcParser.parse(rich, source = "SimpMusic")
                if (hasUsableLyrics(p)) return Candidate(p, "raw", rich)
            }
            val synced = o.optNonNullString("syncedLyrics")
            if (synced.isNotEmpty()) {
                val p = LrcParser.parse(synced, source = "SimpMusic")
                if (hasUsableLyrics(p)) return Candidate(p, "raw", synced)
            }
        }
        return null
    }

    private suspend fun fetchLrclib(title: String, artist: String, album: String, durSec: Long): Candidate? {
        val q = buildString {
            append("track_name=").append(enc(title))
            if (artist.isNotEmpty()) append("&artist_name=").append(enc(artist))
            if (album.isNotEmpty()) append("&album_name=").append(enc(album))
            if (durSec > 0L) append("&duration=").append(durSec)
        }
        httpGet("https://lrclib.net/api/get?$q")?.let { body ->
            val obj = runCatching { JSONObject(body) }.getOrNull()
            if (obj != null && !obj.optBoolean("instrumental", false)) {
                val s = obj.optNonNullString("syncedLyrics")
                if (s.isNotEmpty()) {
                    val p = LrcParser.parse(s, source = "LRCLIB")
                    if (hasUsableLyrics(p)) return Candidate(p, "raw", s)
                }
                val plain = obj.optNonNullString("plainLyrics")
                if (plain.isNotEmpty()) {
                    val p = LrcParser.parse(plain, source = "LRCLIB")
                    if (hasUsableLyrics(p)) return Candidate(p, "raw", plain)
                }
            }
        }
        val searchBody = httpGet("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}") ?: return null
        val arr = runCatching { JSONArray(searchBody) }.getOrNull() ?: return null
        var best: JSONObject? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optBoolean("instrumental", false)) continue
            val synced = obj.optNonNullString("syncedLyrics")
            val plain = obj.optNonNullString("plainLyrics")
            if (synced.isEmpty() && plain.isEmpty()) continue
            val candTitle = obj.optNonNullString("trackName").ifEmpty { obj.optNonNullString("name") }
            val candArtist = obj.optNonNullString("artistName")
            if (!isLrclibCandidateMatch(title, artist, candTitle, candArtist)) continue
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
            val s = it.optNonNullString("syncedLyrics")
            if (s.isNotEmpty()) {
                val p = LrcParser.parse(s, source = "LRCLIB")
                if (hasUsableLyrics(p)) Candidate(p, "raw", s) else null
            } else {
                val plain = it.optNonNullString("plainLyrics")
                if (plain.isNotEmpty()) {
                    val p = LrcParser.parse(plain, source = "LRCLIB")
                    if (hasUsableLyrics(p)) Candidate(p, "raw", plain) else null
                } else null
            }
        }
    }

    internal fun isCloudflareChallenge(body: String): Boolean {
        val head = body.take(512).lowercase(Locale.US)
        if (!head.contains("<html") && !head.contains("<!doctype html")) return false
        return head.contains("cf-challenge") ||
            head.contains("just a moment") ||
            head.contains("attention required") ||
            head.contains("cloudflare")
    }

    private suspend fun httpGet(
        urlStr: String,
        isSimpMusic: Boolean = false,
    ): String? = when (val res = httpGetWithResult(urlStr, isSimpMusic = isSimpMusic)) {
        is HttpGetResult.Body -> res.text
        HttpGetResult.NotModified, HttpGetResult.Failed -> null
    }

    private suspend fun httpGetWithResult(
        urlStr: String,
        ifNoneMatch: String? = null,
        etagCacheKey: String? = null,
        isSimpMusic: Boolean = false,
    ): HttpGetResult {
        val job = currentCoroutineContext().job
        var conn: HttpURLConnection? = null
        val cancelHandle = job.invokeOnCompletion { cause ->
            if (cause != null) runCatching { conn?.disconnect() }
        }
        return try {
            currentCoroutineContext().ensureActive()
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                if (!ifNoneMatch.isNullOrBlank()) {
                    setRequestProperty("If-None-Match", ifNoneMatch)
                }
            }
            val code = conn.responseCode
            if (isSimpMusic) {
                if (code == 429 || code in 500..599) {
                    simpBackoffUntilMs = System.currentTimeMillis() + simpBackoffStepMs
                    simpBackoffStepMs = (simpBackoffStepMs * 2L).coerceAtMost(10 * 60_000L)
                    Log.w(TAG, "[lyrics] SimpMusic backoff ${simpBackoffStepMs / 1000L}s (http=$code)")
                    return HttpGetResult.Failed
                } else if (code in 200..299) {
                    simpBackoffStepMs = 60_000L
                    simpBackoffUntilMs = 0L
                }
            }
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return HttpGetResult.NotModified
            if (code !in 200..299) return HttpGetResult.Failed
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (isCloudflareChallenge(text)) {
                Log.w(TAG, "[lyrics] rejected Cloudflare HTML challenge from $urlStr")
                return HttpGetResult.Failed
            }
            etagCacheKey?.let { key ->
                conn.getHeaderField("ETag")?.let { putUnisonEtag(urlStr, it, key) }
            }
            HttpGetResult.Body(text)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            HttpGetResult.Failed
        } finally {
            cancelHandle.dispose()
            conn?.disconnect()
        }
    }

    internal fun foldDiacritics(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKD)
            .replace(diacriticsRegex, "")
            .lowercase(Locale.US)
            .trim()

    private fun normalizeSimilarityText(raw: String): String =
        foldDiacritics(raw)
            .replace("&", " and ")
            .replace(nonWordRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()

    private fun tokenOverlap(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length >= 4 && b.length >= 4 && (a.contains(b) || b.contains(a))) return 0.85
        val ta = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val tb = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val common = ta.count { it in tb }
        return common.toDouble() / minOf(ta.size, tb.size).toDouble()
    }

    internal fun isLrclibCandidateMatch(
        targetTitle: String,
        targetArtist: String,
        candTitle: String,
        candArtist: String,
    ): Boolean {
        val ntTarget = normalizeSimilarityText(cleanQueryTitle(targetTitle))
        val ntCand = normalizeSimilarityText(cleanQueryTitle(candTitle))
        if (ntTarget.isEmpty() || ntCand.isEmpty()) return false
        if (tokenOverlap(ntTarget, ntCand) < 0.7) return false
        val naTarget = normalizeSimilarityText(cleanQueryArtist(targetArtist))
        if (naTarget.isNotEmpty()) {
            val naCand = normalizeSimilarityText(cleanQueryArtist(candArtist))
            if (naCand.isEmpty() || tokenOverlap(naTarget, naCand) < 0.7) return false
        }
        return true
    }

    fun legacyCacheKey(track: Track): String =
        "v4|${cleanQueryArtist(track.artist.takeIf { it != "Unknown Artist" }.orEmpty()).lowercase(Locale.US)}|${cleanQueryTitle(track.title).lowercase(Locale.US)}|${track.durationMs / 1000L}"

    fun cacheKey(track: Track): String {
        val normArtist = foldDiacritics(cleanQueryArtist(track.artist.takeIf { it != "Unknown Artist" }.orEmpty()))
        val normTitle = foldDiacritics(cleanQueryTitle(track.title))
        return "v5|$normArtist|$normTitle|${track.durationMs / 1000L}"
    }

    fun cacheKeyCandidates(track: Track): List<String> {
        val normArtist = foldDiacritics(cleanQueryArtist(track.artist.takeIf { it != "Unknown Artist" }.orEmpty()))
        val normTitle = foldDiacritics(cleanQueryTitle(track.title))
        val durSec = (track.durationMs / 1000L).coerceAtLeast(0L)
        val keys = linkedSetOf("v5|$normArtist|$normTitle|$durSec")
        if (durSec > 0L) {
            keys += "v5|$normArtist|$normTitle|${durSec - 1L}"
            keys += "v5|$normArtist|$normTitle|${durSec + 1L}"
        }
        val unfoldedArtist = cleanQueryArtist(track.artist.takeIf { it != "Unknown Artist" }.orEmpty()).lowercase(Locale.US)
        val unfoldedTitle = cleanQueryTitle(track.title).lowercase(Locale.US)
        keys += "v5|$unfoldedArtist|$unfoldedTitle|$durSec"
        keys += "v4|$unfoldedArtist|$unfoldedTitle|$durSec"
        return keys.toList()
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
