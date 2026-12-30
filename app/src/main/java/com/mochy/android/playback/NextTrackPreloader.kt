package com.mochy.android.playback

import android.util.Log
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LyricsRepository
import com.mochy.android.online.ArtworkLoader
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.ResolvedStream
import com.mochy.android.online.StreamHeadersRegistry
import com.mochy.android.online.StreamRecovery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Pure selector deciding the strictly single `n+1` track eligible for background preload.
 */
object PreloadTargetSelector {
    fun selectNextTarget(
        repeatMode: RepeatModeState,
        currentTrack: Track?,
        queue: List<Track>,
        queueIndex: Int,
        automixEnabled: Boolean,
        automixTracks: List<Track>,
    ): Track? {
        if (repeatMode == RepeatModeState.ONE) return null
        val upcoming = queue.drop((queueIndex + 1).coerceAtLeast(0))
        val candidate = if (upcoming.isNotEmpty()) {
            upcoming.first()
        } else if (automixEnabled && automixTracks.isNotEmpty()) {
            val curKey = QueueLogic.stableTrackKey(currentTrack)
            automixTracks.firstOrNull { QueueLogic.stableTrackKey(it) != curKey }
        } else {
            null
        }
        return candidate?.takeIf { it.isOnline && it.ytVideoId.isNotBlank() }
    }

    fun computeHeadSliceLength(contentLengthBytes: Long, maxHeadBytes: Long = PreloadedHeadCache.MAX_HEAD_BYTES.toLong()): Long {
        if (maxHeadBytes <= 0L) return 0L
        return if (contentLengthBytes > 0L) minOf(maxHeadBytes, contentLengthBytes) else maxHeadBytes
    }
}

/**
 * Pure byte-slice cursor verifying exact zero-gap handoff from an in-memory head buffer
 * (`0 until headBytes.size`) to HTTP Range requests starting at `headBytes.size`.
 */
class HeadSliceCursor(
    private val headBytes: ByteArray,
    startPos: Long,
) {
    private var headOffset: Int = startPos.toInt().coerceIn(0, headBytes.size)
    var position: Long = startPos
        private set

    val isActive: Boolean
        get() = position in 0L until headBytes.size.toLong() && headOffset < headBytes.size

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!isActive || length <= 0) return 0
        val available = headBytes.size - headOffset
        val count = minOf(length, available)
        System.arraycopy(headBytes, headOffset, buffer, offset, count)
        headOffset += count
        position += count
        return count
    }
}

/**
 * Strictly 1-slot in-memory audio head buffer (<= 512 KiB) shared between [NextTrackPreloader]
 * and [PerUrlHeadersDataSource]. Released immediately on handoff, eviction, or cancellation.
 */
object PreloadedHeadCache {
    const val MAX_HEAD_BYTES = 512 * 1024
    const val TTL_MS = 4L * 60L * 60L * 1000L

    data class Entry(
        val url: String,
        val bytes: ByteArray,
        val totalBytes: Long,
        val createdAtMs: Long,
    )

    @Volatile
    private var entry: Entry? = null

    fun put(url: String, bytes: ByteArray, totalBytes: Long, nowMs: Long = System.currentTimeMillis()) {
        if (url.isBlank() || bytes.isEmpty()) {
            entry = null
            return
        }
        entry = Entry(
            url = url,
            bytes = bytes,
            totalBytes = totalBytes,
            createdAtMs = nowMs,
        )
    }

    fun get(url: String, nowMs: Long = System.currentTimeMillis()): Entry? {
        val current = entry ?: return null
        if (current.url != url) return null
        if (nowMs - current.createdAtMs >= TTL_MS) {
            entry = null
            return null
        }
        return current
    }

    fun evict(url: String) {
        val current = entry
        if (current != null && current.url == url) {
            entry = null
        }
    }

    fun clear() {
        entry = null
    }
}

