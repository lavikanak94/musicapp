package com.mochy.android.online

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object NewPipeStreamResolver {
    private const val TAG = "Mochy"
    const val STREAM_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val TV_SAMSUNG_UA =
        "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"

    private val CLIENT_PARAM_REGEX = Regex("""[?&]c=([^&]+)""", RegexOption.IGNORE_CASE)

    data class StreamResolveMeta(
        val streams: List<ResolvedStream>,
        val resolveSource: String,
        val directMs: Long = 0L,
        val newPipeMs: Long = 0L,
        val candidatesProbed: Int = 0,
        val visitorDataCached: Boolean = false,
        val cpnPrefix: String = "",
    )

    private class ConnectionGroup {
        private val active = Collections.newSetFromMap(ConcurrentHashMap<HttpURLConnection, Boolean>())

        @Volatile
        private var cancelled = false

        fun register(conn: HttpURLConnection) {
            active.add(conn)
            if (cancelled) {
                active.remove(conn)
                runCatching { conn.disconnect() }
                throw IOException("Stream resolution cancelled")
            }
        }

        fun unregister(conn: HttpURLConnection) {
            active.remove(conn)
        }

        fun cancelAll() {
            cancelled = true
            val snapshot = active.toList()
            active.clear()
            for (conn in snapshot) {
                runCatching { conn.disconnect() }
            }
        }
    }

    private val currentConnectionGroup = ThreadLocal<ConnectionGroup?>()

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

    private fun fetchTvVisitorData(group: ConnectionGroup? = null): String {
        val now = System.currentTimeMillis()
        val existing = cachedVisitorData
        if (existing.isNotEmpty() && now - cachedVisitorAtMs < 20 * 60_000L) {
            return existing
        }
        var conn: HttpURLConnection? = null
        return try {
            val opened = (URL("https://www.youtube.com/tv").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", TV_SAMSUNG_UA)
            }
            conn = opened
            group?.register(opened)
            val html = opened.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val v = Regex(""""visitorData"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1).orEmpty()
            if (v.isNotEmpty()) {
                cachedVisitorData = v
                cachedVisitorAtMs = now
            }
            v
        } catch (_: Throwable) {
            existing
        } finally {
            conn?.let { group?.unregister(it) }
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
    /**
     * Hot path: tries direct InnerTube /youtubei/v1/player (VISIONOS -> IOS -> ANDROID_VR) first,
     * skipping player-JS download & deobfuscation. Falls back to NewPipeExtractor + TVHTML5 only
     * when every direct client fails.
     */
    suspend fun resolveAudioStreamsWithMeta(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
        verifyPast1MiB: Boolean = false,
    ): StreamResolveMeta = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) {
            return@withContext StreamResolveMeta(emptyList(), "empty")
        }
        val excludedUpper = excludedClients.mapTo(HashSet()) { it.uppercase() }
        val direct = YouTubeMusicClient.resolveDirectAudioStreams(
            videoId = videoId,
            excludedClients = excludedUpper,
            verifyPast1MiB = verifyPast1MiB,
        )
        if (direct.streams.isNotEmpty()) {
            return@withContext StreamResolveMeta(
                streams = direct.streams,
                resolveSource = direct.resolveSource,
                directMs = direct.directMs,
                newPipeMs = 0L,
                candidatesProbed = direct.candidatesProbed,
                visitorDataCached = direct.visitorDataCached,
                cpnPrefix = direct.cpnPrefix,
            )
        }
        val tNp = android.os.SystemClock.elapsedRealtime()
        val fallback = resolveViaFallbackRace(videoId, excludedUpper)
        val newPipeMs = android.os.SystemClock.elapsedRealtime() - tNp
        if (fallback.isNotEmpty()) {
            val chosen = fallback.first()
            val clen = StreamRecovery.extractContentLengthFromUrl(chosen.url)
            Log.i(
                "MochyStream",
                "resolveSource=newpipe-fallback vid=$videoId client=${chosen.client} itag=${chosen.itag} avgKbps=${chosen.bitrateBps / 1000} clen=$clen directMs=${direct.directMs} newPipeMs=$newPipeMs visitorDataCached=${direct.visitorDataCached} cpn=${direct.cpnPrefix}",
            )
        }
        StreamResolveMeta(
            streams = fallback,
            resolveSource = "newpipe-fallback",
            directMs = direct.directMs,
            newPipeMs = newPipeMs,
            candidatesProbed = direct.candidatesProbed,
            visitorDataCached = direct.visitorDataCached,
            cpnPrefix = direct.cpnPrefix,
        )
    }

    suspend fun resolveAudioStreams(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
    ): List<ResolvedStream> = resolveAudioStreamsWithMeta(
        videoId = videoId,
        excludedClients = excludedClients,
        verifyPast1MiB = true,
    ).streams

    private suspend fun resolveViaFallbackRace(
        videoId: String,
        excludedClients: Set<String>,
    ): List<ResolvedStream> = withContext(Dispatchers.IO) {
        ensureInit()
        coroutineScope {
            val raceCancelled = AtomicBoolean(false)
            val results = Channel<List<ResolvedStream>>(capacity = 2)
            val tvJob = if ("TVHTML5" in excludedClients) {
                results.trySend(emptyList())
                null
            } else {
                launch {
                    val res = try {
                        resolveViaTvSamsung(videoId, raceCancelled)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    results.trySend(res)
                }
            }
            val npJob = launch {
                val res = try {
                    resolveViaNewPipeExtractor(videoId, excludedClients)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
                results.trySend(res)
            }
            try {
                repeat(2) {
                    val res = results.receive()
                    if (res.isNotEmpty()) {
                        raceCancelled.set(true)
                        tvJob?.cancel()
                        npJob.cancel()
                        return@coroutineScope res
                    }
                }
                emptyList()
            } finally {
                raceCancelled.set(true)
                results.close()
            }
        }
    }

    private suspend fun resolveViaTvSamsung(
        videoId: String,
        raceCancelled: AtomicBoolean = AtomicBoolean(false),
    ): List<ResolvedStream> = coroutineScope {
        fun checkNotCancelled() {
            if (raceCancelled.get()) throw CancellationException("TVHTML5 race cancelled")
        }
        val candidates = mutableListOf<Pair<ResolvedStream, StreamHttpHeaders>>()
        val group = ConnectionGroup()
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                raceCancelled.set(true)
                group.cancelAll()
            }
        }
        val tExtractStart = android.os.SystemClock.elapsedRealtime()
        var conn: HttpURLConnection? = null
        try {
            val visitor = fetchTvVisitorData(group)
            currentCoroutineContext().ensureActive()
            checkNotCancelled()
            val sts = try {
                YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                0
            }
            currentCoroutineContext().ensureActive()
            checkNotCancelled()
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

            val opened = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection).apply {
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
            }
            conn = opened
            group.register(opened)
            opened.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val httpCode = conn.responseCode
            currentCoroutineContext().ensureActive()
            checkNotCancelled()
            if (httpCode !in 200..299) {
                val errTxt = try {
                    conn.errorStream?.bufferedReader()?.readText()?.take(200).orEmpty()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    ""
                }
                Log.w(TAG, "[TVHTML5] http=$httpCode vid=$videoId body=$errTxt")
                return@coroutineScope emptyList()
            }
            val root = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            currentCoroutineContext().ensureActive()
            checkNotCancelled()
            if (root.optJSONObject("playabilityStatus")?.optString("status") != "OK") {
                Log.w(TAG, "[TVHTML5] playability=${root.optJSONObject("playabilityStatus")?.optString("status")} vid=$videoId")
                return@coroutineScope emptyList()
            }
            val durMs = root.optJSONObject("videoDetails")?.optString("lengthSeconds")?.toLongOrNull()?.times(1000L) ?: 0L
            val arr = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return@coroutineScope emptyList()
            // Score non-DRC streams (Opus 774/251 > M4A 140, excluding DRC and non-default dubs).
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
                currentCoroutineContext().ensureActive()
                checkNotCancelled()
                val url = try {
                    decodeCipherAndThrottle(videoId, f)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastDecodeErr = "${t.javaClass.simpleName}: ${t.message}"
                    ""
                }
                currentCoroutineContext().ensureActive()
                checkNotCancelled()
                if (url.isEmpty()) continue
                val mime = f.optString("mimeType").substringBefore(";").ifEmpty { "audio/webm" }
                val itag = f.optInt("itag", 0)
                val avgBps = f.optInt("averageBitrate", 0).coerceAtLeast(0)
                val peakBps = f.optInt("bitrate", 0).coerceAtLeast(0)
                val bps = StreamRecovery.resolveStreamBitrateBps(avgBps, peakBps)
                val clen = Regex("""[?&]clen=(\d+)""").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
                Log.i(
                    "MochyStream",
                    "candidate client=TVHTML5 vid=$videoId itag=$itag avgKbps=${avgBps / 1000} peakKbps=${peakBps / 1000} chosenKbps=${bps / 1000} clen=$clen",
                )
                candidates += ResolvedStream(url, mime, bps, TV_SAMSUNG_UA, durMs, itag = itag, client = "TVHTML5") to headers
            }
            if (candidates.isEmpty()) {
                Log.w(TAG, "[TVHTML5] empty candidates vid=$videoId rawAudio=${rawAudio.size} err=$lastDecodeErr")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            checkNotCancelled()
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "[TVHTML5] failed vid=$videoId err=${t.javaClass.simpleName}: ${t.message}")
        } finally {
            conn?.let { group.unregister(it) }
            conn?.disconnect()
            cancelHandle?.dispose()
        }

        currentCoroutineContext().ensureActive()
        checkNotCancelled()
        val extractMs = android.os.SystemClock.elapsedRealtime() - tExtractStart
        if (candidates.isEmpty()) return@coroutineScope emptyList()
        val tProbeStart = android.os.SystemClock.elapsedRealtime()
        val verified = mutableListOf<ResolvedStream>()
        var candidatesProbed = 0
        for ((stream, hdrs) in candidates) {
            currentCoroutineContext().ensureActive()
            val code = probePlayableCode(stream.url, hdrs)
            candidatesProbed++
            if (StreamRecovery.isVerifiedProbeCode(code)) {
                StreamHeadersRegistry.register(stream.url, hdrs)
                val probeMs = android.os.SystemClock.elapsedRealtime() - tProbeStart
                Log.i(TAG, "[TVHTML5] VERIFIED vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
                Log.i(
                    "MochyStream",
                    "verified client=${stream.client} vid=$videoId itag=${stream.itag} kbps=${stream.bitrateBps / 1000} probeCode=$code extractMs=$extractMs probeMs=$probeMs candidatesProbed=$candidatesProbed",
                )
                verified += stream
                break
            } else {
                Log.w(TAG, "[TVHTML5] rejected vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
                Log.w("MochyStream", "rejected client=${stream.client} vid=$videoId itag=${stream.itag} kbps=${stream.bitrateBps / 1000} probeCode=$code")
            }
        }
        if (verified.isEmpty()) {
            val probeMs = android.os.SystemClock.elapsedRealtime() - tProbeStart
            Log.i("MochyStream", "exhausted client=TVHTML5 vid=$videoId extractMs=$extractMs probeMs=$probeMs candidatesProbed=$candidatesProbed")
        }
        verified
    }

    private suspend fun resolveViaNewPipeExtractor(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
    ): List<ResolvedStream> {
        var attempt = 0
        while (true) {
            val (verified, probeCodes) = resolveViaNewPipeExtractorOnce(videoId, excludedClients)
            if (verified.isNotEmpty()) return verified
            if (StreamRecovery.shouldRetryTransientProbe403(attempt, probeCodes, maxRetries = 1)) {
                attempt++
                Log.w("MochyStream", "retry reason=transient-403 client=NewPipe vid=$videoId attempt=$attempt/1")
                delay(350L)
                continue
            }
            return emptyList()
        }
    }

    private suspend fun resolveViaNewPipeExtractorOnce(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
    ): Pair<List<ResolvedStream>, List<Int>> = coroutineScope {
        val candidates = mutableListOf<Pair<ResolvedStream, StreamHttpHeaders>>()
        val group = ConnectionGroup()
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) group.cancelAll()
        }
        val prevGroup = currentConnectionGroup.get()
        currentConnectionGroup.set(group)
        val tExtractStart = android.os.SystemClock.elapsedRealtime()
        try {
            currentCoroutineContext().ensureActive()
            val url = "https://www.youtube.com/watch?v=$videoId"
            val extractor = ServiceList.YouTube.getStreamExtractor(url)
            extractor.fetchPage()
            currentCoroutineContext().ensureActive()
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
                val urlClient = extractUrlClient(candidateUrl).ifEmpty { "WEB" }
                if (urlClient.uppercase() in excludedClients) continue
                val bps = (stream.averageBitrate.coerceAtLeast(0)) * 1000
                val clen = Regex("""[?&]clen=(\d+)""").find(candidateUrl)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
                Log.i(
                    "MochyStream",
                    "candidate client=NewPipe/$urlClient vid=$videoId itag=${stream.itag} avgKbps=${bps / 1000} clen=$clen",
                )
                candidates += ResolvedStream(
                    url = candidateUrl,
                    mimeType = mime,
                    bitrateBps = bps,
                    userAgent = hdrs.userAgent,
                    durationMs = durMs,
                    itag = stream.itag,
                    client = "NewPipe/$urlClient",
                ) to hdrs
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "[NewPipe] failed vid=$videoId err=${t.javaClass.simpleName}: ${t.message}")
        } finally {
            currentConnectionGroup.set(prevGroup)
            cancelHandle?.dispose()
        }

        currentCoroutineContext().ensureActive()
        val extractMs = android.os.SystemClock.elapsedRealtime() - tExtractStart
        if (candidates.isEmpty()) return@coroutineScope emptyList<ResolvedStream>() to emptyList()
        val tProbeStart = android.os.SystemClock.elapsedRealtime()
        val verified = mutableListOf<ResolvedStream>()
        val probeCodes = mutableListOf<Int>()
        var candidatesProbed = 0
        for ((idx, pair) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            val (stream, hdrs) = pair
            val code = probePlayableCode(stream.url, hdrs)
            candidatesProbed++
            probeCodes += code
            if (StreamRecovery.isVerifiedProbeCode(code)) {
                StreamHeadersRegistry.register(stream.url, hdrs)
                val probeMs = android.os.SystemClock.elapsedRealtime() - tProbeStart
                Log.i(TAG, "[NewPipe] VERIFIED vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
                Log.i(
                    "MochyStream",
                    "verified client=${stream.client} vid=$videoId itag=${stream.itag} kbps=${stream.bitrateBps / 1000} probeCode=$code extractMs=$extractMs probeMs=$probeMs candidatesProbed=$candidatesProbed",
                )
                verified += stream
                break
            } else {
                Log.w(TAG, "[NewPipe] rejected vid=$videoId mime=${stream.mimeType} kbps=${stream.bitrateBps / 1000} code=$code")
                Log.w("MochyStream", "rejected client=${stream.client} vid=$videoId itag=${stream.itag} kbps=${stream.bitrateBps / 1000} probeCode=$code")
                if (StreamRecovery.shouldFailFastSiblingProbesOn403(idx, code)) {
                    break
                }
            }
        }
        if (verified.isEmpty()) {
            val probeMs = android.os.SystemClock.elapsedRealtime() - tProbeStart
            Log.i("MochyStream", "exhausted client=NewPipe vid=$videoId extractMs=$extractMs probeMs=$probeMs candidatesProbed=$candidatesProbed")
        }
        verified to probeCodes
    }

    internal fun extractUrlClient(url: String): String =
        CLIENT_PARAM_REGEX.find(url)?.groupValues?.getOrNull(1)?.uppercase().orEmpty()

    internal fun isMobileSliceClient(url: String): Boolean {
        val c = extractUrlClient(url)
        return c.startsWith("ANDROID") || c.startsWith("IOS")
    }

    internal fun headersForUrlClient(url: String): StreamHttpHeaders {
        val c = extractUrlClient(url)
        return when {
            c.startsWith("ANDROID_VR") -> StreamHttpHeaders(userAgent = YouTubeMusicClient.ANDROID_VR_PLAYER_UA)
            c.startsWith("ANDROID") -> StreamHttpHeaders(userAgent = YouTubeMusicClient.ANDROID_PLAYER_UA)
            c.startsWith("IOS") -> StreamHttpHeaders(userAgent = YouTubeMusicClient.IOS_PLAYER_UA)
            c.startsWith("VISIONOS") -> StreamHttpHeaders(userAgent = YouTubeMusicClient.VISIONOS_PLAYER_UA)
            c.startsWith("TVHTML5") -> StreamHttpHeaders(userAgent = TV_SAMSUNG_UA)
            else -> StreamHttpHeaders(userAgent = STREAM_UA, referer = "https://www.youtube.com/", origin = "https://www.youtube.com")
        }
    }

    suspend fun resolveAudioStream(videoId: String): ResolvedStream? = resolveAudioStreams(videoId).firstOrNull()

    /**
     * Lightweight Range check strictly past the 1 MiB cutoff (`1,048,576`) using the actual
     * slice length ExoPlayer requests (1 MiB progressive / 512 KiB mobile, capped to `clen - 1`).
     * Avoids 1-byte probe false positives where YouTube returns 206 for `bytes=1048576-1048576`
     * but 403 for real slices. Reads only 1 byte and disconnects immediately (no body drain).
     */
    suspend fun probePastThresholdOnly(urlStr: String, headers: StreamHttpHeaders): Int {
        val clen = StreamRecovery.extractContentLengthFromUrl(urlStr)
        val sliceBytes = if (isMobileSliceClient(urlStr)) {
            StreamRecovery.MOBILE_PROBE_SLICE_BYTES
        } else {
            StreamRecovery.DEFAULT_PROBE_SLICE_BYTES
        }
        val range = StreamRecovery.buildPastThresholdProbeRange(clen, maxProbeSliceBytes = sliceBytes) ?: return 206
        currentCoroutineContext().ensureActive()
        var conn: HttpURLConnection? = null
        var cancelHandle: kotlinx.coroutines.DisposableHandle? = null
        return try {
            val opened = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3_800
                readTimeout = 3_800
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", headers.userAgent)
                if (headers.origin.isNotEmpty()) setRequestProperty("Origin", headers.origin)
                if (headers.referer.isNotEmpty()) setRequestProperty("Referer", headers.referer)
                setRequestProperty("Range", range)
            }
            conn = opened
            cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) runCatching { opened.disconnect() }
            }
            currentCoroutineContext().ensureActive()
            val code = opened.responseCode
            if (code !in 200..299) return code
            val read = opened.inputStream.read()
            if (read >= 0) code else -1
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            currentCoroutineContext().ensureActive()
            -1
        } finally {
            cancelHandle?.dispose()
            conn?.disconnect()
        }
    }

    /**
     * Tests the EXACT request ExoPlayer DefaultHttpDataSource executes (un-ranged GET reading >=4 KB)
     * plus an open-ended Range check so 403-gated streams never slip through a tiny 2KB slice probe.
     */
    suspend fun probePlayableCode(urlStr: String, headers: StreamHttpHeaders): Int = coroutineScope {
        suspend fun singleProbe(range: String?): Int {
            currentCoroutineContext().ensureActive()
            var conn: HttpURLConnection? = null
            var cancelHandle: kotlinx.coroutines.DisposableHandle? = null
            return try {
                val opened = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3_800
                    readTimeout = 3_800
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", headers.userAgent)
                    if (headers.origin.isNotEmpty()) setRequestProperty("Origin", headers.origin)
                    if (headers.referer.isNotEmpty()) setRequestProperty("Referer", headers.referer)
                    if (range != null) setRequestProperty("Range", range)
                }
                conn = opened
                cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause != null) runCatching { opened.disconnect() }
                }
                currentCoroutineContext().ensureActive()
                val code = opened.responseCode
                if (code !in 200..299) return code
                val read = opened.inputStream.use { it.read() }
                if (read >= 0) code else -1
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                currentCoroutineContext().ensureActive()
                -1
            } finally {
                cancelHandle?.dispose()
                conn?.disconnect()
            }
        }
        // When stream exceeds 1 MiB, probe strictly past the 1 MiB cutoff (`1,048,576`) without a redundant bytes=0-0 probe.
        val clen = StreamRecovery.extractContentLengthFromUrl(urlStr)
        val pastThresholdRange = StreamRecovery.buildPastThresholdProbeRange(clen)
        if (pastThresholdRange != null) {
            val pastCode = probePastThresholdOnly(urlStr, headers)
            val urlClient = extractUrlClient(urlStr).ifEmpty { "UNKNOWN" }
            val itag = Regex("""[?&]itag=(\d+)""").find(urlStr)?.groupValues?.getOrNull(1).orEmpty()
            Log.i(
                "MochyStream",
                "probe client=$urlClient itag=$itag probeOffset=${StreamRecovery.ONE_MIB_BYTES} probeCode=$pastCode clen=$clen",
            )
            return@coroutineScope pastCode
        }
        singleProbe("bytes=0-0")
    }

    private class SimpleHttpDownloader : Downloader() {
        @Throws(IOException::class)
        override fun execute(request: Request): Response {
            val group = currentConnectionGroup.get()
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
            group?.register(conn)
            return try {
                val code = conn.responseCode
                val msg = conn.responseMessage.orEmpty()
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val respBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val headers = conn.headerFields.filterKeys { it != null }.mapKeys { it.key }
                Response(code, msg, headers, respBody, conn.url.toString())
            } finally {
                group?.unregister(conn)
                conn.disconnect()
            }
        }
    }
}
