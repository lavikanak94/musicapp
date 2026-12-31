package com.mochy.android.lossless

import android.util.Log
import com.mochy.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Self-hosted OpenSubsonic (Navidrome / Subsonic) lossless audio client.
 *
 * Security & protocol rules:
 * - Supports `apiKey` OR `u`+`t`+`s` auth mutually exclusively (never mixed -> avoids error 43).
 * - Never auto-retries on error `40` or `44` (respects server IP rate-limiting).
 * - Uses constant `c=MochyAndroid` and sends `User-Agent: MochyAndroid/<versionName>`.
 * - Streams with `format=raw` and omits `maxBitRate`.
 * - Redacts all credential query parameters from logs and error strings.
 */
class OpenSubsonicSource(
    private val configProvider: () -> OpenSubsonicConfig,
    private val appVersion: String = BuildConfig.VERSION_NAME,
    private val httpGet: (url: String, userAgent: String) -> Pair<Int, String> = ::defaultHttpGet,
) : LosslessAudioSource {
    override val kind: LosslessSourceKind = LosslessSourceKind.OPENSUBSONIC
    override val displayName: String = "OpenSubsonic Server"

    val userAgent: String
        get() = "$CLIENT_ID/$appVersion"

    suspend fun testConnection(overrideConfig: OpenSubsonicConfig? = null): LosslessServerStatus =
        withContext(Dispatchers.IO) {
            val cfg = overrideConfig ?: configProvider()
            if (cfg.serverUrl.isBlank()) {
                return@withContext LosslessServerStatus(false, "Enter a server URL.")
            }
            if (!LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) {
                return@withContext LosslessServerStatus(
                    false,
                    "HTTPS required (or enable 'Allow insecure HTTP' for LAN/VPN only).",
                )
            }
            if (!cfg.isConfigured) {
                return@withContext LosslessServerStatus(false, "Enter required credentials.")
            }

            val pingUrl = buildRequestUrl(cfg, "ping") ?: return@withContext LosslessServerStatus(
                false,
                "Invalid server URL or credentials.",
            )
            val (pingCode, pingBody) = httpGet(pingUrl, userAgent)
            if (pingCode !in 200..299) {
                return@withContext LosslessServerStatus(
                    false,
                    "HTTP $pingCode from server.",
                )
            }
            val pingRoot = parseSubsonicResponse(pingBody)
                ?: return@withContext LosslessServerStatus(false, "Unexpected response from server.")
            val pingErr = extractError(pingRoot)
            if (pingErr != null) {
                return@withContext LosslessServerStatus(
                    ok = false,
                    message = pingErr.second,
                    errorCode = pingErr.first,
                )
            }
            val serverVer = pingRoot.optString("serverVersion", pingRoot.optString("version"))
            val exts = mutableListOf<String>()
            val extUrl = buildRequestUrl(cfg, "getOpenSubsonicExtensions")
            if (extUrl != null) {
                val (extCode, extBody) = httpGet(extUrl, userAgent)
                if (extCode in 200..299) {
                    val extRoot = parseSubsonicResponse(extBody)
                    val arr = extRoot?.optJSONArray("openSubsonicExtensions")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let(exts::add)
                        }
                    }
                }
            }
            var verifiedUser = cfg.username
            if (cfg.authMode == OpenSubsonicAuthMode.API_KEY) {
                val tiUrl = buildRequestUrl(cfg, "tokenInfo")
                if (tiUrl != null) {
                    val (tiCode, tiBody) = httpGet(tiUrl, userAgent)
                    if (tiCode in 200..299) {
                        val tiRoot = parseSubsonicResponse(tiBody)
                        val tiObj = tiRoot?.optJSONObject("tokenInfo")
                        val found = tiObj?.optString("username").orEmpty()
                        if (found.isNotBlank()) verifiedUser = found
                    }
                }
            }
            val msg = buildString {
                append("Connected")
                if (serverVer.isNotBlank()) append(" • v$serverVer")
                if (verifiedUser.isNotBlank()) append(" • $verifiedUser")
            }
            LosslessServerStatus(
                ok = true,
                message = msg,
                serverVersion = serverVer,
                username = verifiedUser,
                extensions = exts,
            )
        }

    override suspend fun search(query: String, limit: Int): List<LosslessTrack> =
        withContext(Dispatchers.IO) {
            val cfg = configProvider()
            if (!cfg.isConfigured || !LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) {
                return@withContext emptyList()
            }
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            val url = buildRequestUrl(
                cfg,
                "search3",
                mapOf(
                    "query" to trimmed,
                    "songCount" to limit.coerceIn(1, 50).toString(),
                    "albumCount" to "0",
                    "artistCount" to "0",
                ),
            ) ?: return@withContext emptyList()
            val (code, body) = httpGet(url, userAgent)
            if (code !in 200..299) {
                Log.w("MochyLossless", "subsonic search3 http=$code url=${redactSecrets(url)}")
                return@withContext emptyList()
            }
            val resp = parseSubsonicResponse(body) ?: return@withContext emptyList()
            val err = extractError(resp)
            if (err != null) {
                if (err.first != 70) {
                    Log.w("MochyLossless", "subsonic search3 err=${err.first} msg=${redactSecrets(err.second)}")
                }
                return@withContext emptyList()
            }
            parseSearch3Songs(resp, cfg)
        }

    suspend fun getArtists(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        if (!cfg.isConfigured || !LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) {
            return@withContext emptyList()
        }
        val url = buildRequestUrl(cfg, "getArtists") ?: return@withContext emptyList()
        val (code, body) = httpGet(url, userAgent)
        if (code !in 200..299) return@withContext emptyList()
        val resp = parseSubsonicResponse(body) ?: return@withContext emptyList()
        if (extractError(resp) != null) return@withContext emptyList()
        val out = mutableListOf<Pair<String, String>>()
        val indexes = resp.optJSONObject("artists")?.optJSONArray("index") ?: return@withContext out
        for (i in 0 until indexes.length()) {
            val artists = indexes.optJSONObject(i)?.optJSONArray("artist") ?: continue
            for (j in 0 until artists.length()) {
                val a = artists.optJSONObject(j) ?: continue
                val id = a.optString("id")
                val name = a.optString("name")
                if (id.isNotBlank() && name.isNotBlank()) out += id to name
            }
        }
        out
    }

    suspend fun getAlbumSongs(albumId: String): List<LosslessTrack> = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        if (albumId.isBlank() || !cfg.isConfigured || !LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) {
            return@withContext emptyList()
        }
        val url = buildRequestUrl(cfg, "getAlbum", mapOf("id" to albumId)) ?: return@withContext emptyList()
        val (code, body) = httpGet(url, userAgent)
        if (code !in 200..299) return@withContext emptyList()
        val resp = parseSubsonicResponse(body) ?: return@withContext emptyList()
        if (extractError(resp) != null) return@withContext emptyList()
        val songs = resp.optJSONObject("album")?.optJSONArray("song") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until songs.length()) {
                songs.optJSONObject(i)?.let { child ->
                    parseChildTrack(child, cfg)?.let(::add)
                }
            }
        }
    }

    override suspend fun resolveStream(track: LosslessTrack): LosslessStream? {
        val cfg = configProvider()
        if (!cfg.isConfigured || !LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) {
            return null
        }
        val streamUrl = buildStreamUrl(cfg, track.sourceId) ?: return null
        return LosslessStream(
            url = streamUrl,
            mimeType = track.mimeType.ifBlank { "audio/flac" },
            bitDepth = track.bitDepth,
            sampleRateHz = track.sampleRateHz,
            channelCount = track.channelCount,
            bitrateBps = track.bitrateBps,
            durationMs = track.durationMs,
            sourceKind = LosslessSourceKind.OPENSUBSONIC,
            sourceId = track.sourceId,
        )
    }

    override suspend fun getLyrics(track: LosslessTrack): LosslessLyrics? = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        if (!cfg.isConfigured || !LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) {
            return@withContext null
        }
        val url = buildRequestUrl(cfg, "getLyricsBySongId", mapOf("id" to track.sourceId))
            ?: return@withContext null
        val (code, body) = httpGet(url, userAgent)
        if (code !in 200..299) return@withContext null
        val resp = parseSubsonicResponse(body) ?: return@withContext null
        if (extractError(resp) != null) return@withContext null
        val list = resp.optJSONObject("lyricsList")?.optJSONArray("structuredLyrics") ?: return@withContext null
        if (list.length() == 0) return@withContext null
        val first = list.optJSONObject(0) ?: return@withContext null
        val synced = first.optBoolean("synced", false)
        val lines = first.optJSONArray("line") ?: return@withContext null
        val lrcSb = StringBuilder()
        val plainSb = StringBuilder()
        for (i in 0 until lines.length()) {
            val l = lines.optJSONObject(i) ?: continue
            val value = l.optString("value")
            if (value.isBlank()) continue
            plainSb.appendLine(value)
            if (synced && l.has("start")) {
                val ms = l.optLong("start", 0L).coerceAtLeast(0L)
                val min = ms / 60_000L
                val sec = (ms % 60_000L) / 1000L
                val cs = (ms % 1000L) / 10L
                lrcSb.appendLine(String.format(Locale.US, "[%02d:%02d.%02d]%s", min, sec, cs, value))
            }
        }
        if (lrcSb.isEmpty() && plainSb.isEmpty()) null
        else LosslessLyrics(
            plainText = plainSb.toString().trim(),
            syncedLrc = lrcSb.toString().trim(),
            provider = "OpenSubsonic",
        )
    }

    suspend fun scrobble(songId: String, submission: Boolean) = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        if (songId.isBlank() || !cfg.isConfigured || !LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) {
            return@withContext
        }
        val url = buildRequestUrl(
            cfg,
            "scrobble",
            mapOf(
                "id" to songId,
                "submission" to submission.toString(),
                "time" to System.currentTimeMillis().toString(),
            ),
        ) ?: return@withContext
        runCatching { httpGet(url, userAgent) }
    }

    companion object {
        const val CLIENT_ID = "MochyAndroid"
        const val API_VERSION = "1.16.1"
        private val SECRET_QUERY_REGEX = Regex("""([?&](?:apiKey|t|p|s)=)[^&]*""", RegexOption.IGNORE_CASE)
        private val random = SecureRandom()

        /** Error codes 40/44 trigger rate limiting after 5 tries in 20s; 43 is mixed auth; 70 is empty data. */
        fun shouldRetrySubsonicError(errorCode: Int): Boolean =
            errorCode !in setOf(40, 43, 44, 70)

        /** Strips `apiKey`, `t`, `p`, and `s` query parameter values before logging or displaying. */
        fun redactSecrets(input: String): String =
            SECRET_QUERY_REGEX.replace(input) { m -> "${m.groupValues[1]}REDACTED" }

        fun generateSalt(bytesLen: Int = 8): String {
            val bytes = ByteArray(bytesLen.coerceIn(6, 16))
            random.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun md5Hex(input: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        /**
         * Builds an OpenSubsonic REST URL guaranteeing strictly mutually exclusive auth:
         * - `API_KEY`: includes `apiKey` ONLY (never `u`, `p`, `t`, or `s`).
         * - `TOKEN_SALT`: includes `u`, `t`, `s` ONLY (never `apiKey` or `p`).
         */
        fun buildRequestUrl(
            cfg: OpenSubsonicConfig,
            endpoint: String,
            extraParams: Map<String, String> = emptyMap(),
            saltOverride: String? = null,
        ): String? {
            if (!LosslessSettingsStore.isServerUrlAllowed(cfg.serverUrl, cfg.allowInsecureHttp)) return null
            val base = LosslessSettingsStore.normalizeServerUrl(cfg.serverUrl)
            val params = linkedMapOf(
                "v" to API_VERSION,
                "c" to CLIENT_ID,
                "f" to "json",
            )
            when (cfg.authMode) {
                OpenSubsonicAuthMode.API_KEY -> {
                    val key = cfg.apiKey.trim()
                    if (key.isEmpty()) return null
                    params["apiKey"] = key
                }
                OpenSubsonicAuthMode.TOKEN_SALT -> {
                    val user = cfg.username.trim()
                    if (user.isEmpty() || cfg.secret.isEmpty()) return null
                    val salt = saltOverride?.takeIf { it.isNotEmpty() } ?: generateSalt()
                    params["u"] = user
                    params["t"] = md5Hex(cfg.secret + salt)
                    params["s"] = salt
                }
            }
            for ((k, v) in extraParams) {
                // Never allow callers to inject conflicting auth params or maxBitRate on raw streams.
                if (k == "apiKey" || k == "u" || k == "p" || k == "t" || k == "s") continue
                params[k] = v
            }
            val qs = params.entries.joinToString("&") { (k, v) ->
                "${encodeQuery(k)}=${encodeQuery(v)}"
            }
            return "$base/rest/$endpoint?$qs"
        }

        /** Builds `/rest/stream?id=<id>&format=raw` without `maxBitRate` so server never transcodes. */
        fun buildStreamUrl(cfg: OpenSubsonicConfig, songId: String, saltOverride: String? = null): String? {
            if (songId.isBlank()) return null
            return buildRequestUrl(
                cfg = cfg,
                endpoint = "stream",
                extraParams = mapOf("id" to songId, "format" to "raw"),
                saltOverride = saltOverride,
            )
        }

        /** Builds `/rest/getCoverArt?id=<coverArt>` skipping blank IDs. */
        fun buildCoverArtUrl(cfg: OpenSubsonicConfig, coverArtId: String, saltOverride: String? = null): String? {
            if (coverArtId.isBlank()) return null
            return buildRequestUrl(
                cfg = cfg,
                endpoint = "getCoverArt",
                extraParams = mapOf("id" to coverArtId),
                saltOverride = saltOverride,
            )
        }

        internal fun parseSubsonicResponse(jsonBody: String): JSONObject? =
            runCatching { JSONObject(jsonBody).optJSONObject("subsonic-response") }.getOrNull()

        internal fun extractError(resp: JSONObject): Pair<Int, String>? {
            if (resp.optString("status") == "ok") return null
            val err = resp.optJSONObject("error") ?: return -1 to "Server returned failed status."
            val code = err.optInt("code", -1)
            val msg = redactSecrets(err.optString("message").ifBlank { "Server error $code." })
            return code to msg
        }

        internal fun parseSearch3Songs(resp: JSONObject, cfg: OpenSubsonicConfig): List<LosslessTrack> {
            val arr = resp.optJSONObject("searchResult3")?.optJSONArray("song") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { child ->
                        parseChildTrack(child, cfg)?.let(::add)
                    }
                }
            }
        }

        internal fun parseChildTrack(child: JSONObject, cfg: OpenSubsonicConfig): LosslessTrack? {
            val id = child.optString("id")
            val title = child.optString("title")
            if (id.isBlank() || title.isBlank()) return null
            val coverArt = child.optString("coverArt")
            val mime = child.optString("contentType").ifBlank {
                val suffix = child.optString("suffix").lowercase(Locale.US)
                when (suffix) {
                    "flac" -> "audio/flac"
                    "alac" -> "audio/alac"
                    "wav" -> "audio/wav"
                    "mp3" -> "audio/mpeg"
                    "m4a", "aac" -> "audio/mp4"
                    "opus", "webm" -> "audio/webm"
                    else -> "audio/flac"
                }
            }
            val durationSec = child.optLong("duration", 0L).coerceAtLeast(0L)
            val kbps = child.optInt("bitRate", 0).coerceAtLeast(0)
            val bitDepth = child.optInt("bitDepth", 0).coerceAtLeast(0)
            val samplingRate = child.optInt("samplingRate", 0).coerceAtLeast(0)
            val channelCount = child.optInt("channelCount", 2).coerceAtLeast(1)
            val isrcRaw = child.opt("isrc")
            val isrc = when (isrcRaw) {
                is String -> isrcRaw.trim()
                is org.json.JSONArray -> isrcRaw.optString(0).trim()
                else -> ""
            }
            val streamUrl = buildStreamUrl(cfg, id).orEmpty()
            val artUrl = if (coverArt.isNotBlank()) buildCoverArtUrl(cfg, coverArt).orEmpty() else ""
            return LosslessTrack(
                sourceKind = LosslessSourceKind.OPENSUBSONIC,
                sourceId = id,
                title = title,
                artist = child.optString("artist"),
                album = child.optString("album"),
                durationMs = durationSec * 1000L,
                mimeType = mime,
                bitDepth = bitDepth,
                sampleRateHz = samplingRate,
                channelCount = channelCount,
                bitrateBps = kbps * 1000,
                sizeBytes = child.optLong("size", 0L).coerceAtLeast(0L),
                year = child.optInt("year", 0).coerceAtLeast(0),
                isrc = isrc,
                coverArtId = coverArt,
                artUrl = artUrl,
                streamUrl = streamUrl,
            )
        }

        private fun encodeQuery(v: String): String =
            URLEncoder.encode(v, StandardCharsets.UTF_8.name())

        private fun defaultHttpGet(url: String, userAgent: String): Pair<Int, String> = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                code to body
            } finally {
                conn.disconnect()
            }
        }.getOrElse { e ->
            -1 to redactSecrets(e.message ?: "Network error")
        }
    }
}
