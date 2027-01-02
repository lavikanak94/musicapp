package com.mochy.android.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.net.http.HttpEngine
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import android.util.Log
import androidx.annotation.RequiresExtension
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpEngineDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.mochy.android.MainActivity
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.StreamHeadersRegistry
import com.mochy.android.online.StreamRecovery
import java.io.IOException

/**
 * Bridge allowing Settings equalizer presets and loudness boost to control the active audio session.
 */
object AudioDspBridge {
    private var equalizer: Equalizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var currentSessionId: Int = 0
    private var eqEnabled: Boolean = false
    private var eqPreset: String = "Flat"
    private var loudnessMb: Int = 0

    val presets: Map<String, ShortArray> = mapOf(
        "Flat" to shortArrayOf(0, 0, 0, 0, 0),
        "Bass Boost" to shortArrayOf(500, 350, 0, -50, -50),
        "Vocal" to shortArrayOf(-150, 100, 400, 250, -100),
        "Treble" to shortArrayOf(-100, 0, 100, 350, 500),
        "Late Night" to shortArrayOf(-200, 100, 200, 0, -150),
    )

    @androidx.annotation.OptIn(UnstableApi::class)
    @Synchronized
    fun attachSession(sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId <= 0) return
        if (sessionId == currentSessionId) return
        release()
        currentSessionId = sessionId
        runCatching { equalizer = Equalizer(0, sessionId) }
        runCatching { loudness = LoudnessEnhancer(sessionId) }
        apply()
    }

    @Synchronized
    fun update(enabled: Boolean, preset: String, boostMb: Int) {
        eqEnabled = enabled
        eqPreset = preset
        loudnessMb = boostMb.coerceIn(0, 1000)
        apply()
    }

    @Synchronized
    private fun apply() {
        runCatching {
            equalizer?.let { eq ->
                eq.enabled = eqEnabled
                val gains = presets[eqPreset] ?: presets.getValue("Flat")
                val bandRange = eq.bandLevelRange
                val minL = bandRange[0].toInt()
                val maxL = bandRange[1].toInt()
                val numBands = eq.numberOfBands.toInt()
                for (i in 0 until numBands) {
                    val mappedIdx = ((i.toFloat() / (numBands - 1).coerceAtLeast(1)) * (gains.size - 1)).toInt()
                    val target = gains[mappedIdx].toInt().coerceIn(minL, maxL).toShort()
                    eq.setBandLevel(i.toShort(), target)
                }
            }
        }
        runCatching {
            loudness?.let { le ->
                le.setTargetGain(loudnessMb)
                le.enabled = loudnessMb > 0
            }
        }
    }

    @Synchronized
    fun release() {
        runCatching { equalizer?.release() }
        runCatching { loudness?.release() }
        equalizer = null
        loudness = null
        currentSessionId = 0
    }
}

@UnstableApi
internal class MochyLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(2) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val ex = loadErrorInfo.exception
        val httpCode = (ex as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (httpCode != null && StreamRecovery.shouldFailFastOnHttpStatus(httpCode)) {
            Log.w("MochyStream", "policy fail-fast http=$httpCode err=${ex.javaClass.simpleName}: ${ex.message}")
            return C.TIME_UNSET
        }
        val delay = StreamRecovery.transientRetryDelayMs(loadErrorInfo.errorCount, maxRetries = 2)
        if (delay < 0L) {
            Log.w("MochyStream", "policy retry-exhausted count=${loadErrorInfo.errorCount} http=${httpCode ?: -1} err=${ex.javaClass.simpleName}: ${ex.message}")
            return C.TIME_UNSET
        }
        Log.w("MochyStream", "policy retry=#${loadErrorInfo.errorCount} delayMs=$delay http=${httpCode ?: -1} err=${ex.javaClass.simpleName}: ${ex.message}")
        return delay
    }
}

/**
 * Pure API-level gate for Android platform [HttpEngine] (HTTP/2 + HTTP/3 over QUIC):
 * available natively on Android 14+ (API 34+) or Android 12+ (API 31+) with S Extension >= 7.
 */
internal fun shouldUseHttpEngine(sdkInt: Int, sExtensionVersion: Int): Boolean =
    sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
        (sdkInt >= Build.VERSION_CODES.S && sExtensionVersion >= 7)

