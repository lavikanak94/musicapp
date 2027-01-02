package com.mochy.android.online

import android.content.Context
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class ResolvedVideoFormat(
    val url: String,
    val itag: Int,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
    val mimeType: String,
    val codecs: String,
    val client: String,
    val userAgent: String,
)

data class VideoQualityOption(
    val label: String,
    val height: Int? = null,
    val isAuto: Boolean = false,
    val isAudioOnly: Boolean = false,
)

data class CachedVideoFormatBundle(
    val videoId: String,
    val client: String,
    val videos: List<ResolvedVideoFormat>,
    val activeAudio: ResolvedStream,
    val availableHeights: List<Int>,
    val resolvedAtMs: Long,
)

data class ResolvedHlsVideo(
    val masterUrl: String,
    val userAgent: String,
    val client: String,
    val availableHeights: List<Int>,
    val aspectRatio: Float,
    val durationMs: Long,
    val initialResolutionLabel: String,
    val resolvedAtMs: Long,
    val audioBitrateBps: Int = 0,
)

sealed interface ResolvedVideoSource {
    data class Hls(val hls: ResolvedHlsVideo, val cacheHit: Boolean) : ResolvedVideoSource
    data class Progressive(val pair: ResolvedVideoPair, val cacheHit: Boolean) : ResolvedVideoSource
}

data class ResolvedVideoPairResult(
    val pair: ResolvedVideoPair,
    val cacheHit: Boolean,
)

data class ResolvedVideoPair(
    val video: ResolvedVideoFormat,
    val audio: ResolvedStream,
    val resolutionLabel: String,
    val aspectRatio: Float,
    val availableHeights: List<Int> = emptyList(),
)

object VideoStreamSelector {
    const val HARD_MAX_VIDEO_HEIGHT = 2160
    const val URL_EXPIRY_SAFETY_MARGIN_SEC = 120L
    const val MAX_BUNDLE_AGE_MS = 10 * 60_000L
    private const val MAX_CACHED_BUNDLES = 8
    private val EXPIRE_REGEX = Regex("""[?&]expire=(\d+)""")

