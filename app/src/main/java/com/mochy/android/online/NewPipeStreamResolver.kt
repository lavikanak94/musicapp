package com.mochy.android.online

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.AudioStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

object NewPipeStreamResolver {
    private const val TAG = "Mochy"
    const val STREAM_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val TV_SAMSUNG_UA =
        "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"
    private const val VISIONOS_UA =
        "com.google.ios.youtube/1.02 (RealityDevice14,1; U; CPU OS 25_6_0 like Mac OS X)"

    @Volatile
    private var initialized = false

    @Volatile
    private var cachedVisitorData: String = ""

    @Volatile
    private var cachedVisitorAtMs: Long = 0L

    @Synchronized
    private fun ensureInit() {
        if (initialized) return
        NewPipe.init(SimpleHttpDownloader(), Localization.DEFAULT)
        initialized = true
    }

    private fun fetchTvVisitorData(): String {
        val now = System.currentTimeMillis()
        val existing = cachedVisitorData
        if (existing.isNotEmpty() && now - cachedVisitorAtMs < 20 * 60_000L) {
            return existing
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://www.youtube.com/tv").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", TV_SAMSUNG_UA)
            }
            val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val v = Regex(""""visitorData"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1).orEmpty()
            if (v.isNotEmpty()) {
                cachedVisitorData = v
                cachedVisitorAtMs = now
            }
            v
        } catch (_: Throwable) {
            existing
        } finally {
            conn?.disconnect()
        }
    }

    internal fun decodeCipherAndThrottle(videoId: String, rawFmt: JSONObject): String {
        var url = rawFmt.optString("url")
        if (url.isEmpty()) {
            val cipher = rawFmt.optString("signatureCipher").ifEmpty { rawFmt.optString("cipher") }
            if (cipher.isNotEmpty()) {
                val parts = cipher.split("&").associate {
                    val kv = it.split("=", limit = 2)
                    kv[0] to URLDecoder.decode(kv.getOrElse(1) { "" }, "UTF-8")
                }
                val baseUrl = parts["url"].orEmpty()
                val s = parts["s"].orEmpty()
                val sp = parts["sp"].orEmpty().ifEmpty { "signature" }
                if (baseUrl.isNotEmpty() && s.isNotEmpty()) {
                    val dec = YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, s)
                    val sep = if (baseUrl.contains("?")) "&" else "?"
                    url = "$baseUrl$sep$sp=${URLEncoder.encode(dec, "UTF-8")}"
                }
            }
        }
        if (url.isNotEmpty()) {
            url = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, url)
        }
        return url
    }

    /**
     * Resolves verified playable audio-only streams concurrently (~1.5-3s):
     * runs NewPipeExtractor + TVHTML5 Samsung in parallel, keeping only streams that pass
     * ExoPlayer's un-ranged GET + open-Range check (never hands ExoPlayer a 403 URL).
     */
    suspend fun resolveAudioStreams(videoId: String): List<ResolvedStream> = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext emptyList()
        ensureInit()
        coroutineScope {
            val tvJob = async { resolveViaTvSamsung(videoId) }
            val npJob = async { resolveViaNewPipeExtractor(videoId) }
            val tv = tvJob.await()
            if (tv.isNotEmpty()) {
                npJob.cancel()
                return@coroutineScope tv
            }
            npJob.await()
        }
    }

    private suspend fun resolveViaTvSamsung(videoId: String): List<ResolvedStream> = coroutineScope {
        val candidates = mutableListOf<Pair<ResolvedStream, StreamHttpHeaders>>()
        var conn: HttpURLConnection? = null
        try {
            val visitor = fetchTvVisitorData()
            val sts = runCatching { YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId) }.getOrNull() ?: 0
            val body = JSONObject().apply {
                put("videoId", videoId)
                if (sts > 0) {
                    put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("signatureTimestamp", sts)))
                }
                put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", "TVHTML5")
                            .put("clientVersion", "5.20260707")
                            .put("deviceMake", "Samsung")
                            .put("deviceModel", "UKS9800")
                            .put("osName", "Tizen")
                            .put("osVersion", "2.4.0")
                            .put("userAgent", TV_SAMSUNG_UA)
                            .apply { if (visitor.isNotEmpty()) put("visitorData", visitor) }
                            .put("hl", "en")
                            .put("gl", "US"),
                    ),
                )
            }.toString()

            conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", TV_SAMSUNG_UA)
                setRequestProperty("Origin", "https://www.youtube.com")
                setRequestProperty("X-YouTube-Client-Name", "7")
                setRequestProperty("X-YouTube-Client-Version", "5.20260707")
                if (visitor.isNotEmpty()) setRequestProperty("X-Goog-Visitor-Id", visitor)
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val httpCode = conn.responseCode
            if (httpCode !in 200..299) {
                val errTxt = runCatching { conn.errorStream?.bufferedReader()?.readText()?.take(200) }.getOrNull().orEmpty()
                Log.w(TAG, "[TVHTML5] http=$httpCode vid=$videoId body=$errTxt")
                return@coroutineScope emptyList()
            }
            val root = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            if (root.optJSONObject("playabilityStatus")?.optString("status") != "OK") {
                Log.w(TAG, "[TVHTML5] playability=${root.optJSONObject("playabilityStatus")?.optString("status")} vid=$videoId")
                return@coroutineScope emptyList()
            }
            val durMs = root.optJSONObject("videoDetails")?.optString("lengthSeconds")?.toLongOrNull()?.times(1000L) ?: 0L
            val arr = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return@coroutineScope emptyList()
            // Score non-DRC streams identically to Desktop StreamResolver.cpp (251/highest Opus > 140 M4A, zero DRC/auto-dub).
            fun scoreTvAudio(f: JSONObject): Int {
                val itag = f.optInt("itag", 0)
                val xtags = f.optString("xtags").lowercase()
                val audioTrack = f.optJSONObject("audioTrack")
                val trackId = audioTrack?.optString("id").orEmpty().lowercase()
                if (xtags.contains("drc") || trackId.contains("drc")) return -1
                if (audioTrack != null && audioTrack.has("audioIsDefault") && !audioTrack.optBoolean("audioIsDefault", true)) return -1
                val mime = f.optString("mimeType").lowercase()
                val abr = f.optInt("averageBitrate", f.optInt("bitrate", 0)).coerceAtLeast(0)
                var score = abr / 100
                score += when {
                    itag == 774 -> 6000
                    itag == 251 -> 5000
                    itag == 140 -> 4500
                    mime.contains("opus") || mime.contains("webm") -> 1200
                    mime.contains("mp4a") || mime.contains("mp4") -> 900
                    else -> 0
                }
                return score
            }
            val rawAudio = mutableListOf<JSONObject>()
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                if (f.optString("mimeType").startsWith("audio/") && scoreTvAudio(f) >= 0) rawAudio += f
            }
            rawAudio.sortByDescending(::scoreTvAudio)
            val headers = StreamHttpHeaders(userAgent = TV_SAMSUNG_UA)
            var lastDecodeErr = ""
            for (f in rawAudio.take(5)) {
                val url = runCatching { decodeCipherAndThrottle(videoId, f) }
                    .onFailure { lastDecodeErr = "${it.javaClass.simpleName}: ${it.message}" }
                    .getOrNull().orEmpty()
                if (url.isEmpty()) continue
                val mime = f.optString("mimeType").substringBefore(";").ifEmpty { "audio/webm" }
                val bps = f.optInt("averageBitrate", f.optInt("bitrate", 0)).coerceAtLeast(0)
                candidates += ResolvedStream(url, mime, bps, TV_SAMSUNG_UA, durMs) to headers
            }
            if (candidates.isEmpty()) {
                Log.w(TAG, "[TVHTML5] empty candidates vid=$videoId rawAudio=${rawAudio.size} err=$lastDecodeErr")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "[TVHTML5] failed vid=$videoId err=${t.javaClass.simpleName}: ${t.message}")
        } finally {
            conn?.disconnect()
        }

        if (candidates.isEmpty()) return@coroutineScope emptyList()
        val probed = candidates.map { (stream, hdrs) ->
            async(Dispatchers.IO) {
                val code = probePlayableCode(stream.url, hdrs)
                Triple(stream, hdrs, code)
            }
        }.awaitAll()

        val verified = mutableListOf<ResolvedStream>()
        for ((stream, hdrs, code) in probed) {
            if (code == 200 || code == 206) {
                StreamHeadersRegistry.register(stream.url, hdrs)
                Log.i(TAG, "[TVHTML5] VERIFIED vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
                verified += stream
                if (verified.size >= 3) break
            } else {
                Log.w(TAG, "[TVHTML5] rejected vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
            }
        }
        verified
    }

    private suspend fun resolveViaNewPipeExtractor(videoId: String): List<ResolvedStream> = coroutineScope {
        val candidates = mutableListOf<Pair<ResolvedStream, StreamHttpHeaders>>()
        try {
            val url = "https://www.youtube.com/watch?v=$videoId"
            val extractor = ServiceList.YouTube.getStreamExtractor(url)
            extractor.fetchPage()
            val durMs = extractor.length.coerceAtLeast(0L) * 1000L
            val audioStreams: List<AudioStream> = extractor.audioStreams
                .filter { s ->
                    val rawUrl = s.content.lowercase()
                    val audioId = s.audioTrackId.orEmpty().lowercase()
                    s.content.isNotBlank() && s.isUrl &&
                        !rawUrl.contains("drc=1") && !audioId.contains("drc") &&
                        (s.audioTrackType == null || s.audioTrackType?.name == "ORIGINAL")
                }
                .sortedByDescending { s ->
                    val mime = s.format?.mimeType.orEmpty().lowercase()
                    val itagBonus = when (s.itag) {
                        774 -> 6000
                        251 -> 5000
                        140 -> 4500
                        else -> if (mime.contains("opus") || mime.contains("webm")) 1200 else 900
                    }
                    s.averageBitrate.coerceAtLeast(0) * 10 + itagBonus
                }
            for (stream in audioStreams.take(5)) {
                val mime = stream.format?.mimeType.orEmpty().ifEmpty { "audio/webm" }
                val candidateUrl = stream.content
                val hdrs = headersForUrlClient(candidateUrl)
                val bps = (stream.averageBitrate.coerceAtLeast(0)) * 1000
                candidates += ResolvedStream(candidateUrl, mime, bps, hdrs.userAgent, durMs) to hdrs
            }
        } catch (t: Throwable) {
            Log.w(TAG, "[NewPipe] failed vid=$videoId err=${t.javaClass.simpleName}: ${t.message}")
        }

        if (candidates.isEmpty()) return@coroutineScope emptyList()
        val probed = candidates.map { (stream, hdrs) ->
            async(Dispatchers.IO) {
                Triple(stream, hdrs, probePlayableCode(stream.url, hdrs))
            }
        }.awaitAll()

        val verified = mutableListOf<ResolvedStream>()
        for ((stream, hdrs, code) in probed) {
            if (code == 200 || code == 206) {
                StreamHeadersRegistry.register(stream.url, hdrs)
                Log.i(TAG, "[NewPipe] VERIFIED vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
                verified += stream
                if (verified.size >= 3) break
            } else {
                Log.w(TAG, "[NewPipe] rejected vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
            }
        }
        verified
    }

    internal fun headersForUrlClient(url: String): StreamHttpHeaders {
        val c = Regex("""[?&]c=([^&]+)""").find(url)?.groupValues?.getOrNull(1)?.uppercase().orEmpty()
        return when {
            c.startsWith("ANDROID") -> StreamHttpHeaders(userAgent = YouTubeMusicClient.ANDROID_PLAYER_UA)
            c.startsWith("IOS") -> StreamHttpHeaders(userAgent = YouTubeMusicClient.IOS_PLAYER_UA)
            c.startsWith("VISIONOS") -> StreamHttpHeaders(userAgent = VISIONOS_UA)
            c.startsWith("TVHTML5") -> StreamHttpHeaders(userAgent = TV_SAMSUNG_UA)
            else -> StreamHttpHeaders(userAgent = STREAM_UA, referer = "https://www.youtube.com/", origin = "https://www.youtube.com")
        }
    }

    suspend fun resolveAudioStream(videoId: String): ResolvedStream? = resolveAudioStreams(videoId).firstOrNull()

    /**
     * Tests the EXACT request ExoPlayer DefaultHttpDataSource executes (un-ranged GET reading >=4 KB)
     * plus an open-ended Range check so 403-gated streams never slip through a tiny 2KB slice probe.
     */
    fun probePlayableCode(urlStr: String, headers: StreamHttpHeaders): Int {
        fun singleProbe(range: String?): Int {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3_800
                    readTimeout = 3_800
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", headers.userAgent)
                    if (headers.origin.isNotEmpty()) setRequestProperty("Origin", headers.origin)
                    if (headers.referer.isNotEmpty()) setRequestProperty("Referer", headers.referer)
                    if (range != null) setRequestProperty("Range", range)
                }
                val code = conn.responseCode
                if (code !in 200..299) return code
                val buf = ByteArray(8192)
                val read = conn.inputStream.use { it.read(buf) }
                if (read > 0) code else -1
            } catch (_: Throwable) {
                -1
            } finally {
                conn?.disconnect()
            }
        }
        val urlUpper = urlStr.uppercase()
        if (urlUpper.contains("C=ANDROID") || urlUpper.contains("C=IOS")) {
            // ANDROID/IOS mobile YouTube endpoints reject open-ended Range/unranged GET but serve bounded slices cleanly.
            return singleProbe("bytes=0-65535")
        }
        val unRanged = singleProbe(null)
        if (unRanged != 200 && unRanged != 206) return unRanged
        return singleProbe("bytes=0-")
    }

    private class SimpleHttpDownloader : Downloader() {
        @Throws(IOException::class)
        override fun execute(request: Request): Response {
            val conn = (URL(request.url()).openConnection() as HttpURLConnection).apply {
                requestMethod = request.httpMethod()
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", STREAM_UA)
                for ((k, values) in request.headers()) {
                    if (values.isNotEmpty()) setRequestProperty(k, values.joinToString(", "))
                }
                val body = request.dataToSend()
                if (body != null && body.isNotEmpty()) {
                    doOutput = true
                    outputStream.use { it.write(body) }
                }
            }
            return try {
                val code = conn.responseCode
                val msg = conn.responseMessage.orEmpty()
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val respBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val headers = conn.headerFields.filterKeys { it != null }.mapKeys { it.key }
                Response(code, msg, headers, respBody, conn.url.toString())
            } finally {
                conn.disconnect()
            }
        }
    }
}