/**
 * Combined runtime gate ensuring both the API level and `android.net.http.HttpEngine` class
 * availability hold before loading [PlatformHttpEngineBackend].
 */
internal fun shouldActivateHttpEngine(
    sdkInt: Int,
    sExtensionVersion: Int,
    classAvailable: Boolean,
): Boolean = shouldUseHttpEngine(sdkInt, sExtensionVersion) && classAvailable

/**
 * Selects the safe HTTP transport name without touching platform `HttpEngine` bytecode.
 */
internal fun selectHttpTransportLabel(
    sdkInt: Int,
    sExtensionVersion: Int,
    classAvailable: Boolean,
): String = if (shouldActivateHttpEngine(sdkInt, sExtensionVersion, classAvailable)) {
    "HttpEngine(h2,quic)"
} else {
    "DefaultHttpDataSource"
}

@UnstableApi
internal interface HttpTransportBackend {
    fun createFactory(
        userAgent: String,
        headers: Map<String, String>,
        connectMs: Int,
        readMs: Int,
    ): HttpDataSource.Factory

    fun release()
}

@UnstableApi
private class DefaultHttpTransportBackend : HttpTransportBackend {
    override fun createFactory(
        userAgent: String,
        headers: Map<String, String>,
        connectMs: Int,
        readMs: Int,
    ): HttpDataSource.Factory = DefaultHttpDataSource.Factory()
        .setUserAgent(userAgent)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(connectMs)
        .setReadTimeoutMs(readMs)
        .setDefaultRequestProperties(headers)

    override fun release() = Unit
}

/**
 * Isolated wrapper for API 34+ / S-ext-7+ platform [HttpEngine] + [HttpEngineDataSource].
 * Kept separate via ProGuard rules so R8 cannot merge/inline `android.net.http.HttpEngine`
 * references into classes verified on Android 8–13 (fixes NoClassDefFoundError on SDK < 34).
 */
@UnstableApi
@RequiresExtension(extension = Build.VERSION_CODES.S, version = 7)
internal class PlatformHttpEngineBackend private constructor(
    private var httpEngine: HttpEngine?,
    private var executor: ExecutorService?,
) : HttpTransportBackend {
    override fun createFactory(
        userAgent: String,
        headers: Map<String, String>,
        connectMs: Int,
        readMs: Int,
    ): HttpDataSource.Factory {
        val engine = httpEngine
        val exec = executor
        if (engine == null || exec == null) {
            return DefaultHttpTransportBackend().createFactory(userAgent, headers, connectMs, readMs)
        }
        return HttpEngineDataSource.Factory(engine, exec)
            .setUserAgent(userAgent)
            .setConnectionTimeoutMs(connectMs)
            .setReadTimeoutMs(readMs)
            .setResetTimeoutOnRedirects(true)
            .setDefaultRequestProperties(headers)
    }

    override fun release() {
        val engine = httpEngine
        val exec = executor
        httpEngine = null
        executor = null
        if (engine != null) {
            runCatching { engine.shutdown() }
        }
        runCatching { exec?.shutdownNow() }
    }

    companion object {
        fun create(appContext: Context): PlatformHttpEngineBackend {
            val engine = HttpEngine.Builder(appContext)
                .setEnableHttp2(true)
                .setEnableQuic(true)
                .build()
            val exec = Executors.newCachedThreadPool { r ->
                Thread(r, "mochy-http-engine").apply { isDaemon = true }
            }
            return PlatformHttpEngineBackend(engine, exec)
        }
    }
}

@UnstableApi
internal class AudioHttpTransport(context: Context) {
    private val defaultBackend: HttpTransportBackend = DefaultHttpTransportBackend()
    private val backend: HttpTransportBackend