    private val bundleCacheLock = Any()
    private val bundleCache = object : LinkedHashMap<String, CachedVideoFormatBundle>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedVideoFormatBundle>?): Boolean =
            size > MAX_CACHED_BUNDLES
    }

    /** Extracts the Unix epoch expiry timestamp (`expire=<sec>`) from a stream URL, if present. */
    fun extractUrlExpiryEpochSec(url: String): Long? =
        EXPIRE_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }

    /**
     * Returns true when a cached format bundle is still within its age TTL and every sampled URL's
     * `expire=` timestamp has at least [safetyMarginSec] seconds remaining.
     */
    fun isBundleUnexpired(
        bundle: CachedVideoFormatBundle,
        nowEpochSec: Long,
        nowMs: Long,
        safetyMarginSec: Long = URL_EXPIRY_SAFETY_MARGIN_SEC,
        maxAgeMs: Long = MAX_BUNDLE_AGE_MS,
    ): Boolean {
        if (bundle.videos.isEmpty()) return false
        if (nowMs - bundle.resolvedAtMs > maxAgeMs) return false
        val audioExp = extractUrlExpiryEpochSec(bundle.activeAudio.url)
        if (audioExp != null && audioExp - nowEpochSec < safetyMarginSec) return false
        val sampleVideoExp = extractUrlExpiryEpochSec(bundle.videos.first().url)
        if (sampleVideoExp != null && sampleVideoExp - nowEpochSec < safetyMarginSec) return false
        return true
    }

    private fun getCachedBundle(videoId: String): CachedVideoFormatBundle? {
        val nowSec = System.currentTimeMillis() / 1000L
        val nowMs = android.os.SystemClock.elapsedRealtime()
        synchronized(bundleCacheLock) {
            val b = bundleCache[videoId] ?: return null
            if (!isBundleUnexpired(b, nowEpochSec = nowSec, nowMs = nowMs)) {
                bundleCache.remove(videoId)
                return null
            }
            return b
        }
    }

    private fun putCachedBundle(bundle: CachedVideoFormatBundle) {
        synchronized(bundleCacheLock) {
            bundleCache[bundle.videoId] = bundle
        }
    }

    private fun pickVideoFromList(
        videos: List<ResolvedVideoFormat>,
        maxHeight: Int,
        preferredHeight: Int?,
    ): ResolvedVideoFormat? {
        val effectiveMax = preferredHeight?.coerceIn(144, HARD_MAX_VIDEO_HEIGHT) ?: maxHeight
        return if (preferredHeight != null) {
            val exact = videos.filter { it.height == effectiveMax }
            selectBestVideoFormat(exact, effectiveMax, ::isCodecHardwareSupported)
                ?: selectBestVideoFormat(videos, effectiveMax, ::isCodecHardwareSupported)
        } else {
            selectBestVideoFormat(videos, effectiveMax, ::isCodecHardwareSupported)
        }
    }

    /**
     * Builds the ordered quality sheet options: Auto, deduped real available heights <= 1080p
     * sorted descending, and Audio only.
     */
    fun buildQualityOptions(availableHeights: List<Int>): List<VideoQualityOption> {
        val cleanHeights = availableHeights
            .filter { it in 144..HARD_MAX_VIDEO_HEIGHT }
            .distinct()
            .sortedDescending()
        return buildList {
            add(VideoQualityOption(label = "Auto", height = null, isAuto = true))
            cleanHeights.forEach { h ->
                add(VideoQualityOption(label = "${h}p", height = h))
            }
            add(VideoQualityOption(label = "Audio only", height = null, isAudioOnly = true))
        }
    }

    /**
     * Pure network-aware video height ceiling (capped strictly at 1080p for this step).
     */
    fun selectMaxVideoHeight(
        isUnmetered: Boolean,
        isDataSaverEnabled: Boolean,
        downstreamKbps: Int,
    ): Int = when {
        isDataSaverEnabled || (downstreamKbps in 1..2_999) -> 480
        !isUnmetered || (downstreamKbps in 3_000..9_999) -> 720
        else -> HARD_MAX_VIDEO_HEIGHT
    }

    /**
     * Pure format picker preferring hardware-safe codecs (H.264 > VP9 > AV1) at the highest
     * resolution <= [maxHeight], favoring <= 30fps on older decoders and degrading cleanly.
     */
    fun selectBestVideoFormat(
        formats: List<ResolvedVideoFormat>,
        maxHeight: Int,
        isCodecSupported: (String) -> Boolean,
    ): ResolvedVideoFormat? {
        val cappedMax = maxHeight.coerceIn(144, HARD_MAX_VIDEO_HEIGHT)
        val playable = formats.filter { it.url.isNotBlank() && it.height > 0 && isCodecSupported(it.codecs) }
        if (playable.isEmpty()) return null

        fun codecRank(codecs: String): Int {
            val c = codecs.lowercase(Locale.US)
            return when {
                c.contains("avc1") || c.contains("h264") -> 3
                c.contains("vp09") || c.contains("vp9") -> 2
                c.contains("av01") || c.contains("av1") -> 1
                else -> 0
            }
        }

        val comparator = compareByDescending<ResolvedVideoFormat> { it.height }
            .thenByDescending { codecRank(it.codecs) }
            .thenByDescending { if (it.fps in 1..30) 1 else 0 }
            .thenByDescending { it.bitrateBps }

        val withinCap = playable.filter { it.height <= cappedMax }
        return if (withinCap.isNotEmpty()) {
            withinCap.sortedWith(comparator).first()
        } else {
            // If only lower/higher heights exist outside the cap, pick the smallest safe one.
            playable.sortedBy { it.height }.first()
        }
    }

    fun getNetworkVideoCapHeight(context: Context): Int = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching 720
        val network = cm.activeNetwork ?: return@runCatching 480
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching 720
        val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val isDataSaver = cm.isActiveNetworkMetered &&
            cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        val downKbps = caps.linkDownstreamBandwidthKbps.coerceAtLeast(0)
        selectMaxVideoHeight(
            isUnmetered = isUnmetered,
            isDataSaverEnabled = isDataSaver,
            downstreamKbps = downKbps,
        )
    }.getOrDefault(720)

    fun isCodecHardwareSupported(codecs: String): Boolean {
        val c = codecs.lowercase(Locale.US)
        val mime = when {
            c.contains("avc1") || c.contains("h264") -> "video/avc"
            c.contains("vp09") || c.contains("vp9") -> "video/x-vnd.on2.vp9"
            c.contains("av01") || c.contains("av1") -> "video/av01"
            else -> return false
        }
        // H.264 is universally hardware-decoded across Android 8+.
        if (mime == "video/avc") return true
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                if (info.isEncoder) return@any false
                val matchesMime = info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
                if (!matchesMime) return@any false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isHardwareAccelerated
                } else {
                    !info.name.contains("google", ignoreCase = true) && !info.name.contains("sw", ignoreCase = true)
                }
            }
        }.getOrDefault(false)
    }

    internal fun parseAdaptiveVideoFormats(
        json: String,
        clientName: String,
        userAgent: String,
    ): Pair<List<ResolvedVideoFormat>, List<ResolvedStream>> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList<ResolvedVideoFormat>() to emptyList()
        if (root.optJSONObject("playabilityStatus")?.optString("status") != "OK") {
            return emptyList<ResolvedVideoFormat>() to emptyList()
        }
        val sd = root.optJSONObject("streamingData") ?: return emptyList<ResolvedVideoFormat>() to emptyList()
        val durationMs = root.optJSONObject("videoDetails")?.optString("lengthSeconds")?.toLongOrNull()?.times(1000L) ?: 0L
        val adaptive = sd.optJSONArray("adaptiveFormats") ?: return emptyList<ResolvedVideoFormat>() to emptyList()
        val videos = mutableListOf<ResolvedVideoFormat>()
        val audios = mutableListOf<ResolvedStream>()
        for (i in 0 until adaptive.length()) {
            val f = adaptive.optJSONObject(i) ?: continue
            val rawMime = f.optString("mimeType")
            val url = f.optString("url")
            if (url.isEmpty()) continue
            val itag = f.optInt("itag", 0)
            val baseMime = rawMime.substringBefore(';').trim()
            val codecs = Regex("""codecs="([^"]+)"""").find(rawMime)?.groupValues?.getOrNull(1).orEmpty()
            if (baseMime.startsWith("video/")) {
                val w = f.optInt("width", 0)
                val h = f.optInt("height", 0)
                val fps = f.optInt("fps", 0)
                val bps = f.optInt("bitrate", 0).coerceAtLeast(0)
                if (w > 0 && h in 144..HARD_MAX_VIDEO_HEIGHT) {
                    videos += ResolvedVideoFormat(
                        url = url,
                        itag = itag,
                        width = w,
                        height = h,
                        fps = fps,
                        bitrateBps = bps,
                        mimeType = baseMime,
                        codecs = codecs,
                        client = clientName,
                        userAgent = userAgent,
                    )
                }
            } else if (baseMime.startsWith("audio/")) {
                val avgBps = f.optInt("averageBitrate", 0).coerceAtLeast(0)
                val peakBps = f.optInt("bitrate", 0).coerceAtLeast(0)
                val bps = StreamRecovery.resolveStreamBitrateBps(avgBps, peakBps)
                audios += ResolvedStream(
                    url = url,
                    mimeType = baseMime,
                    bitrateBps = bps,
                    userAgent = userAgent,
                    durationMs = durationMs,
                    itag = itag,
                    client = clientName,
                )
            }
        }
        return videos to audios
    }

    private val hlsCacheLock = Any()
    private val hlsCache = object : LinkedHashMap<String, ResolvedHlsVideo>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResolvedHlsVideo>?): Boolean =
            size > MAX_CACHED_BUNDLES
    }

    /**
     * Parses available video heights (<= 1080p) and natural aspect ratio from an HLS master manifest.
     */
    internal fun parseHlsMasterInfo(manifestText: String): Pair<List<Int>, Float> {
        val heights = mutableListOf<Int>()
        var aspect = 16f / 9f
        var bestH = 0
        val resRegex = Regex("""RESOLUTION=(\d+)x(\d+)""")
        manifestText.lineSequence().forEach { line ->
            if (!line.startsWith("#EXT-X-STREAM-INF")) return@forEach
            val m = resRegex.find(line) ?: return@forEach
            val w = m.groupValues[1].toIntOrNull() ?: return@forEach
            val h = m.groupValues[2].toIntOrNull() ?: return@forEach
            if (h in 144..HARD_MAX_VIDEO_HEIGHT) {
                heights += h
                if (h >= bestH && w > 0) {
                    bestH = h
                    aspect = (w.toFloat() / h.toFloat()).coerceIn(0.5f, 2.5f)
                }
            }
        }
        return heights.distinct().sortedDescending() to aspect
    }

    /**
     * Estimates the highest HLS audio rendition bitrate (bps) from `#EXT-X-MEDIA` `sgoap`
     * `clen`/`dur` parameters when `adaptiveFormats` bitrate is unavailable.
     */
    internal fun parseHlsBestAudioBitrateBps(manifestText: String): Int {
        var bestBps = 0
        val clenRegex = Regex("""clen(?:=|%3D)(\d+)""", RegexOption.IGNORE_CASE)
        val durRegex = Regex("""dur(?:=|%3D)([0-9.]+)""", RegexOption.IGNORE_CASE)
        manifestText.lineSequence().forEach { line ->
            if (!line.startsWith("#EXT-X-MEDIA:") || !line.contains("TYPE=AUDIO")) return@forEach
            val clen = clenRegex.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return@forEach
            val dur = durRegex.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return@forEach
            if (clen > 0.0 && dur > 1.0) {
                val bps = ((clen * 8.0) / dur).toInt()
                if (bps in 16_000..512_000 && bps > bestBps) bestBps = bps
            }
        }
        return bestBps
    }

    private fun getCachedHls(videoId: String): ResolvedHlsVideo? {
        val nowSec = System.currentTimeMillis() / 1000L
        val nowMs = android.os.SystemClock.elapsedRealtime()
        synchronized(hlsCacheLock) {
            val h = hlsCache[videoId] ?: return null
            if (nowMs - h.resolvedAtMs > MAX_BUNDLE_AGE_MS) {
                hlsCache.remove(videoId)
                return null
            }
            val exp = extractUrlExpiryEpochSec(h.masterUrl)
            if (exp != null && exp - nowSec < URL_EXPIRY_SAFETY_MARGIN_SEC) {
                hlsCache.remove(videoId)
                return null
            }
            return h
        }
    }

    private fun putCachedHls(videoId: String, hls: ResolvedHlsVideo) {
        synchronized(hlsCacheLock) { hlsCache[videoId] = hls }
    }

    private fun fetchHlsManifestText(url: String, userAgent: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 6_000
            setRequestProperty("User-Agent", userAgent)
        }
        try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /**
     * Resolves a full-length video source: prefers VISIONOS HLS master manifest (serves HTTP 200
     * across 0:00..end with zero mid-stream 5.5 MiB / 13.2 MiB progressive 403 cutoffs), falling
     * back to adaptive progressive `MergingMediaSource` if HLS is unavailable.
     */
    suspend fun resolveVideoSource(
        videoId: String,
        maxHeight: Int,
        preferredHeight: Int? = null,
        activeAudioOverride: ResolvedStream? = null,
        forceRefresh: Boolean = false,
    ): ResolvedVideoSource? = withContext(Dispatchers.IO) {
        val cleanVid = videoId.trim()
        if (cleanVid.isEmpty()) return@withContext null

        if (!forceRefresh && (preferredHeight == null || preferredHeight <= 1080)) {
            val cachedHls = getCachedHls(cleanVid)
            if (cachedHls != null) {
                val cap = preferredHeight?.coerceIn(144, HARD_MAX_VIDEO_HEIGHT) ?: maxHeight
                val pickedH = cachedHls.availableHeights.firstOrNull { it <= cap }
                    ?: cachedHls.availableHeights.lastOrNull()
                    ?: cap
                return@withContext ResolvedVideoSource.Hls(
                    cachedHls.copy(initialResolutionLabel = "${pickedH}p"),
                    cacheHit = true,
                )
            }
        }

        // Explicit 1440p/2160p selection must use adaptive progressive MergingMediaSource because
        // VISIONOS HLS manifests cap at 1080p.
        if (preferredHeight == null || preferredHeight <= 1080) {
            // Primary: VISIONOS player response carrying full-length hlsManifestUrl (requires visitorData).
            val visionSpec = PlayerSpec("VISIONOS", "1.02", "101", YouTubeMusicClient.VISIONOS_PLAYER_UA)
            val vd = resolveVisitorDataForVideo()
            val body = fetchPlayerJson(cleanVid, visionSpec, visitorData = vd)
            if (body != null) {
                val root = runCatching { JSONObject(body) }.getOrNull()
                val status = root?.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                if (status == "OK") {
                    val sd = root?.optJSONObject("streamingData")
                    val hlsUrl = sd?.optString("hlsManifestUrl").orEmpty()
                    val durationMs = root?.optJSONObject("videoDetails")
                        ?.optString("lengthSeconds")?.toLongOrNull()?.times(1000L) ?: 0L
                    if (hlsUrl.isNotBlank()) {
                        val manifestText = fetchHlsManifestText(hlsUrl, visionSpec.userAgent)
                        if (!manifestText.isNullOrBlank()) {
                            val (hlsHeights, aspect) = parseHlsMasterInfo(manifestText)
                            if (hlsHeights.isNotEmpty()) {
                                // Prefer real adaptive audio/mp4 (itag 140) averageBitrate; fall back to sgoap clen/dur.
                                // Also surface any real >1080p adaptive video heights in VideoQualitySheet.
                                val adaptive = sd?.optJSONArray("adaptiveFormats")
                                var audioBps = 0
                                val extraHeights = mutableSetOf<Int>()
                                if (adaptive != null) {
                                    for (i in 0 until adaptive.length()) {
                                        val f = adaptive.optJSONObject(i) ?: continue
                                        val itag = f.optInt("itag", 0)
                                        if (itag == 140 && audioBps <= 0) {
                                            audioBps = StreamRecovery.resolveStreamBitrateBps(
                                                f.optInt("averageBitrate", 0),
                                                f.optInt("bitrate", 0),
                                            )
                                        }
                                        val mime = f.optString("mimeType")
                                        val h = f.optInt("height", 0)
                                        if (mime.startsWith("video/") && h in 1081..HARD_MAX_VIDEO_HEIGHT && f.optString("url").isNotEmpty()) {
                                            extraHeights.add(h)
                                        }
                                    }
                                }
                                val heights = (hlsHeights + extraHeights).distinct().sortedDescending()
                                if (audioBps <= 0) {
                                    audioBps = parseHlsBestAudioBitrateBps(manifestText)
                                }
                                val cap = preferredHeight?.coerceIn(144, HARD_MAX_VIDEO_HEIGHT) ?: maxHeight
                                val pickedH = hlsHeights.firstOrNull { it <= cap } ?: hlsHeights.last()
                                val hls = ResolvedHlsVideo(
                                    masterUrl = hlsUrl,
                                    userAgent = visionSpec.userAgent,
                                    client = visionSpec.name,
                                    availableHeights = heights,
                                    aspectRatio = aspect,
                                    durationMs = durationMs,
                                    initialResolutionLabel = "${pickedH}p",
                                    resolvedAtMs = android.os.SystemClock.elapsedRealtime(),
                                    audioBitrateBps = audioBps,
                                )
                                putCachedHls(cleanVid, hls)
                                Log.i(
                                    "MochyStream",
                                    "video-resolve-hls vid=$cleanVid client=VISIONOS heights=${heights.joinToString(",")} picked=${pickedH}p cap=${maxHeight}p aKbps=${audioBps / 1000} aspect=$aspect vdCached=${vd.isNotEmpty()}",
                                )
                                return@withContext ResolvedVideoSource.Hls(hls, cacheHit = false)
                            }
                        } else {
                            Log.w("MochyStream", "video-hls-skip vid=$cleanVid reason=manifest-fetch-failed")
                        }
                    } else {
                        Log.w("MochyStream", "video-hls-skip vid=$cleanVid reason=no-hls-url")
                    }
                } else {
                    Log.w("MochyStream", "video-hls-skip vid=$cleanVid status=$status vdLen=${vd.length}")
                }
            }
        }

        // Fallback: adaptive progressive MergingMediaSource.
        val prog = resolveCachedOrFreshPair(
            videoId = cleanVid,
            maxHeight = maxHeight,
            preferredHeight = preferredHeight,
            activeAudioOverride = activeAudioOverride,
            forceRefresh = forceRefresh,
        ) ?: return@withContext null
        ResolvedVideoSource.Progressive(prog.pair, cacheHit = prog.cacheHit)
    }

    /**
     * Fast path for quality switching: reuses the cached format bundle & active audio stream
     * without re-fetching `/youtubei/v1/player` or re-probing when URLs remain unexpired.
     */
    suspend fun resolveCachedOrFreshPair(
        videoId: String,
        maxHeight: Int,
        preferredHeight: Int? = null,
        activeAudioOverride: ResolvedStream? = null,
        forceRefresh: Boolean = false,
    ): ResolvedVideoPairResult? {
        val cleanVid = videoId.trim()
        if (cleanVid.isEmpty()) return null
        if (!forceRefresh) {
            val cached = getCachedBundle(cleanVid)
            if (cached != null) {
                val chosenVideo = pickVideoFromList(cached.videos, maxHeight, preferredHeight)
                if (chosenVideo != null) {
                    val audio = activeAudioOverride?.takeIf { it.url.isNotBlank() } ?: cached.activeAudio
                    val aspect = if (chosenVideo.width > 0 && chosenVideo.height > 0) {
                        (chosenVideo.width.toFloat() / chosenVideo.height.toFloat()).coerceIn(0.5f, 2.5f)
                    } else {
                        16f / 9f
                    }
                    return ResolvedVideoPairResult(
                        pair = ResolvedVideoPair(
                            video = chosenVideo,
                            audio = audio,
                            resolutionLabel = "${chosenVideo.height}p",
                            aspectRatio = aspect,
                            availableHeights = cached.availableHeights,
                        ),
                        cacheHit = true,
                    )
                }
            }
        }
        val fresh = resolveVideoPair(
            videoId = cleanVid,
            maxHeight = maxHeight,
            preferredHeight = preferredHeight,
            activeAudioOverride = activeAudioOverride,
        ) ?: return null
        return ResolvedVideoPairResult(pair = fresh, cacheHit = false)
    }

    suspend fun resolveVideoPair(
        videoId: String,
        maxHeight: Int,
        excludedClients: Set<String> = emptySet(),
        preferredHeight: Int? = null,
        activeAudioOverride: ResolvedStream? = null,
    ): ResolvedVideoPair? = withContext(Dispatchers.IO) {
        val cleanVid = videoId.trim()
        if (cleanVid.isEmpty()) return@withContext null
        val clients = listOf(
            PlayerSpec("IOS", "20.10.4", "5", YouTubeMusicClient.IOS_PLAYER_UA),
            PlayerSpec("VISIONOS", "1.02", "101", YouTubeMusicClient.VISIONOS_PLAYER_UA),
        ).filter { it.name !in excludedClients }

        for (spec in clients) {
            val body = fetchPlayerJson(cleanVid, spec) ?: continue
            val (videos, audios) = parseAdaptiveVideoFormats(body, spec.name, spec.userAgent)
            val availableHeights = videos
                .filter { it.url.isNotBlank() && isCodecHardwareSupported(it.codecs) }
                .map { it.height }
                .filter { it in 144..HARD_MAX_VIDEO_HEIGHT }
                .distinct()
                .sortedDescending()
            val chosenVideo = pickVideoFromList(videos, maxHeight, preferredHeight) ?: continue
            // Reuse active verified audio when switching only video resolution; otherwise pick paired audio.
            val candidateAudio = activeAudioOverride?.takeIf { it.url.isNotBlank() } ?: audios.sortedWith(
                compareByDescending<ResolvedStream> {
                    if (chosenVideo.mimeType.contains("mp4") && it.mimeType.contains("mp4")) 2 else 0
                }.thenByDescending { it.bitrateBps },
            ).firstOrNull()
            // Verify both byte-0 and past-1-MiB (skip redundant audio probe when reusing verified active audio).
            val (vProbe, aProbe) = coroutineScope {
                val vDef = async {
                    NewPipeStreamResolver.probePlayableCode(
                        chosenVideo.url,
                        StreamHttpHeaders(userAgent = chosenVideo.userAgent),
                    )
                }
                val aDef = async {
                    if (activeAudioOverride != null && activeAudioOverride.url.isNotBlank()) {
                        206
                    } else if (candidateAudio == null) {
                        -1
                    } else {
                        NewPipeStreamResolver.probePlayableCode(
                            candidateAudio.url,
                            StreamHttpHeaders(userAgent = candidateAudio.userAgent),
                        )
                    }
                }
                vDef.await() to aDef.await()
            }
            if (!StreamRecovery.isVerifiedProbeCode(vProbe)) {
                Log.w("MochyStream", "video-reject vid=$cleanVid client=${spec.name} vItag=${chosenVideo.itag} vProbe=$vProbe")
                continue
            }
            val chosenAudio: ResolvedStream
            val audioFallback: Boolean
            if (candidateAudio != null && StreamRecovery.isVerifiedProbeCode(aProbe)) {
                chosenAudio = candidateAudio
                audioFallback = false
            } else {
                Log.w("MochyStream", "video-audio-fallback vid=$cleanVid client=${spec.name} aItag=${candidateAudio?.itag ?: -1} aProbe=$aProbe")
                val verified = NewPipeStreamResolver.resolveAudioStreamsWithMeta(
                    videoId = cleanVid,
                    verifyPast1MiB = true,
                ).streams.firstOrNull() ?: continue
                chosenAudio = verified
                audioFallback = true
            }
            val aspect = if (chosenVideo.width > 0 && chosenVideo.height > 0) {
                (chosenVideo.width.toFloat() / chosenVideo.height.toFloat()).coerceIn(0.5f, 2.5f)
            } else {
                16f / 9f
            }
            val label = "${chosenVideo.height}p"
            putCachedBundle(
                CachedVideoFormatBundle(
                    videoId = cleanVid,
                    client = spec.name,
                    videos = videos,
                    activeAudio = chosenAudio,
                    availableHeights = availableHeights,
                    resolvedAtMs = android.os.SystemClock.elapsedRealtime(),
                ),
            )
            Log.i(
                "MochyStream",
                "video-resolve vid=$cleanVid client=${spec.name} vItag=${chosenVideo.itag} ${chosenVideo.width}x${chosenVideo.height}@${chosenVideo.fps} codec=${chosenVideo.codecs} vProbe=$vProbe aClient=${chosenAudio.client} aItag=${chosenAudio.itag} kbps=${chosenAudio.bitrateBps / 1000} aProbe=${if (audioFallback) 206 else aProbe} aFallback=$audioFallback cap=${maxHeight}p",
            )
            return@withContext ResolvedVideoPair(
                video = chosenVideo,
                audio = chosenAudio,
                resolutionLabel = label,
                aspectRatio = aspect,
                availableHeights = availableHeights,
            )
        }
        null
    }

    private data class PlayerSpec(
        val name: String,
        val version: String,
        val xClientName: String,
        val userAgent: String,
    )

    private fun resolveVisitorDataForVideo(): String {
        val cached = YouTubeMusicClient.getCachedVisitorData()
        if (cached.isNotEmpty()) return cached
        val fetched = runCatching {
            val payload = JSONObject()
                .put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", "WEB_REMIX")
                            .put("clientVersion", "1.20250218.01.00")
                            .put("hl", "en")
                            .put("gl", "US"),
                    ),
                )
                .toString()
            val conn = (URL("https://music.youtube.com/youtubei/v1/visitor_id?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4_000
                readTimeout = 4_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Origin", "https://music.youtube.com")
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode in 200..299) {
                    val txt = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    YouTubeMusicClient.extractVisitorData(txt)
                } else {
                    ""
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("")
        if (fetched.isNotEmpty()) {
            YouTubeMusicClient.updateCachedVisitorData(fetched)
        }
        return fetched
    }

    private fun fetchPlayerJson(videoId: String, spec: PlayerSpec, visitorData: String = ""): String? = runCatching {
        val clientObj = JSONObject()
            .put("clientName", spec.name)
            .put("clientVersion", spec.version)
            .put("hl", "en")
            .put("gl", "US")
        if (visitorData.isNotEmpty()) {
            clientObj.put("visitorData", visitorData)
        }
        val payload = JSONObject()
            .put("context", JSONObject().put("client", clientObj))
            .put("videoId", videoId)
            .toString()
        val conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5_000
            readTimeout = 6_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", spec.userAgent)
            setRequestProperty("X-YouTube-Client-Name", spec.xClientName)
            setRequestProperty("X-YouTube-Client-Version", spec.version)
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