data class PreloadedTrack(
    val trackKey: String,
    val track: Track,
    val stream: ResolvedStream,
    val resolveSource: String,
    val headBytes: Int,
    val totalBytes: Long,
    val preloadedAtMs: Long,
)

/**
 * Preloads strictly 1 next song (`n+1`): resolves via direct InnerTube hot path (verifying
 * past 1 MiB synchronously off the critical path), buffers up to 512 KiB into [PreloadedHeadCache],
 * and warms cover art via [ArtworkLoader].
 */
internal class NextTrackPreloader(
    private val scope: CoroutineScope,
    private val allowLowBandwidthFallback: () -> Boolean,
    private val allowLyricsOnline: () -> Boolean = { true },
    private val currentGenerationId: () -> Long,
) {
    private var preloadJob: Job? = null
    private var activeTargetKey: String = ""
    private var activeGenerationId: Long = -1L

    @Volatile
    private var slot: PreloadedTrack? = null

    fun scheduleAfterReady(
        generationId: Long,
        target: Track?,
    ) {
        if (target == null || !target.isOnline || target.ytVideoId.isBlank()) {
            cancelAndInvalidate("no-target")
            return
        }
        val targetKey = QueueLogic.stableTrackKey(target)
        val now = System.currentTimeMillis()
        val cached = slot
        if (cached != null && cached.trackKey == targetKey && now - cached.preloadedAtMs < PreloadedHeadCache.TTL_MS) {
            return
        }
        if (preloadJob?.isActive == true && activeTargetKey == targetKey && activeGenerationId == generationId) {
            return
        }
        cancelAndInvalidate(if (cached != null || preloadJob?.isActive == true) "target-changed" else "")
        activeTargetKey = targetKey
        activeGenerationId = generationId

        preloadJob = scope.launch {
            delay(PRELOAD_DELAY_MS)
            if (currentGenerationId() != generationId || activeTargetKey != targetKey) return@launch
            val t0 = android.os.SystemClock.elapsedRealtime()
            Log.i("MochyStream", "preload start vid=${target.ytVideoId} title=\"${target.title}\"")
            val meta = withContext(Dispatchers.IO) {
                NewPipeStreamResolver.resolveAudioStreamsWithMeta(
                    videoId = target.ytVideoId,
                    excludedClients = emptySet(),
                    verifyPast1MiB = true,
                )
            }
            if (currentGenerationId() != generationId || activeTargetKey != targetKey) return@launch
            val usable = StreamRecovery.selectUsableStreams(meta.streams, allowLowBandwidthFallback())
            val chosen = usable.firstOrNull()
            if (chosen == null) {
                Log.w("MochyStream", "preload miss vid=${target.ytVideoId} resolveSource=${meta.resolveSource} elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}")
                return@launch
            }
            val clen = StreamRecovery.extractContentLengthFromUrl(chosen.url)
            val headTargetBytes = PreloadTargetSelector.computeHeadSliceLength(clen)
            val headers = StreamHeadersRegistry.get(chosen.url)
                ?: NewPipeStreamResolver.headersForUrlClient(chosen.url)
            StreamHeadersRegistry.register(chosen.url, headers)

            val artDeferred = async(Dispatchers.IO) {
                if (target.artUrl.isNotBlank()) ArtworkLoader.load(target.artUrl) != null else false
            }
            val headBytes = withContext(Dispatchers.IO) {
                fetchHeadSlice(chosen.url, headers.userAgent, headers.origin, headers.referer, headTargetBytes.toInt())
            }
            val artWarmed = artDeferred.await()
            if (currentGenerationId() != generationId || activeTargetKey != targetKey) {
                return@launch
            }
            val totalLen = if (clen > 0L) clen else -1L
            if (headBytes.isNotEmpty()) {
                PreloadedHeadCache.put(chosen.url, headBytes, totalLen)
            }
            slot = PreloadedTrack(
                trackKey = targetKey,
                track = target,
                stream = chosen,
                resolveSource = meta.resolveSource,
                headBytes = headBytes.size,
                totalBytes = totalLen,
                preloadedAtMs = System.currentTimeMillis(),
            )
            Log.i(
                "MochyStream",
                "preload ready vid=${target.ytVideoId} resolveSource=${meta.resolveSource} client=${chosen.client} itag=${chosen.itag} headBytes=${headBytes.size} artWarmed=$artWarmed elapsedMs=${android.os.SystemClock.elapsedRealtime() - t0}",
            )

            // Safe n+1 SQLite lyrics preload: runs strictly AFTER audio head + cover warm completes,
            // skips on existing SQLite hit or missing durationMs/title/artist, and reuses LyricsRepository.
            if (currentGenerationId() != generationId || activeTargetKey != targetKey) return@launch
            val skipReason = LyricsRepository.lyricsPreloadSkipReason(
                track = target,
                allowOnline = allowLyricsOnline(),
                hasCachedEntry = withContext(Dispatchers.IO) { LyricsRepository.hasFreshCacheEntry(target) },
            )
            if (skipReason != null) {
                Log.i("MochyLyrics", "source=preload vid=${target.ytVideoId} cacheHit=${skipReason == "sqlite-hit"} preloadSkippedReason=$skipReason")
            } else {
                LyricsRepository.fetchBestLyrics(
                    track = target,
                    bypassCache = false,
                    allowOnline = true,
                    logSource = "preload",
                )
            }
        }
    }

    fun consumeIfReady(track: Track): PreloadedTrack? {
        val key = QueueLogic.stableTrackKey(track)
        val cached = slot ?: return null
        val now = System.currentTimeMillis()
        if (cached.trackKey != key || now - cached.preloadedAtMs >= PreloadedHeadCache.TTL_MS) {
            return null
        }
        slot = null
        activeTargetKey = ""
        activeGenerationId = -1L
        preloadJob?.cancel()
        preloadJob = null
        return cached
    }

    fun cancelAndInvalidate(reason: String = "") {
        val hadWork = slot != null || preloadJob?.isActive == true
        val prevVid = slot?.track?.ytVideoId.orEmpty()
        preloadJob?.cancel()
        preloadJob = null
        slot = null
        activeTargetKey = ""
        activeGenerationId = -1L
        PreloadedHeadCache.clear()
        if (hadWork && reason.isNotEmpty()) {
            Log.i("MochyStream", "preload cancel reason=$reason vid=$prevVid")
        }
    }

    fun evictUrl(url: String) {
        if (slot?.stream?.url == url) {
            slot = null
        }
        PreloadedHeadCache.evict(url)
    }

    private suspend fun fetchHeadSlice(
        urlStr: String,
        userAgent: String,
        origin: String,
        referer: String,
        maxBytes: Int,
    ): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        coroutineContext.ensureActive()
        var conn: HttpURLConnection? = null
        return try {
            val endByte = (maxBytes - 1).coerceAtLeast(0)
            val opened = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 6_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                if (origin.isNotEmpty()) setRequestProperty("Origin", origin)
                if (referer.isNotEmpty()) setRequestProperty("Referer", referer)
                setRequestProperty("Range", "bytes=0-$endByte")
            }
            conn = opened
            val code = opened.responseCode
            if (code != 200 && code != 206) {
                Log.w("MochyStream", "preload head-slice http=$code maxBytes=$maxBytes")
                return ByteArray(0)
            }
            val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
            val buf = ByteArray(16 * 1024)
            opened.inputStream.use { input ->
                var remaining = maxBytes
                while (remaining > 0) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf, 0, minOf(buf.size, remaining))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
            out.toByteArray()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w("MochyStream", "preload head-slice err=${t.javaClass.simpleName}: ${t.message}")
            ByteArray(0)
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        const val PRELOAD_DELAY_MS = 2_000L
    }
}