    init {
        val sdkInt = Build.VERSION.SDK_INT
        val sExt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) }.getOrDefault(0)
        } else {
            0
        }
        val classAvailable = if (shouldUseHttpEngine(sdkInt, sExt)) {
            isHttpEngineClassAvailable()
        } else {
            false
        }
        backend = if (shouldActivateHttpEngine(sdkInt, sExt, classAvailable)) {
            val initResult = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 7
                ) {
                    Result.success(PlatformHttpEngineBackend.create(context.applicationContext))
                } else {
                    Result.failure(UnsupportedOperationException("sdk_${sdkInt}_sExt_$sExt"))
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
            val created = initResult.getOrNull()
            if (created != null) {
                Log.i("MochyStream", "httpStack=HttpEngine(h2,quic) sdk=$sdkInt sExt=$sExt")
                created
            } else {
                val err = initResult.exceptionOrNull()
                Log.w(
                    "MochyStream",
                    "httpStack=DefaultHttpDataSource(fallbackReason=${err?.javaClass?.simpleName}: ${err?.message})",
                )
                defaultBackend
            }
        } else {
            val reason = if (shouldUseHttpEngine(sdkInt, sExt)) {
                "missing_HttpEngine_class"
            } else {
                "sdk_${sdkInt}_sExt_$sExt"
            }
            Log.i("MochyStream", "httpStack=DefaultHttpDataSource(fallbackReason=$reason)")
            defaultBackend
        }
    }

    private fun isHttpEngineClassAvailable(): Boolean = try {
        Class.forName("android.net.http.HttpEngine", false, AudioHttpTransport::class.java.classLoader)
        true
    } catch (_: Throwable) {
        false
    }

    fun createFactory(
        userAgent: String,
        headers: Map<String, String>,
        connectMs: Int = 7_000,
        readMs: Int = 8_000,
    ): HttpDataSource.Factory = backend.createFactory(userAgent, headers, connectMs, readMs)

    fun release() {
        backend.release()
    }
}

@UnstableApi
internal class PerUrlHeadersDataSourceFactory(
    private val transport: AudioHttpTransport,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = PerUrlHeadersDataSource(transport)
}

@UnstableApi
private class PerUrlHeadersDataSource(
    private val transport: AudioHttpTransport,
) : DataSource {
    private var delegate: HttpDataSource? = null
    private val listeners = mutableListOf<TransferListener>()
    private var baseUri: Uri? = null
    private var httpFactory: HttpDataSource.Factory? = null
    private var chunkedMode: Boolean = false
    private var activeChunkBytes: Long = CHUNK_BYTES_MOBILE
    private var curPos: Long = 0L
    private var endPos: Long = C.LENGTH_UNSET.toLong()
    private var sliceRemaining: Long = 0L
    private var headCursor: HeadSliceCursor? = null
    private var isFirstSliceInOpen: Boolean = false

    companion object {
        private const val CHUNK_BYTES_MOBILE = 512 * 1024L
        private const val CHUNK_BYTES_PROGRESSIVE = 1024 * 1024L
        private const val MAX_CHUNK_RETRIES = 2
    }

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    private fun contentRangeHeader(hdrs: Map<String, List<String>>): String =
        hdrs.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull().orEmpty()

    private fun extractContentRangeTotal(hdrs: Map<String, List<String>>): Long? =
        contentRangeHeader(hdrs).substringAfter('/', "").toLongOrNull()?.takeIf { it > 0L }

    private fun extractTotalLength(url: String, hdrs: Map<String, List<String>>): Long {
        val slashTotal = extractContentRangeTotal(hdrs)
        if (slashTotal != null) return slashTotal
        val clen = StreamRecovery.extractContentLengthFromUrl(url)
        return if (clen > 0L) clen else C.LENGTH_UNSET.toLong()
    }

    private fun openNextChunk(): Boolean {
        try { delegate?.close() } catch (_: Throwable) {}
        delegate = null
        if (endPos != C.LENGTH_UNSET.toLong() && curPos >= endPos) return false
        val factory = httpFactory ?: return false
        val uri = baseUri ?: return false
        val chunkLen = StreamRecovery.computeChunkSliceLength(curPos, endPos, activeChunkBytes)
        if (chunkLen <= 0L) return false
        val ds = factory.createDataSource()
        listeners.forEach { ds.addTransferListener(it) }
        val sliceSpec = DataSpec.Builder()
            .setUri(uri)
            .setPosition(curPos)
            .setLength(chunkLen)
            .build()
        val urlStr = uri.toString()
        val t0 = android.os.SystemClock.elapsedRealtime()
        val opened = try {
            ds.open(sliceSpec)
        } catch (ex: HttpDataSource.InvalidResponseCodeException) {
            if (ex.responseCode == 403) {
                logSlice403(ds, urlStr, curPos, chunkLen)
            }
            throw ex
        }
        val elapsed = android.os.SystemClock.elapsedRealtime() - t0
        delegate = ds
        if (endPos == C.LENGTH_UNSET.toLong()) {
            val total = extractTotalLength(urlStr, ds.responseHeaders)
            if (total > 0L) endPos = total
        }
        val contentRange = contentRangeHeader(ds.responseHeaders)
        val client = NewPipeStreamResolver.extractUrlClient(urlStr).ifEmpty { "UNKNOWN" }
        val itag = StreamRecovery.extractItagFromUrl(urlStr)
        val isFirstSlice = isFirstSliceInOpen || curPos == 0L
        isFirstSliceInOpen = false
        val stackTag = if (ds is DefaultHttpDataSource) "DefaultHttp" else "HttpEngine"
        Log.i(
            "MochyStream",
            "slice open stack=$stackTag client=$client itag=$itag curPos=$curPos chunkLen=$chunkLen opened=$opened endPos=$endPos contentRange='$contentRange' ${if (isFirstSlice) "slice1Ms=$elapsed" else "elapsedMs=$elapsed"}",
        )
        // Guard against servers ignoring Range on a mid-stream reopen (only trust Content-Range for curPos > 0).
        if (curPos > 0L && extractContentRangeTotal(ds.responseHeaders) == null) {
            Log.w("MochyStream", "slice range-ignored client=$client itag=$itag curPos=$curPos endPos=$endPos")
            try { ds.close() } catch (_: Throwable) {}
            delegate = null
            throw IOException("Range request ignored on reopen at pos=$curPos")
        }
        sliceRemaining = if (opened != C.LENGTH_UNSET.toLong()) opened else chunkLen
        return true
    }

    private fun logSlice403(ds: HttpDataSource, urlStr: String, pos: Long, len: Long) {
        val parsedUri = runCatching { Uri.parse(urlStr) }.getOrNull()
        val host = parsedUri?.host.orEmpty()
        val cParam = parsedUri?.getQueryParameter("c").orEmpty()
        val itag = parsedUri?.getQueryParameter("itag").orEmpty()
        val clen = parsedUri?.getQueryParameter("clen").orEmpty()
        val ipBits = parsedUri?.getQueryParameter("ipbits").orEmpty()
        val ipParam = parsedUri?.getQueryParameter("ip").orEmpty()
        val ipFamily = when {
            ipParam.contains(':') -> "v6"
            ipParam.contains('.') -> "v4"
            ipParam.isEmpty() -> "none"
            else -> "other"
        }
        val stackTag = if (ds is DefaultHttpDataSource) "DefaultHttp" else "HttpEngine"
        Log.w(
            "MochyStream",
            "slice-403 stack=$stackTag host=$host c=$cParam itag=$itag clen=$clen ipbits=$ipBits ipFamily=$ipFamily range=bytes=$pos-${pos + len - 1}",
        )
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val reg = StreamHeadersRegistry.get(url)
        val isHls = VideoSurfaceOwnership.isHlsManifestOrSegmentUrl(url)
        val ua = reg?.userAgent ?: if (isHls) {
            com.mochy.android.online.YouTubeMusicClient.VISIONOS_PLAYER_UA
        } else {
            NewPipeStreamResolver.STREAM_UA
        }
        val headers = buildMap<String, String> {
            if (!reg?.origin.isNullOrEmpty()) put("Origin", reg!!.origin)
            if (!reg?.referer.isNullOrEmpty()) put("Referer", reg!!.referer)
        }
        val factory = transport.createFactory(
            userAgent = ua,
            headers = headers,
            connectMs = 7_000,
            readMs = 8_000,
        )
        httpFactory = factory
        baseUri = dataSpec.uri
        curPos = dataSpec.position
        isFirstSliceInOpen = true

        val isGoogleVideo = url.contains("googlevideo.com", ignoreCase = true)
        val isMobileClient = NewPipeStreamResolver.isMobileSliceClient(url)
        activeChunkBytes = if (isMobileClient) CHUNK_BYTES_MOBILE else CHUNK_BYTES_PROGRESSIVE
        // HLS manifests and segments are discrete GET resources — never Range-slice them.
        chunkedMode = isGoogleVideo && !isHls

        if (!chunkedMode) {
            val ds = factory.createDataSource()
            listeners.forEach { ds.addTransferListener(it) }
            delegate = ds
            return ds.open(dataSpec)
        }

        val clen = StreamRecovery.extractContentLengthFromUrl(url)
        endPos = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.position + dataSpec.length
            clen > 0L -> clen
            else -> C.LENGTH_UNSET.toLong()
        }

        // Fast path: serve preloaded head slice (<= 512 KiB) from memory when starting inside it,
        // then seamlessly hand off to HTTP Range starting at `headBytes.size` (zero gap / zero dupe).
        val cachedHead = PreloadedHeadCache.get(url)
        if (cachedHead != null && dataSpec.position in 0L until cachedHead.bytes.size.toLong()) {
            if (endPos == C.LENGTH_UNSET.toLong() && cachedHead.totalBytes > 0L) {
                endPos = cachedHead.totalBytes
            }
            headCursor = HeadSliceCursor(cachedHead.bytes, dataSpec.position)
            val client = NewPipeStreamResolver.extractUrlClient(url).ifEmpty { "UNKNOWN" }
            val itag = StreamRecovery.extractItagFromUrl(url)
            Log.i(
                "MochyStream",
                "slice open client=$client itag=$itag curPos=$curPos chunkLen=${cachedHead.bytes.size} opened=${cachedHead.bytes.size} endPos=$endPos contentRange='memory-head' slice1Ms=0 headBytes=${cachedHead.bytes.size}",
            )
            return if (endPos != C.LENGTH_UNSET.toLong()) {
                (endPos - dataSpec.position).coerceAtLeast(0L)
            } else {
                C.LENGTH_UNSET.toLong()
            }
        }
        headCursor = null

        if (!openNextChunk()) {
            throw IOException("Failed to open initial stream slice at pos=$curPos")
        }
        // If a non-mobile client returned 200 OK without Content-Range, stay on this open stream without slicing.
        val firstDs = delegate
        if (!isMobileClient && firstDs != null && extractContentRangeTotal(firstDs.responseHeaders) == null) {
            val client = NewPipeStreamResolver.extractUrlClient(url).ifEmpty { "UNKNOWN" }
            val itag = StreamRecovery.extractItagFromUrl(url)
            Log.i("MochyStream", "open non-sliced 200 client=$client itag=$itag endPos=$endPos")
            chunkedMode = false
        }
        return if (endPos != C.LENGTH_UNSET.toLong()) {
            (endPos - dataSpec.position).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!chunkedMode) return delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        if (endPos != C.LENGTH_UNSET.toLong() && curPos >= endPos) return C.RESULT_END_OF_INPUT
        val hc = headCursor
        if (hc != null) {
            if (hc.isActive) {
                val n = hc.read(buffer, offset, length)
                if (n > 0) {
                    curPos = hc.position
                    return n
                }
            }
            headCursor = null
            baseUri?.toString()?.let(PreloadedHeadCache::evict)
            if (endPos != C.LENGTH_UNSET.toLong() && curPos >= endPos) {
                return C.RESULT_END_OF_INPUT
            }
        }
        var chunkRetries = 0
        while (true) {
            val ds = delegate ?: try {
                if (!openNextChunk()) {
                    if (endPos != C.LENGTH_UNSET.toLong() && curPos < endPos) {
                        throw IOException("Stream chunk interrupted at $curPos/$endPos")
                    }
                    return C.RESULT_END_OF_INPUT
                }
                delegate!!
            } catch (io: IOException) {
                val httpCode = (io as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if (httpCode != null && StreamRecovery.shouldFailFastOnHttpStatus(httpCode)) {
                    throw io
                }
                if (chunkRetries < MAX_CHUNK_RETRIES) {
                    chunkRetries++
                    Log.w("MochyStream", "slice reopen-retry $chunkRetries/$MAX_CHUNK_RETRIES curPos=$curPos endPos=$endPos http=${httpCode ?: -1} err=${io.javaClass.simpleName}: ${io.message}")
                    continue
                }
                Log.w("MochyStream", "slice reopen-fail curPos=$curPos endPos=$endPos http=${httpCode ?: -1} err=${io.javaClass.simpleName}: ${io.message}")
                throw io
            }
            val maxRead = if (sliceRemaining > 0L) minOf(length.toLong(), sliceRemaining).toInt() else length
            val n = try {
                ds.read(buffer, offset, maxRead)
            } catch (io: IOException) {
                val httpCode = (io as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if (httpCode != null && StreamRecovery.shouldFailFastOnHttpStatus(httpCode)) {
                    Log.w("MochyStream", "slice read-failfast http=$httpCode curPos=$curPos endPos=$endPos")
                    throw io
                }
                if (chunkRetries < MAX_CHUNK_RETRIES) {
                    chunkRetries++
                    Log.w("MochyStream", "slice read-retry $chunkRetries/$MAX_CHUNK_RETRIES curPos=$curPos endPos=$endPos http=${httpCode ?: -1} err=${io.javaClass.simpleName}: ${io.message}")
                    try { delegate?.close() } catch (_: Throwable) {}
                    delegate = null
                    continue
                }
                throw io
            }
            if (n > 0) {
                curPos += n
                if (sliceRemaining > 0L) sliceRemaining -= n
                return n
            }
            try { delegate?.close() } catch (_: Throwable) {}
            delegate = null
            if (endPos != C.LENGTH_UNSET.toLong() && curPos >= endPos) {
                return C.RESULT_END_OF_INPUT
            }
            if (sliceRemaining > 0L) {
                chunkRetries++
                Log.w("MochyStream", "slice premature-eof retry=$chunkRetries/$MAX_CHUNK_RETRIES curPos=$curPos endPos=$endPos sliceRemaining=$sliceRemaining")
                if (chunkRetries >= MAX_CHUNK_RETRIES) {
                    throw IOException("Premature EOF at $curPos/$endPos (sliceRemaining=$sliceRemaining)")
                }
            }
        }
    }

    override fun getUri(): Uri? = delegate?.uri ?: baseUri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()

    override fun close() {
        chunkedMode = false
        sliceRemaining = 0L
        headCursor = null
        try {
            delegate?.close()
        } finally {
            delegate = null
        }
    }
}

/**
 * Same-process transport bridge routing MediaSession / notification / Bluetooth Previous & Next
 * commands through [com.mochy.android.ui.MochyViewModel]'s playedHistory/upcomingQueue logic.
 */
object PlaybackTransportBridge {
    class HandlerCallbacks(
        val hasCurrent: () -> Boolean,
        val hasPrevious: () -> Boolean,
        val hasNext: () -> Boolean,
        val onPrevious: () -> Unit,
        val onNext: () -> Unit,
    )

    @Volatile
    var callbacks: HandlerCallbacks? = null
        private set

    @Volatile
    private var commandsChangedListener: (() -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    fun register(cb: HandlerCallbacks) {
        callbacks = cb
        notifyCommandsChanged()
    }

    fun unregister(cb: HandlerCallbacks) {
        if (callbacks === cb) {
            callbacks = null
            notifyCommandsChanged()
        }
    }

    fun setCommandsChangedListener(listener: (() -> Unit)?) {
        commandsChangedListener = listener
    }

    fun notifyCommandsChanged() {
        val listener = commandsChangedListener ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener()
        } else {
            mainHandler.post(listener)
        }
    }
}

@UnstableApi
private class HistoryForwardingPlayer(exo: ExoPlayer) : ForwardingPlayer(exo) {
    private val listeners = CopyOnWriteArraySet<Player.Listener>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun dispatchAvailableCommandsChanged() {
        val cmds = availableCommands
        listeners.forEach { it.onAvailableCommandsChanged(cmds) }
    }

    override fun addListener(listener: Player.Listener) {
        listeners.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
        super.removeListener(listener)
    }

    override fun getAvailableCommands(): Player.Commands {
        val cb = PlaybackTransportBridge.callbacks ?: return super.getAvailableCommands()
        val builder = super.getAvailableCommands().buildUpon()
        if (cb.hasCurrent() || cb.hasPrevious()) {
            builder.add(Player.COMMAND_SEEK_TO_PREVIOUS)
            builder.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }
        if (cb.hasNext()) {
            builder.add(Player.COMMAND_SEEK_TO_NEXT)
            builder.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }
        return builder.build()
    }

    override fun isCommandAvailable(command: Int): Boolean {
        val cb = PlaybackTransportBridge.callbacks
        if (cb != null) {
            when (command) {
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> if (cb.hasCurrent() || cb.hasPrevious()) return true
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> if (cb.hasNext()) return true
            }
        }
        return super.isCommandAvailable(command)
    }

    override fun hasPreviousMediaItem(): Boolean {
        val cb = PlaybackTransportBridge.callbacks
        return super.hasPreviousMediaItem() || (cb?.hasPrevious() == true)
    }

    override fun hasNextMediaItem(): Boolean {
        val cb = PlaybackTransportBridge.callbacks
        return super.hasNextMediaItem() || (cb?.hasNext() == true)
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action()
        else mainHandler.post(action)
    }

    override fun seekToPrevious() {
        val cb = PlaybackTransportBridge.callbacks
        if (cb != null) {
            runOnMain(cb.onPrevious)
        } else {
            super.seekToPrevious()
        }
    }

    override fun seekToPreviousMediaItem() {
        val cb = PlaybackTransportBridge.callbacks
        if (cb != null) {
            runOnMain(cb.onPrevious)
        } else {
            super.seekToPreviousMediaItem()
        }
    }

    override fun seekToNext() {
        val cb = PlaybackTransportBridge.callbacks
        if (cb != null) {
            runOnMain(cb.onNext)
        } else {
            super.seekToNext()
        }
    }

    override fun seekToNextMediaItem() {
        val cb = PlaybackTransportBridge.callbacks
        if (cb != null) {
            runOnMain(cb.onNext)
        } else {
            super.seekToNextMediaItem()
        }
    }
}

@UnstableApi
class MochyPlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var sessionPlayer: HistoryForwardingPlayer? = null
    private var mediaSession: MediaSession? = null
    private var httpTransport: AudioHttpTransport? = null
    private val audioSessionListener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            Log.i("Mochy", "ExoPlayer audioSessionId changed -> $audioSessionId")
            AudioDspBridge.attachSession(audioSessionId)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val transport = AudioHttpTransport(this)
        httpTransport = transport
        val dataSourceFactory = DefaultDataSource.Factory(this, PerUrlHeadersDataSourceFactory(transport))
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 25_000,
                /* maxBufferMs = */ 90_000,
                /* bufferForPlaybackMs = */ 600,
                /* bufferForPlaybackAfterRebufferMs = */ 2_000,
            )
            .setTargetBufferBytes(24 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(true)
                .build()
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(MochyLoadErrorHandlingPolicy())

        val bandwidthMeter = DefaultBandwidthMeter.Builder(this)
            .setInitialBitrateEstimate(6_000_000L)
            .build()
        val trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setMaxVideoSize(Int.MAX_VALUE, 2160)
                .setMaxAudioBitrate(Int.MAX_VALUE)
                .build()
        }
        val exo = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(audioAttributes, true)
            .setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
            .setHandleAudioBecomingNoisy(true)
            .build()
        // Keep volume locked at 1.0 (matches desktop policy; hardware buttons control output level).
        exo.volume = 1.0f
        exo.addListener(audioSessionListener)
        AudioDspBridge.attachSession(exo.audioSessionId)
        VideoPlaybackBridge.attachService(exo, this.applicationContext, transport)
        Log.i("Mochy", "ExoPlayer ready audioSessionId=${exo.audioSessionId} volume=1.0")
        player = exo

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val forwarding = HistoryForwardingPlayer(exo)
        sessionPlayer = forwarding
        PlaybackTransportBridge.setCommandsChangedListener {
            forwarding.dispatchAvailableCommandsChanged()
        }

        mediaSession = MediaSession.Builder(this, forwarding)
            .setSessionActivity(openAppIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        Log.i("MochyTask", "onTaskRemoved fired -> pausing, stopping, clearing foreground, stopping self")
        p?.playWhenReady = false
        p?.pause()
        p?.stop()
        VideoPlaybackBridge.detachService()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        PlaybackTransportBridge.setCommandsChangedListener(null)
        UsbDacMixerHelper.clearIfSupported(this)
        VideoPlaybackBridge.detachService()
        player?.removeListener(audioSessionListener)
        AudioDspBridge.release()
        mediaSession?.run {
            release()
            mediaSession = null
        }
        player?.release()
        player = null
        httpTransport?.release()
        httpTransport = null
        sessionPlayer = null
        super.onDestroy()
    }
}
